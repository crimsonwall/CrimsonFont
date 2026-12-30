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
package com.crimsonwall.crimsonfont.ui;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.ExtensionCrimsonFont.Preset;
import com.crimsonwall.crimsonfont.assets.FontAssetService.Kind;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourcePlan;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourceProbe;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.model.OptionsParam;
import org.parosproxy.paros.view.AbstractParamPanel;
import org.zaproxy.zap.utils.DisplayUtils;

/**
 * Options panel for CrimsonFont: Font, Behaviour/scope and Preview tabs, with presets, source
 * validation/testing, a rendered sample, effective CSS preview, global validation status, explicit
 * CSP modes and accessible labels/tooltips.
 */
@SuppressWarnings("serial")
public class OptionsCrimsonFontPanel extends AbstractParamPanel {

    private static final long serialVersionUID = 1L;
    private static final int HINT_WIDTH = 340;

    private final transient ExtensionCrimsonFont extension;

    private JCheckBox enabledCheckbox;
    private JComboBox<String> presetCombo;
    private JTextField familyField;
    private JTextField fallbackField;
    private JComboBox<SourceType> sourceTypeCombo;
    private JTextField sourceField;
    private JButton testButton;
    private JButton chooseFileButton;
    private JButton resetFontButton;
    private JButton copyCssButton;
    private JButton clearExclusionsButton;
    private JLabel testStatusLabel;
    private JLabel previewLabel;
    private Font defaultPreviewFont;
    private JComboBox<String> weightCombo;
    private JComboBox<String> styleCombo;
    private JTextArea cssPreviewArea;
    private JLabel validationLabel;
    private JComboBox<CspMode> cspModeCombo;
    private JLabel cspWarningLabel;
    private JCheckBox networkCheckbox;
    private JCheckBox blockRemoteCheckbox;
    private JCheckBox auditCheckbox;
    private JCheckBox scriptCheckbox;
    private JCheckBox revealCheckbox;
    private JCheckBox resetTypographyCheckbox;
    private JCheckBox preserveIconsCheckbox;
    private JTextField iconSelectorsField;
    private JCheckBox skipAttachmentsCheckbox;
    private JComboBox<ScopeMode> scopeCombo;
    private JTextArea excludePatternsArea;

    private boolean updating;
    private long editRevision;
    private List<Preset> presets = List.of();

    /**
     * Constructs the options panel.
     *
     * @param extension the parent extension
     */
    @SuppressWarnings("this-escape")
    public OptionsCrimsonFontPanel(ExtensionCrimsonFont extension) {
        this.extension = extension;
        setName(Constant.messages.getString("crimsonfont.options.title"));
        initComponents();
    }

    private void initComponents() {
        setLayout(new BorderLayout(6, 6));
        presets = extension.getPresets();

        JPanel header = new JPanel(new GridBagLayout());
        GridBagConstraints h = new GridBagConstraints();
        h.gridx = 0;
        h.gridy = 0;
        h.anchor = GridBagConstraints.WEST;
        h.insets = new Insets(2, 4, 2, 4);
        enabledCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.enabled"));
        enabledCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.enabled.tooltip"));
        enabledCheckbox
                .getAccessibleContext()
                .setAccessibleDescription(
                        Constant.messages.getString("crimsonfont.options.enabled.tooltip"));
        header.add(enabledCheckbox, h);
        h.gridx = 1;
        h.weightx = 1.0;
        h.anchor = GridBagConstraints.EAST;
        resetFontButton = new JButton(Constant.messages.getString("crimsonfont.options.reset"));
        resetFontButton.setToolTipText(
                Constant.messages.getString("crimsonfont.options.reset.tooltip"));
        resetFontButton.addActionListener(e -> resetFontDefaults());
        header.add(resetFontButton, h);
        add(header, BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(Constant.messages.getString("crimsonfont.options.tab.font"), createFontTab());
        tabs.addTab(
                Constant.messages.getString("crimsonfont.options.tab.behaviour"),
                createBehaviourTab());
        tabs.addTab(
                Constant.messages.getString("crimsonfont.options.tab.preview"), createPreviewTab());
        tabs.setToolTipTextAt(
                0, Constant.messages.getString("crimsonfont.options.tab.font.tooltip"));
        tabs.setToolTipTextAt(
                1, Constant.messages.getString("crimsonfont.options.tab.behaviour.tooltip"));
        tabs.setToolTipTextAt(
                2, Constant.messages.getString("crimsonfont.options.tab.preview.tooltip"));
        add(tabs, BorderLayout.CENTER);

        validationLabel = new JLabel(" ");
        validationLabel.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        add(validationLabel, BorderLayout.SOUTH);

        wireListeners();
        updateSourceFieldState();
        syncRevealScriptState();
        updatePreview();
    }

    private JPanel createFontTab() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = baseConstraints();
        int row = 0;

        addHint(panel, gbc, row++, Constant.messages.getString("crimsonfont.options.font.intro"));

        presetCombo = new JComboBox<>();
        presetCombo.addItem(customPresetLabel());
        for (Preset preset : presets) {
            presetCombo.addItem(preset.displayName());
        }
        addRow(
                panel,
                gbc,
                row++,
                "crimsonfont.options.preset",
                presetCombo,
                "crimsonfont.options.preset.tooltip");

        familyField = new JTextField(24);
        addRow(
                panel,
                gbc,
                row++,
                "crimsonfont.options.family",
                familyField,
                "crimsonfont.options.family.tooltip");
        addHint(panel, gbc, row++, Constant.messages.getString("crimsonfont.options.family.hint"));

        fallbackField = new JTextField(24);
        addRow(
                panel,
                gbc,
                row++,
                "crimsonfont.options.fallback",
                fallbackField,
                "crimsonfont.options.fallback.tooltip");
        addHint(panel, gbc, row++, Constant.messages.getString("crimsonfont.options.fallback.hint"));

        sourceTypeCombo = new JComboBox<>(SourceType.values());
        sourceTypeCombo.setRenderer(
                localizedRenderer(
                        type ->
                                Constant.messages.getString(
                                        "crimsonfont.options.sourceType."
                                                + type.name().toLowerCase(Locale.ROOT))));
        addRow(
                panel,
                gbc,
                row++,
                "crimsonfont.options.sourceType",
                sourceTypeCombo,
                "crimsonfont.options.sourceType.tooltip");

        sourceField = new JTextField(24);
        addRow(
                panel,
                gbc,
                row++,
                "crimsonfont.options.source",
                sourceField,
                "crimsonfont.options.source.tooltip");
        addHint(panel, gbc, row++, Constant.messages.getString("crimsonfont.options.source.hint"));

        JPanel sourceButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        testButton = new JButton(Constant.messages.getString("crimsonfont.options.testSource"));
        testButton.setToolTipText(
                Constant.messages.getString("crimsonfont.options.testSource.tooltip"));
        testButton.addActionListener(e -> testSource());
        chooseFileButton =
                new JButton(Constant.messages.getString("crimsonfont.options.chooseFile"));
        chooseFileButton.setToolTipText(
                Constant.messages.getString("crimsonfont.options.chooseFile.tooltip"));
        chooseFileButton.addActionListener(e -> chooseLocalFontFile());
        sourceButtons.add(testButton);
        sourceButtons.add(chooseFileButton);
        addFullRow(panel, gbc, row++, sourceButtons);
        testStatusLabel = new JLabel(" ");
        testStatusLabel.setBorder(BorderFactory.createEmptyBorder(0, 2, 2, 2));
        addFullRow(panel, gbc, row++, testStatusLabel);

        weightCombo =
                new JComboBox<>(
                        new String[] {
                            "400", "normal", "bold", "100", "200", "300", "500", "600", "700",
                            "800", "900"
                        });
        styleCombo = new JComboBox<>(new String[] {"normal", "italic", "oblique"});
        weightCombo.setToolTipText(
                Constant.messages.getString("crimsonfont.options.weight.tooltip"));
        styleCombo.setToolTipText(
                Constant.messages.getString("crimsonfont.options.style.tooltip"));
        JPanel variants = new JPanel(new GridBagLayout());
        GridBagConstraints v = new GridBagConstraints();
        v.insets = new Insets(0, 0, 0, 8);
        v.anchor = GridBagConstraints.WEST;
        JLabel weightLabel = new JLabel(Constant.messages.getString("crimsonfont.options.weight"));
        weightLabel.setLabelFor(weightCombo);
        variants.add(weightLabel, v);
        v.gridx = 1;
        variants.add(weightCombo, v);
        v.gridx = 2;
        JLabel styleLabel = new JLabel(Constant.messages.getString("crimsonfont.options.style"));
        styleLabel.setLabelFor(styleCombo);
        variants.add(styleLabel, v);
        v.gridx = 3;
        variants.add(styleCombo, v);
        addRow(panel, gbc, row++, null, variants, null);

        JPanel previewCard = new JPanel(new BorderLayout(4, 4));
        previewCard.setBorder(
                BorderFactory.createTitledBorder(
                        Constant.messages.getString("crimsonfont.options.preview.title")));
        previewLabel = new JLabel(Constant.messages.getString("crimsonfont.options.preview.sample"));
        defaultPreviewFont = previewLabel.getFont();
        previewLabel.setFont(defaultPreviewFont.deriveFont(16f));
        previewLabel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        previewLabel.setToolTipText(
                Constant.messages.getString("crimsonfont.options.preview.sample.tooltip"));
        previewCard.add(previewLabel, BorderLayout.CENTER);
        previewCard.add(
                wrapLabel(Constant.messages.getString("crimsonfont.options.preview.note"), HINT_WIDTH),
                BorderLayout.SOUTH);
        addFullRow(panel, gbc, row++, previewCard);

        gbc.gridy = row;
        gbc.weighty = 1.0;
        panel.add(new JPanel(), gbc);
        return panel;
    }

    private JPanel createBehaviourTab() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints outer = baseConstraints();
        int sectionRow = 0;

        JPanel cspSection = section(Constant.messages.getString("crimsonfont.options.section.csp"));
        GridBagConstraints cspGbc = baseConstraints();
        cspModeCombo = new JComboBox<>(CspMode.values());
        cspModeCombo.setRenderer(
                localizedRenderer(
                        mode ->
                                Constant.messages.getString(
                                        "crimsonfont.options.cspMode."
                                                + mode.name().toLowerCase(Locale.ROOT))));
        addRow(
                cspSection,
                cspGbc,
                0,
                "crimsonfont.options.cspMode",
                cspModeCombo,
                "crimsonfont.options.cspMode.tooltip");
        cspWarningLabel = wrapLabel(Constant.messages.getString("crimsonfont.options.csp.warning"), HINT_WIDTH);
        addFullRow(cspSection, cspGbc, 1, cspWarningLabel);
        addSection(panel, outer, sectionRow++, cspSection);

        JPanel scopeSection = section(Constant.messages.getString("crimsonfont.options.section.scope"));
        GridBagConstraints scopeGbc = baseConstraints();
        int scopeRow = 0;
        scopeCombo = new JComboBox<>(ScopeMode.values());
        scopeCombo.setRenderer(
                localizedRenderer(
                        scope ->
                                Constant.messages.getString(
                                        "crimsonfont.options.scope."
                                                + scope.name().toLowerCase(Locale.ROOT))));
        addRow(
                scopeSection,
                scopeGbc,
                scopeRow++,
                "crimsonfont.options.scope",
                scopeCombo,
                "crimsonfont.options.scope.tooltip");

        excludePatternsArea = new JTextArea(3, 28);
        excludePatternsArea.setLineWrap(false);
        excludePatternsArea.setToolTipText(
                Constant.messages.getString("crimsonfont.options.excludePatterns.tooltip"));
        JScrollPane excludeScroll = new JScrollPane(excludePatternsArea);
        JPanel excludePanel = new JPanel(new BorderLayout(4, 0));
        excludePanel.add(excludeScroll, BorderLayout.CENTER);
        clearExclusionsButton =
                new JButton(Constant.messages.getString("crimsonfont.options.clearExclusions"));
        clearExclusionsButton.setToolTipText(
                Constant.messages.getString("crimsonfont.options.clearExclusions.tooltip"));
        clearExclusionsButton.addActionListener(e -> excludePatternsArea.setText(""));
        excludePanel.add(clearExclusionsButton, BorderLayout.EAST);
        addRow(
                scopeSection,
                scopeGbc,
                scopeRow++,
                "crimsonfont.options.excludePatterns",
                excludePanel,
                null);
        addHint(
                scopeSection,
                scopeGbc,
                scopeRow++,
                Constant.messages.getString("crimsonfont.options.excludePatterns.hint"));

        skipAttachmentsCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.skipAttachments"));
        skipAttachmentsCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.skipAttachments.tooltip"));
        addFullRow(scopeSection, scopeGbc, scopeRow++, skipAttachmentsCheckbox);
        addSection(panel, outer, sectionRow++, scopeSection);

        JPanel renderingSection =
                section(Constant.messages.getString("crimsonfont.options.section.rendering"));
        GridBagConstraints renderGbc = baseConstraints();
        int renderRow = 0;
        networkCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.networkFontReplacement"));
        networkCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.networkFontReplacement.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, networkCheckbox);

        blockRemoteCheckbox =
                new JCheckBox(Constant.messages.getString("crimsonfont.options.blockRemoteFontRequests"));
        blockRemoteCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.blockRemoteFontRequests.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, blockRemoteCheckbox);

        auditCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.securityAudit"));
        auditCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.securityAudit.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, auditCheckbox);

        scriptCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.injectScript"));
        scriptCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.injectScript.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, scriptCheckbox);

        revealCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.revealHiddenText"));
        revealCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.revealHiddenText.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, revealCheckbox);

        resetTypographyCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.resetTypography"));
        resetTypographyCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.resetTypography.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, resetTypographyCheckbox);

        preserveIconsCheckbox = new JCheckBox(Constant.messages.getString("crimsonfont.options.preserveIconFonts"));
        preserveIconsCheckbox.setToolTipText(
                Constant.messages.getString("crimsonfont.options.preserveIconFonts.tooltip"));
        addFullRow(renderingSection, renderGbc, renderRow++, preserveIconsCheckbox);
        iconSelectorsField = new JTextField(24);
        addRow(
                renderingSection,
                renderGbc,
                renderRow++,
                "crimsonfont.options.iconSelectors",
                iconSelectorsField,
                "crimsonfont.options.iconSelectors.tooltip");
        addHint(
                renderingSection,
                renderGbc,
                renderRow++,
                Constant.messages.getString("crimsonfont.options.iconFont.note"));
        addSection(panel, outer, sectionRow++, renderingSection);

        outer.gridy = sectionRow;
        outer.weighty = 1.0;
        panel.add(new JPanel(), outer);
        return panel;
    }

    private JPanel createPreviewTab() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.add(
                wrapLabel(Constant.messages.getString("crimsonfont.options.preview.cssHint"), HINT_WIDTH),
                BorderLayout.CENTER);
        copyCssButton = new JButton(Constant.messages.getString("crimsonfont.options.copyCss"));
        copyCssButton.setToolTipText(
                Constant.messages.getString("crimsonfont.options.copyCss.tooltip"));
        copyCssButton.addActionListener(this::copyCss);
        top.add(copyCssButton, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        cssPreviewArea = new JTextArea(18, 64);
        cssPreviewArea.setEditable(false);
        cssPreviewArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        cssPreviewArea.setLineWrap(false);
        cssPreviewArea.setToolTipText(
                Constant.messages.getString("crimsonfont.options.preview.css.tooltip"));
        panel.add(
                new JScrollPane(
                        cssPreviewArea,
                        JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                        JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED),
                BorderLayout.CENTER);
        return panel;
    }

    private void copyCss(ActionEvent event) {
        String text = cssPreviewArea.getText();
        try {
            Toolkit.getDefaultToolkit()
                    .getSystemClipboard()
                    .setContents(new StringSelection(text), null);
            copyCssButton.setText(Constant.messages.getString("crimsonfont.options.copied"));
            Timer timer =
                    new Timer(
                            1500,
                            e -> copyCssButton.setText(Constant.messages.getString("crimsonfont.options.copyCss")));
            timer.setRepeats(false);
            timer.start();
        } catch (RuntimeException e) {
            copyCssButton.setText(Constant.messages.getString("crimsonfont.options.copyFailed"));
        }
    }

    private static JPanel section(String title) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createTitledBorder(title));
        return panel;
    }

    private static void addSection(
            JPanel parent, GridBagConstraints gbc, int row, JPanel section) {
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 2;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.NORTHWEST;
        parent.add(section, gbc);
    }

    private static GridBagConstraints baseConstraints() {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.NORTHWEST;
        gbc.insets = new Insets(3, 4, 3, 4);
        return gbc;
    }

    private void addRow(
            JPanel panel,
            GridBagConstraints gbc,
            int row,
            String labelKey,
            Component field,
            String tooltipKey) {
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.weightx = 0.0;
        gbc.gridwidth = 1;
        gbc.fill = GridBagConstraints.NONE;
        gbc.anchor = GridBagConstraints.WEST;
        JLabel label = null;
        if (labelKey != null) {
            label = new JLabel(Constant.messages.getString(labelKey));
            panel.add(label, gbc);
            Component target = field;
            if (field instanceof JScrollPane) {
                target = ((JScrollPane) field).getViewport().getView();
            }
            if (target instanceof JComponent) {
                label.setLabelFor(target);
            }
        }
        gbc.gridx = 1;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        if (tooltipKey != null && field instanceof JComponent) {
            ((JComponent) field).setToolTipText(Constant.messages.getString(tooltipKey));
        }
        if (field instanceof JComponent) {
            JComponent component = (JComponent) field;
            String accessible =
                    label != null
                            ? label.getText().replace(":", "")
                            : Constant.messages.getString("crimsonfont.options.title");
            component.getAccessibleContext().setAccessibleName(accessible);
            if (tooltipKey != null) {
                component
                        .getAccessibleContext()
                        .setAccessibleDescription(Constant.messages.getString(tooltipKey));
            }
        }
        panel.add(field, gbc);
        if (label == null) {
            gbc.gridx = 0;
            gbc.gridwidth = 2;
        }
    }

    private void addFullRow(JPanel panel, GridBagConstraints gbc, int row, Component component) {
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 2;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.WEST;
        panel.add(component, gbc);
    }

    private void addHint(JPanel panel, GridBagConstraints gbc, int row, String text) {
        addFullRow(panel, gbc, row, wrapLabel(text, HINT_WIDTH));
    }

    private static <E> ListCellRenderer<E> localizedRenderer(Function<E, String> labeler) {
        DefaultListCellRenderer base = new DefaultListCellRenderer();
        return (JList<? extends E> list,
                E value,
                int index,
                boolean isSelected,
                boolean cellHasFocus) -> {
            JLabel label =
                    (JLabel)
                            base.getListCellRendererComponent(
                                    list, value, index, isSelected, cellHasFocus);
            label.setText(value == null ? "" : labeler.apply(value));
            return label;
        };
    }

    /** Wraps long text in an escaped HTML label with an explicit width. */
    private static JLabel wrapLabel(String text, int width) {
        String escaped =
                text.replace("&", "&amp;")
                        .replace("<", "&lt;")
                        .replace(">", "&gt;")
                        .replace("\n", "<br>");
        return new JLabel("<html><body style='width: " + width + "px'>" + escaped + "</body></html>");
    }

    private static Color successColor() {
        return DisplayUtils.isDarkLookAndFeel()
                ? new Color(129, 199, 132)
                : new Color(27, 127, 58);
    }

    private static Color warningColor() {
        return DisplayUtils.isDarkLookAndFeel()
                ? new Color(255, 183, 77)
                : new Color(154, 91, 0);
    }

    private static Color errorColor() {
        return DisplayUtils.isDarkLookAndFeel()
                ? new Color(255, 138, 128)
                : new Color(180, 35, 24);
    }

    private void wireListeners() {
        DocumentListener presetAwareListener =
                new DocumentListener() {
                    @Override
                    public void insertUpdate(DocumentEvent e) {
                        onSourceFieldsEdited();
                    }

                    @Override
                    public void removeUpdate(DocumentEvent e) {
                        onSourceFieldsEdited();
                    }

                    @Override
                    public void changedUpdate(DocumentEvent e) {
                        onSourceFieldsEdited();
                    }
                };
        familyField.getDocument().addDocumentListener(presetAwareListener);
        fallbackField.getDocument().addDocumentListener(presetAwareListener);
        sourceField.getDocument().addDocumentListener(presetAwareListener);

        DocumentListener previewListener =
                new DocumentListener() {
                    @Override
                    public void insertUpdate(DocumentEvent e) {
                        updatePreview();
                    }

                    @Override
                    public void removeUpdate(DocumentEvent e) {
                        updatePreview();
                    }

                    @Override
                    public void changedUpdate(DocumentEvent e) {
                        updatePreview();
                    }
                };
        iconSelectorsField.getDocument().addDocumentListener(previewListener);
        excludePatternsArea.getDocument().addDocumentListener(previewListener);

        presetCombo.addActionListener(
                e -> {
                    if (updating) {
                        return;
                    }
                    Object selected = presetCombo.getSelectedItem();
                    for (Preset preset : presets) {
                        if (preset.displayName().equals(selected)) {
                            applyPresetFields(preset);
                            return;
                        }
                    }
                });
        sourceTypeCombo.addActionListener(
                e -> {
                    if (updating) {
                        return;
                    }
                    SourceType type = (SourceType) sourceTypeCombo.getSelectedItem();
                    if (type == SourceType.BUILTIN) {
                        sourceField.setText(CrimsonFontSettings.BUILTIN_SOURCE);
                    } else if (type == SourceType.LOCAL) {
                        sourceField.setText("");
                    }
                    editRevision++;
                    clearTestStatus();
                    updateSourceFieldState();
                    updatePresetSelection();
                    updatePreview();
                });
        weightCombo.addActionListener(e -> onVariantEdited());
        styleCombo.addActionListener(e -> onVariantEdited());
        cspModeCombo.addActionListener(e -> updatePreview());
        scopeCombo.addActionListener(e -> updatePreview());
        for (JCheckBox box :
                new JCheckBox[] {
                    networkCheckbox,
                    blockRemoteCheckbox,
                    auditCheckbox,
                    resetTypographyCheckbox,
                    preserveIconsCheckbox,
                    skipAttachmentsCheckbox,
                    enabledCheckbox
                }) {
            box.addActionListener(e -> updatePreview());
        }
        scriptCheckbox.addActionListener(e -> updatePreview());
        revealCheckbox.addActionListener(
                e -> {
                    if (updating) {
                        return;
                    }
                    syncRevealScriptState();
                    updatePreview();
                });
    }

    private void onSourceFieldsEdited() {
        if (updating) {
            return;
        }
        editRevision++;
        clearTestStatus();
        updatePresetSelection();
        updatePreview();
    }

    private void onVariantEdited() {
        if (updating) {
            return;
        }
        clearTestStatus();
        updatePreview();
    }

    private void clearTestStatus() {
        if (testStatusLabel != null) {
            testStatusLabel.setText(" ");
            testStatusLabel.setToolTipText(null);
        }
    }

    private void setTestStatus(String text, boolean ok, boolean warning) {
        Color color = warning ? warningColor() : (ok ? successColor() : errorColor());
        testStatusLabel.setForeground(color);
        testStatusLabel.setText(wrapLabel(text, HINT_WIDTH).getText());
        testStatusLabel.setToolTipText(text);
    }

    private String customPresetLabel() {
        return Constant.messages.getString("crimsonfont.options.customPreset");
    }

    private void updatePresetSelection() {
        int matching = 0;
        String family = familyField.getText();
        String source = sourceField.getText();
        SourceType type = selectedSourceType();
        for (int i = 0; i < presets.size(); i++) {
            Preset preset = presets.get(i);
            if (preset.family().equals(family)
                    && preset.sourceUrl().equals(source)
                    && preset.sourceType() == type) {
                matching = i + 1;
                break;
            }
        }
        boolean wasUpdating = updating;
        updating = true;
        try {
            presetCombo.setSelectedIndex(matching);
        } finally {
            updating = wasUpdating;
        }
    }

    private void applyPresetFields(Preset preset) {
        updating = true;
        try {
            familyField.setText(preset.family());
            fallbackField.setText(CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY);
            sourceTypeCombo.setSelectedItem(preset.sourceType());
            sourceField.setText(preset.sourceUrl());
            updateSourceFieldState();
            editRevision++;
            clearTestStatus();
        } finally {
            updating = false;
        }
        updatePresetSelection();
        updatePreview();
    }

    private void resetFontDefaults() {
        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        updating = true;
        try {
            familyField.setText(defaults.family());
            fallbackField.setText(defaults.fallbackFamily());
            sourceTypeCombo.setSelectedItem(defaults.sourceType());
            sourceField.setText(defaults.sourceUrl());
            weightCombo.setSelectedItem(defaults.fontWeight());
            styleCombo.setSelectedItem(defaults.fontStyle());
            updateSourceFieldState();
            editRevision++;
            clearTestStatus();
        } finally {
            updating = false;
        }
        updatePresetSelection();
        updatePreview();
    }

    private void resetAllFields(CrimsonFontSettings defaults) {
        updating = true;
        try {
            enabledCheckbox.setSelected(defaults.enabled());
            familyField.setText(defaults.family());
            fallbackField.setText(defaults.fallbackFamily());
            sourceTypeCombo.setSelectedItem(defaults.sourceType());
            sourceField.setText(defaults.sourceUrl());
            weightCombo.setSelectedItem(defaults.fontWeight());
            styleCombo.setSelectedItem(defaults.fontStyle());
            cspModeCombo.setSelectedItem(defaults.cspMode());
            networkCheckbox.setSelected(defaults.networkFontReplacement());
            blockRemoteCheckbox.setSelected(defaults.blockRemoteFontRequests());
            auditCheckbox.setSelected(defaults.securityAudit());
            scriptCheckbox.setSelected(defaults.injectScript());
            revealCheckbox.setSelected(defaults.revealHiddenText());
            resetTypographyCheckbox.setSelected(defaults.resetTypography());
            preserveIconsCheckbox.setSelected(defaults.preserveIconFonts());
            iconSelectorsField.setText(defaults.iconSelectors());
            skipAttachmentsCheckbox.setSelected(defaults.skipAttachments());
            scopeCombo.setSelectedItem(defaults.scopeMode());
            excludePatternsArea.setText(defaults.excludePatterns());
            updateSourceFieldState();
            syncRevealScriptState();
            editRevision++;
            clearTestStatus();
        } finally {
            updating = false;
        }
        updatePresetSelection();
        updatePreview();
    }

    private void chooseLocalFontFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(Constant.messages.getString("crimsonfont.options.chooseFile.title"));
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            if (file != null) {
                updating = true;
                try {
                    sourceTypeCombo.setSelectedItem(SourceType.LOCAL_FILE);
                    sourceField.setText(file.getAbsolutePath());
                    updateSourceFieldState();
                    editRevision++;
                    clearTestStatus();
                } finally {
                    updating = false;
                }
                updatePresetSelection();
                updatePreview();
            }
        }
    }

    private void updateSourceFieldState() {
        SourceType type = selectedSourceType();
        boolean editable =
                type == SourceType.AUTO
                        || type == SourceType.LOCAL_FILE
                        || type == SourceType.FONT_FILE
                        || type == SourceType.STYLESHEET;
        sourceField.setEnabled(editable);
        if (chooseFileButton != null) {
            // Always available: selecting a file switches the source type automatically.
            chooseFileButton.setEnabled(true);
        }
        if (type == SourceType.BUILTIN) {
            sourceField.setText(CrimsonFontSettings.BUILTIN_SOURCE);
        }
        if (testButton != null) {
            testButton.setEnabled(true);
        }
    }

    private void syncRevealScriptState() {
        if (revealCheckbox == null || scriptCheckbox == null) {
            return;
        }
        boolean reveal = revealCheckbox.isSelected();
        if (reveal) {
            scriptCheckbox.setSelected(true);
        }
        scriptCheckbox.setEnabled(!reveal);
        scriptCheckbox.setToolTipText(
                Constant.messages.getString(
                        reveal
                                ? "crimsonfont.options.injectScript.revealForced.tooltip"
                                : "crimsonfont.options.injectScript.tooltip"));
        scriptCheckbox
                .getAccessibleContext()
                .setAccessibleDescription(scriptCheckbox.getToolTipText());
    }

    private SourceType selectedSourceType() {
        Object value = sourceTypeCombo.getSelectedItem();
        return value instanceof SourceType ? (SourceType) value : SourceType.AUTO;
    }

    private CspMode selectedCspMode() {
        Object value = cspModeCombo.getSelectedItem();
        return value instanceof CspMode ? (CspMode) value : CspMode.RELAX;
    }

    private ScopeMode selectedScopeMode() {
        Object value = scopeCombo.getSelectedItem();
        return value instanceof ScopeMode ? (ScopeMode) value : ScopeMode.ALL;
    }

    private CrimsonFontSettings settingsFromFields() {
        return new CrimsonFontSettings(
                enabledCheckbox.isSelected(),
                familyField.getText(),
                fallbackField.getText(),
                sourceField.getText(),
                selectedSourceType(),
                selectedCspMode(),
                networkCheckbox.isSelected(),
                scriptCheckbox.isSelected(),
                revealCheckbox.isSelected(),
                resetTypographyCheckbox.isSelected(),
                preserveIconsCheckbox.isSelected(),
                iconSelectorsField.getText(),
                skipAttachmentsCheckbox.isSelected(),
                selectedScopeMode(),
                excludePatternsArea.getText(),
                String.valueOf(weightCombo.getSelectedItem()),
                String.valueOf(styleCombo.getSelectedItem()),
                blockRemoteCheckbox.isSelected(),
                auditCheckbox.isSelected());
    }

    private String validationError() {
        if (!FontInjector.isValidFamily(familyField.getText())) {
            return Constant.messages.getString("crimsonfont.options.invalidFamily");
        }
        if (!FontInjector.isValidFallback(fallbackField.getText())) {
            return Constant.messages.getString("crimsonfont.options.invalidFallback");
        }
        SourceType type = selectedSourceType();
        String source = sourceField.getText() == null ? "" : sourceField.getText().trim();
        if (type == SourceType.FONT_FILE || type == SourceType.STYLESHEET) {
            if (source.isEmpty()
                    || FontInjector.isBuiltinSource(source)
                    || !FontInjector.isValidSourceUrl(source)) {
                return Constant.messages.getString("crimsonfont.options.invalidSource");
            }
        } else if (type == SourceType.LOCAL_FILE) {
            if (!FontInjector.isReadableLocalFontFile(source)) {
                return Constant.messages.getString("crimsonfont.options.invalidLocalFile");
            }
        } else if (type == SourceType.AUTO) {
            if (!source.isEmpty() && !FontInjector.isValidSourceUrl(source)) {
                return Constant.messages.getString("crimsonfont.options.invalidSource");
            }
        }
        if (!FontInjector.isValidExcludePatterns(excludePatternsArea.getText())) {
            return Constant.messages.getString("crimsonfont.options.invalidExclude");
        }
        if (preserveIconsCheckbox.isSelected()
                && FontInjector.sanitizeSelectorList(iconSelectorsField.getText()).isEmpty()) {
            return Constant.messages.getString("crimsonfont.options.invalidIconSelectors");
        }
        if (!FontInjector.isValidWeight(String.valueOf(weightCombo.getSelectedItem()))
                || !FontInjector.isValidStyle(String.valueOf(styleCombo.getSelectedItem()))) {
            return Constant.messages.getString("crimsonfont.options.invalidVariant");
        }
        return null;
    }

    private String validationWarning(CrimsonFontSettings settings) {
        SourceType type = settings.sourceType();
        String source = settings.sourceUrl().trim().toLowerCase(Locale.ROOT);
        if ((type == SourceType.AUTO || type == SourceType.FONT_FILE || type == SourceType.STYLESHEET)
                && source.startsWith("http://")) {
            return Constant.messages.getString("crimsonfont.options.mixedContent");
        }
        return null;
    }

    private void updateValidationLabel(String error, String warning) {
        if (validationLabel == null) {
            return;
        }
        if (error == null && warning != null) {
            validationLabel.setText(warning);
            validationLabel.setForeground(warningColor());
        } else if (error == null) {
            validationLabel.setText(Constant.messages.getString("crimsonfont.options.valid"));
            validationLabel.setForeground(successColor());
        } else {
            validationLabel.setText(error);
            validationLabel.setForeground(errorColor());
        }
    }

    private void updatePreview() {
        if (updating) {
            return;
        }
        CrimsonFontSettings settings = settingsFromFields();
        String error = validationError();
        String warning = validationWarning(settings);
        updateValidationLabel(error, warning);
        if (cspWarningLabel != null) {
            String cspText =
                    Constant.messages.getString(
                            "crimsonfont.options.csp."
                                    + selectedCspMode().name().toLowerCase(Locale.ROOT));
            cspWarningLabel.setText(wrapLabel(cspText, HINT_WIDTH).getText());
            cspWarningLabel.setToolTipText(cspText);
            cspWarningLabel.setForeground(warningColor());
        }
        // Preview uses the local synthetic URL plan, without fetching anything.
        SourcePlan plan = extension.getAssetService().plan(settings);
        String css = FontInjector.buildInjection(settings, plan.effectiveUrl()).styleBlock();
        if (cssPreviewArea != null) {
            cssPreviewArea.setText(
                    error == null
                            ? css
                            : Constant.messages.getString("crimsonfont.options.preview.invalid")
                                    + "\n\n"
                                    + css);
            cssPreviewArea.setCaretPosition(0);
        }
        updatePreviewFont(settings, plan);
    }

    private void updatePreviewFont(CrimsonFontSettings settings, SourcePlan plan) {
        if (previewLabel == null) {
            return;
        }
        Font font = null;
        try {
            if (plan.kind() == Kind.BUILTIN) {
                byte[] bytes = extension.getAssetService().builtinFontBytes();
                if (bytes.length > 0) {
                    font =
                            Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(bytes))
                                    .deriveFont(16f);
                }
            } else if (plan.kind() == Kind.LOCAL_FILE) {
                byte[] bytes = extension.getAssetService().fontBytes(settings);
                if (bytes != null && bytes.length > 0) {
                    font = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(bytes)).deriveFont(16f);
                }
            } else if (plan.kind() == Kind.LOCAL) {
                String first = firstFamily(settings.family());
                if (!first.isEmpty() && isInstalledFont(first)) {
                    font = new Font(first, Font.PLAIN, 16);
                }
            }
        } catch (Exception e) {
            font = null;
        }
        previewLabel.setFont(font != null ? font : defaultPreviewFont.deriveFont(16f));
    }

    private static String firstFamily(String families) {
        int comma = families.indexOf(',');
        return (comma < 0 ? families : families.substring(0, comma)).trim();
    }

    private static boolean isInstalledFont(String family) {
        try {
            for (String name :
                    GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) {
                if (name.equalsIgnoreCase(family)) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            return false;
        }
        return false;
    }

    private void testSource() {
        CrimsonFontSettings settings = settingsFromFields();
        long revision = editRevision;
        testButton.setEnabled(false);
        setTestStatus(Constant.messages.getString("crimsonfont.options.testing"), true, true);
        new SwingWorker<SourceProbe, Void>() {
            @Override
            protected SourceProbe doInBackground() {
                return extension.testSource(settings);
            }

            @Override
            protected void done() {
                try {
                    SourceProbe probe = get();
                    if (revision != editRevision) {
                        return;
                    }
                    StringBuilder status = new StringBuilder();
                    status.append(
                            Constant.messages.getString(
                                    probe.ok()
                                            ? "crimsonfont.options.test.ok"
                                            : "crimsonfont.options.test.problem"));
                    if (probe.httpStatus() > 0) {
                        status.append(" · HTTP ").append(probe.httpStatus());
                    }
                    if (!probe.contentType().isEmpty()) {
                        status.append(" · ").append(probe.contentType());
                    }
                    if (probe.size() > 0) {
                        status.append(" · ").append(probe.size()).append(" B");
                    }
                    if (!probe.cors().isEmpty()) {
                        status.append(" · CORS ").append(probe.cors());
                    }
                    status.append(" — ").append(probe.message());
                    setTestStatus(status.toString(), probe.ok(), false);
                } catch (Exception e) {
                    if (revision == editRevision) {
                        setTestStatus(
                                Constant.messages.getString(
                                        "crimsonfont.options.test.error", e.getMessage()),
                                false,
                                false);
                    }
                } finally {
                    testButton.setEnabled(true);
                }
            }
        }.execute();
    }

    @Override
    public void initParam(Object obj) {
        CrimsonFontParam param = paramOf(obj);
        updating = true;
        try {
            enabledCheckbox.setSelected(param.isEnabled());
            familyField.setText(param.getFamily());
            fallbackField.setText(param.getFallbackFamily());
            sourceTypeCombo.setSelectedItem(param.getSourceType());
            sourceField.setText(param.getSourceUrl());
            weightCombo.setSelectedItem(param.getFontWeight());
            styleCombo.setSelectedItem(param.getFontStyle());
            cspModeCombo.setSelectedItem(param.getCspMode());
            networkCheckbox.setSelected(param.isNetworkFontReplacement());
            blockRemoteCheckbox.setSelected(param.isBlockRemoteFontRequests());
            auditCheckbox.setSelected(param.isSecurityAudit());
            scriptCheckbox.setSelected(param.isInjectScript());
            revealCheckbox.setSelected(param.isRevealHiddenText());
            resetTypographyCheckbox.setSelected(param.isResetTypography());
            preserveIconsCheckbox.setSelected(param.isPreserveIconFonts());
            iconSelectorsField.setText(param.getIconSelectors());
            skipAttachmentsCheckbox.setSelected(param.isSkipAttachments());
            scopeCombo.setSelectedItem(param.getScopeMode());
            excludePatternsArea.setText(param.getExcludePatterns());
            updateSourceFieldState();
            int matchingPreset = 0;
            for (int i = 0; i < presets.size(); i++) {
                Preset preset = presets.get(i);
                if (preset.family().equals(param.getFamily())
                        && preset.sourceUrl().equals(param.getSourceUrl())
                        && preset.sourceType() == param.getSourceType()) {
                    matchingPreset = i + 1;
                    break;
                }
            }
            presetCombo.setSelectedIndex(matchingPreset);
            editRevision++;
            clearTestStatus();
        } finally {
            updating = false;
        }
        syncRevealScriptState();
        updatePreview();
    }

    @Override
    public void validateParam(Object obj) throws Exception {
        String error = validationError();
        if (error != null) {
            throw new Exception(error);
        }
    }

    @Override
    public void saveParam(Object obj) {
        CrimsonFontParam param = paramOf(obj);
        CrimsonFontSettings settings = settingsFromFields();
        SourceType type = settings.sourceType();

        param.setEnabled(settings.enabled());
        param.setFamily(settings.family());
        param.setFallbackFamily(settings.fallbackFamily());
        param.setSourceType(type);
        if (type == SourceType.BUILTIN) {
            param.setSourceUrl(CrimsonFontSettings.BUILTIN_SOURCE);
        } else if (type == SourceType.LOCAL) {
            param.setSourceUrl("");
        } else {
            param.setSourceUrl(settings.sourceUrl());
        }
        param.setCspMode(settings.cspMode());
        param.setNetworkFontReplacement(settings.networkFontReplacement());
        param.setInjectScript(settings.injectScript());
        param.setRevealHiddenText(settings.revealHiddenText());
        param.setResetTypography(settings.resetTypography());
        param.setPreserveIconFonts(settings.preserveIconFonts());
        param.setIconSelectors(settings.iconSelectors());
        param.setSkipAttachments(settings.skipAttachments());
        param.setScopeMode(settings.scopeMode());
        param.setExcludePatterns(settings.excludePatterns());
        param.setFontWeight(settings.fontWeight());
        param.setFontStyle(settings.fontStyle());
        param.setBlockRemoteFontRequests(settings.blockRemoteFontRequests());
        param.setSecurityAudit(settings.securityAudit());

        extension.applyConfig();
    }

    @Override
    public void reset() {
        resetAllFields(CrimsonFontSettings.defaults());
    }

    @Override
    public String getHelpIndex() {
        return "addon.crimsonfont.options";
    }

    private static CrimsonFontParam paramOf(Object obj) {
        CrimsonFontParam param = ((OptionsParam) obj).getParamSet(CrimsonFontParam.class);
        if (param == null) {
            throw new IllegalStateException(
                    "The CrimsonFont settings are not registered with ZAP's options");
        }
        return param;
    }
}
