/*
 * CrimsonFont - replaces the fonts of proxied websites in ZAP.
 *
 * Renico Koen / Crimson Wall / 2026.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.crimsonwall.crimsonfont;

import com.crimsonwall.crimsonfont.api.CrimsonFontAPI;
import com.crimsonwall.crimsonfont.assets.FontAssetService;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourcePlan;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourceProbe;
import com.crimsonwall.crimsonfont.assets.ZapRemoteFetcher;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import com.crimsonwall.crimsonfont.listener.FontProxyListener;
import com.crimsonwall.crimsonfont.listener.FontRequestFirewall;
import com.crimsonwall.crimsonfont.listener.LocalFontProxyListener;
import com.crimsonwall.crimsonfont.ui.CrimsonFontIcon;
import com.crimsonwall.crimsonfont.ui.CrimsonFontLogPanel;
import com.crimsonwall.crimsonfont.ui.ExcludeSitePopupMenu;
import com.crimsonwall.crimsonfont.ui.OptionsCrimsonFontPanel;
import java.awt.event.ItemEvent;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.control.Control;
import org.parosproxy.paros.extension.ExtensionAdaptor;
import org.parosproxy.paros.extension.ExtensionHook;
import org.zaproxy.zap.view.ZapMenuItem;

/**
 * Main extension entry point for CrimsonFont.
 *
 * <p>Owns the configuration, the local font server, the browser-bound proxy listeners, the API,
 * the Tools menu/toolbar controls, the options panel and the diagnostics panel.
 */
public class ExtensionCrimsonFont extends ExtensionAdaptor {

    private static final Logger LOGGER = LogManager.getLogger(ExtensionCrimsonFont.class);

    public static final String NAME = "ExtensionCrimsonFont";

    /** The i18n prefix; also the key prefix of {@code Messages.properties}. */
    protected static final String PREFIX = "crimsonfont";

    /** Selectable font presets available from the Tools menu and the API. */
    public record Preset(
            String id, String name, String family, String sourceUrl, SourceType sourceType) {

        /** Returns the localised display name, falling back to the English name. */
        public String displayName() {
            if (Constant.messages == null) {
                return name;
            }
            String key = "crimsonfont.preset." + id;
            String value = Constant.messages.getString(key);
            return value == null || value.isEmpty() || value.equals(key) ? name : value;
        }
    }

    private static final List<Preset> PRESETS =
            List.of(
                    new Preset(
                            "sansbullshit",
                            "Sans Bullshit Sans (built-in)",
                            CrimsonFontSettings.DEFAULT_FAMILY,
                            CrimsonFontSettings.BUILTIN_SOURCE,
                            SourceType.BUILTIN),
                    new Preset(
                            "sansserif", "Sans-serif (installed)", "sans-serif", "", SourceType.LOCAL),
                    new Preset("monospace", "Monospace (installed)", "monospace", "", SourceType.LOCAL),
                    new Preset(
                            "comicsans",
                            "Comic Sans MS (installed)",
                            "Comic Sans MS",
                            "",
                            SourceType.LOCAL));

    private record PresetBinding(JRadioButtonMenuItem item, Preset preset) {}

    private final ModificationLog modificationLog = new ModificationLog();
    private final FontAssetService assetService = new FontAssetService(new ZapRemoteFetcher());
    private final List<PresetBinding> presetItems = new ArrayList<>();

    private volatile CrimsonFontParam param;
    private volatile OptionsCrimsonFontPanel optionsPanel;
    private volatile JCheckBoxMenuItem toggleItem;
    private volatile JCheckBoxMenuItem popupToggleItem;
    private volatile JToggleButton toolbarButton;
    private volatile CrimsonFontLogPanel logPanel;

    /** Creates the extension and sets the i18n prefix. */
    @SuppressWarnings("this-escape")
    public ExtensionCrimsonFont() {
        super(NAME);
        setI18nPrefix(PREFIX);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void hook(ExtensionHook extensionHook) {
        super.hook(extensionHook);

        this.param = new CrimsonFontParam();
        extensionHook.addOptionsParamSet(param);

        // Browser-bound modifications run after history capture so history, Sites tree and
        // passive scanning keep the real target response.
        extensionHook.addProxyListener(new FontProxyListener(this, assetService));
        extensionHook.addOverrideMessageProxyListener(
                new LocalFontProxyListener(this, assetService));
        extensionHook.addOverrideMessageProxyListener(new FontRequestFirewall(this, assetService));
        extensionHook.addApiImplementor(new CrimsonFontAPI(this));

        if (hasView()) {
            addViewComponents(extensionHook);
            extensionHook.addOptionsChangedListener(optionsParam -> applyConfig());
        }

        LOGGER.info("Crimson Font extension hooked successfully");
    }

    // Builds all user interface parts. A test calls this method without a window.
    @SuppressWarnings("deprecation")
    void addViewComponents(ExtensionHook extensionHook) {
        extensionHook.getHookView().addOptionPanel(getOptionsPanel());
        addUi(extensionHook);
    }

    @SuppressWarnings("deprecation")
    private void addUi(ExtensionHook extensionHook) {
        JCheckBoxMenuItem item =
                new JCheckBoxMenuItem(Constant.messages.getString(PREFIX + ".menu.toggle"));
        item.setSelected(param.isEnabled());
        item.setToolTipText(Constant.messages.getString(PREFIX + ".menu.toggle.tooltip"));
        item.addActionListener(
                e -> {
                    CrimsonFontParam config = param;
                    if (config != null) {
                        config.setEnabled(item.isSelected());
                        applyConfig();
                    }
                });
        this.toggleItem = item;
        extensionHook.getHookMenu().addToolsMenuItem(item);

        JMenu presetsMenu = new JMenu(Constant.messages.getString(PREFIX + ".menu.presets"));
        addPresetItems(presetsMenu);
        extensionHook.getHookMenu().addToolsSubMenu(presetsMenu);

        // ZapMenuItem takes a message key. It reads the text itself.
        ZapMenuItem optionsItem = new ZapMenuItem(PREFIX + ".menu.options");
        optionsItem.setToolTipText(Constant.messages.getString(PREFIX + ".menu.options.tooltip"));
        optionsItem.addActionListener(e -> openOptionsPanel());
        extensionHook.getHookMenu().addToolsMenuItem(optionsItem);

        ZapMenuItem logItem = new ZapMenuItem(PREFIX + ".menu.diagnostics");
        logItem.setToolTipText(Constant.messages.getString(PREFIX + ".menu.diagnostics.tooltip"));
        logItem.addActionListener(
                e -> {
                    CrimsonFontLogPanel panel = logPanel;
                    if (panel != null) {
                        panel.refresh();
                        panel.setTabFocus();
                    }
                });
        extensionHook.getHookMenu().addToolsMenuItem(logItem);

        JToggleButton button = new JToggleButton(CrimsonFontIcon.icon());
        button.setFocusable(false);
        button.setToolTipText(Constant.messages.getString(PREFIX + ".toolbar.toggle.tooltip"));
        button.getAccessibleContext()
                .setAccessibleName(Constant.messages.getString(PREFIX + ".panel.title"));
        button.getAccessibleContext()
                .setAccessibleDescription(
                        Constant.messages.getString(PREFIX + ".toolbar.toggle.tooltip"));
        button.setSelected(param.isEnabled());
        button.addItemListener(
                e -> {
                    CrimsonFontParam config = param;
                    if (config != null && (e.getStateChange() == ItemEvent.SELECTED
                            || e.getStateChange() == ItemEvent.DESELECTED)) {
                        config.setEnabled(e.getStateChange() == ItemEvent.SELECTED);
                        applyConfig();
                    }
                });
        button.setComponentPopupMenu(createToolbarPopupMenu());
        this.toolbarButton = button;
        extensionHook.getHookView().addMainToolBarComponent(button);

        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(modificationLog, this);
        panel.setIcon(CrimsonFontIcon.icon());
        this.logPanel = panel;
        extensionHook.getHookView().addWorkPanel(panel);

        extensionHook
                .getHookMenu()
                .addPopupMenuItem(new ExcludeSitePopupMenu(this));

        syncUi();
    }

    private void addPresetItems(JMenu menu) {
        ButtonGroup group = new ButtonGroup();
        for (Preset preset : PRESETS) {
            JRadioButtonMenuItem presetItem =
                    new JRadioButtonMenuItem(preset.displayName());
            presetItem.setToolTipText(
                    Constant.messages.getString(
                            PREFIX + ".menu.preset.tooltip", preset.displayName()));
            presetItem.addActionListener(e -> applyPreset(preset));
            group.add(presetItem);
            menu.add(presetItem);
            presetItems.add(new PresetBinding(presetItem, preset));
        }
    }

    private JPopupMenu createToolbarPopupMenu() {
        JPopupMenu popup = new JPopupMenu();
        JCheckBoxMenuItem toggle =
                new JCheckBoxMenuItem(Constant.messages.getString(PREFIX + ".menu.toggle"));
        toggle.setSelected(param.isEnabled());
        toggle.addActionListener(
                e -> {
                    CrimsonFontParam config = param;
                    if (config != null) {
                        config.setEnabled(toggle.isSelected());
                        applyConfig();
                    }
                });
        this.popupToggleItem = toggle;
        popup.add(toggle);
        popup.addSeparator();
        JMenu presetsMenu = new JMenu(Constant.messages.getString(PREFIX + ".menu.presets"));
        addPresetItems(presetsMenu);
        popup.add(presetsMenu);
        popup.addSeparator();
        JMenuItem optionsItem = new JMenuItem(Constant.messages.getString(PREFIX + ".menu.options"));
        optionsItem.setToolTipText(Constant.messages.getString(PREFIX + ".menu.options.tooltip"));
        optionsItem.addActionListener(e -> openOptionsPanel());
        popup.add(optionsItem);
        JMenuItem diagnosticsItem =
                new JMenuItem(Constant.messages.getString(PREFIX + ".menu.diagnostics"));
        diagnosticsItem.setToolTipText(
                Constant.messages.getString(PREFIX + ".menu.diagnostics.tooltip"));
        diagnosticsItem.addActionListener(
                e -> {
                    CrimsonFontLogPanel panel = logPanel;
                    if (panel != null) {
                        panel.refresh();
                        panel.setTabFocus();
                    }
                });
        popup.add(diagnosticsItem);
        return popup;
    }

    /** Opens ZAP's Options dialog with the CrimsonFont panel selected. */
    public void openOptionsPanel() {
        if (!hasView()) {
            return;
        }
        Runnable open =
                () -> {
                    try {
                        Control.getSingleton()
                                .getMenuToolsControl()
                                .options(getOptionsPanel().getName());
                    } catch (RuntimeException e) {
                        LOGGER.warn("Could not open Crimson Font options: {}", e.getMessage());
                    }
                };
        if (SwingUtilities.isEventDispatchThread()) {
            open.run();
        } else {
            SwingUtilities.invokeLater(open);
        }
    }

    private void applyPreset(Preset preset) {
        CrimsonFontParam config = param;
        if (config == null) {
            return;
        }
        config.setFamily(preset.family());
        config.setSourceUrl(preset.sourceUrl());
        config.setSourceType(preset.sourceType());
        config.setFallbackFamily(CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY);
        applyConfig();
    }

    @Override
    public void postInit() {
        super.postInit();
        applyConfig();
    }

    /** Refreshes the UI after the options panel or API saved new settings. */
    public void applyConfig() {
        prefetchSource();
        syncUi();
    }

    // Loads a remote font before the first page. A browser does not try a failed font again.
    private void prefetchSource() {
        CrimsonFontSettings settings = getSettings();
        if (settings != null && settings.enabled()) {
            assetService.prefetch(settings);
        }
    }

    private void syncUi() {
        Runnable update =
                () -> {
                    CrimsonFontParam config = param;
                    if (config == null) {
                        return;
                    }
                    if (toggleItem != null) {
                        toggleItem.setSelected(config.isEnabled());
                    }
                    if (popupToggleItem != null) {
                        popupToggleItem.setSelected(config.isEnabled());
                    }
                    if (toolbarButton != null) {
                        toolbarButton.setSelected(config.isEnabled());
                        toolbarButton.setToolTipText(
                                Constant.messages.getString(
                                        config.isEnabled()
                                                ? PREFIX + ".toolbar.toggle.on.tooltip"
                                                : PREFIX + ".toolbar.toggle.off.tooltip",
                                        config.getFamily()));
                    }
                    for (PresetBinding binding : presetItems) {
                        Preset preset = binding.preset();
                        binding.item()
                                .setSelected(
                                        preset.family().equals(config.getFamily())
                                                && preset
                                                        .sourceUrl()
                                                        .equals(config.getSourceUrl())
                                                && preset.sourceType()
                                                        == config.getSourceType());
                    }
                    CrimsonFontLogPanel panel = logPanel;
                    if (panel != null) {
                        panel.syncConfig();
                    }
                };
        if (toggleItem == null && toolbarButton == null && presetItems.isEmpty()) {
            return;
        }
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    @Override
    public boolean canUnload() {
        return true;
    }

    @Override
    public void unload() {
        CrimsonFontLogPanel panel = logPanel;
        if (panel != null) {
            panel.dispose();
        }
        assetService.close();
        logPanel = null;
        toggleItem = null;
        popupToggleItem = null;
        toolbarButton = null;
        presetItems.clear();
        optionsPanel = null;
        param = null;
        super.unload();
        LOGGER.info("Crimson Font extension unloaded");
    }

    @Override
    public String getAuthor() {
        return "Renico Koen / CrimsonWall";
    }

    @Override
    public String getDescription() {
        return getMessages().getString(PREFIX + ".desc");
    }

    @Override
    public URL getURL() {
        try {
            return URI.create("https://github.com/crimsonwall/crimsonfont").toURL();
        } catch (Exception e) {
            return null;
        }
    }

    /** Returns the configuration params, or {@code null} once unloaded. */
    public CrimsonFontParam getParam() {
        return param;
    }

    /** Returns an immutable settings snapshot, or {@code null} once unloaded. */
    public CrimsonFontSettings getSettings() {
        CrimsonFontParam config = param;
        return config == null ? null : config.snapshot();
    }

    /** Returns the modification log. */
    public ModificationLog getModificationLog() {
        return modificationLog;
    }

    /** Returns the asset service. */
    public FontAssetService getAssetService() {
        return assetService;
    }

    /** Returns the selectable presets. */
    public List<Preset> getPresets() {
        return Collections.unmodifiableList(PRESETS);
    }

    /** Tests a source configuration through the asset service. */
    public SourceProbe testSource(CrimsonFontSettings settings) {
        return assetService.testSource(settings);
    }

    /** Returns the options panel, lazy-initialised. */
    public synchronized OptionsCrimsonFontPanel getOptionsPanel() {
        if (optionsPanel == null) {
            optionsPanel = new OptionsCrimsonFontPanel(this);
        }
        return optionsPanel;
    }

    /**
     * Returns the stylesheet that would be injected with the current configuration, useful for
     * previews and debugging.
     */
    public String getStylePreview() {
        CrimsonFontSettings settings = getSettings();
        if (settings == null) {
            settings = CrimsonFontSettings.defaults();
        }
        SourcePlan plan = assetService.plan(settings);
        return FontInjector.buildInjection(settings, plan.effectiveUrl()).styleBlock();
    }
}
