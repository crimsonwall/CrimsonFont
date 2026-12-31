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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.model.Model;
import org.parosproxy.paros.model.OptionsParam;
import org.zaproxy.zap.utils.I18N;

/** Headless coverage for the Swing options panel, preview, validation and settings round-trip. */
class OptionsCrimsonFontPanelTest {

    private static final String BUNDLE_NAME =
            "com.crimsonwall.crimsonfont.resources.Messages";

    private static final List<String> REQUIRED_KEYS =
            List.of(
                    "crimsonfont.desc",
                    "crimsonfont.menu.toggle",
                    "crimsonfont.menu.toggle.tooltip",
                    "crimsonfont.menu.presets",
                    "crimsonfont.menu.preset.tooltip",
                    "crimsonfont.menu.diagnostics",
                    "crimsonfont.toolbar.toggle.tooltip",
                    "crimsonfont.toolbar.toggle.on.tooltip",
                    "crimsonfont.toolbar.toggle.off.tooltip",
                    "crimsonfont.popup.toggleSite",
                    "crimsonfont.panel.title",
                    "crimsonfont.panel.time",
                    "crimsonfont.panel.result",
                    "crimsonfont.panel.reason",
                    "crimsonfont.panel.url",
                    "crimsonfont.panel.detail",
                    "crimsonfont.panel.before",
                    "crimsonfont.panel.after",
                    "crimsonfont.panel.refresh",
                    "crimsonfont.panel.clear",
                    "crimsonfont.panel.summary",
                    "crimsonfont.options.title",
                    "crimsonfont.options.enabled",
                    "crimsonfont.options.enabled.tooltip",
                    "crimsonfont.options.reset",
                    "crimsonfont.options.reset.tooltip",
                    "crimsonfont.options.tab.font",
                    "crimsonfont.options.tab.behaviour",
                    "crimsonfont.options.tab.preview",
                    "crimsonfont.options.valid",
                    "crimsonfont.options.font.intro",
                    "crimsonfont.options.preset",
                    "crimsonfont.options.family",
                    "crimsonfont.options.family.hint",
                    "crimsonfont.options.fallback",
                    "crimsonfont.options.fallback.hint",
                    "crimsonfont.options.sourceType",
                    "crimsonfont.options.sourceType.auto",
                    "crimsonfont.options.sourceType.local",
                    "crimsonfont.options.sourceType.local_file",
                    "crimsonfont.options.sourceType.font_file",
                    "crimsonfont.options.sourceType.stylesheet",
                    "crimsonfont.options.sourceType.builtin",
                    "crimsonfont.options.chooseFile",
                    "crimsonfont.options.chooseFile.tooltip",
                    "crimsonfont.options.chooseFile.title",
                    "crimsonfont.options.source",
                    "crimsonfont.options.source.hint",
                    "crimsonfont.options.testSource",
                    "crimsonfont.options.testSource.tooltip",
                    "crimsonfont.options.testing",
                    "crimsonfont.options.weight",
                    "crimsonfont.options.style",
                    "crimsonfont.options.preview.title",
                    "crimsonfont.options.preview.invalid",
                    "crimsonfont.options.cspMode",
                    "crimsonfont.options.cspMode.relax",
                    "crimsonfont.options.cspMode.strip",
                    "crimsonfont.options.cspMode.leave",
                    "crimsonfont.options.csp.warning",
                    "crimsonfont.options.csp.relax",
                    "crimsonfont.options.csp.strip",
                    "crimsonfont.options.csp.leave",
                    "crimsonfont.options.scope",
                    "crimsonfont.options.scope.all",
                    "crimsonfont.options.scope.in_scope",
                    "crimsonfont.options.excludePatterns",
                    "crimsonfont.options.excludePatterns.tooltip",
                    "crimsonfont.options.excludePatterns.hint",
                    "crimsonfont.options.networkFontReplacement",
                    "crimsonfont.options.networkFontReplacement.tooltip",
                    "crimsonfont.options.injectScript",
                    "crimsonfont.options.injectScript.tooltip",
                    "crimsonfont.options.revealHiddenText",
                    "crimsonfont.options.revealHiddenText.tooltip",
                    "crimsonfont.options.resetTypography",
                    "crimsonfont.options.resetTypography.tooltip",
                    "crimsonfont.options.preserveIconFonts",
                    "crimsonfont.options.preserveIconFonts.tooltip",
                    "crimsonfont.options.iconSelectors",
                    "crimsonfont.options.iconFont.note",
                    "crimsonfont.options.skipAttachments",
                    "crimsonfont.options.skipAttachments.tooltip",
                    "crimsonfont.options.invalidFamily",
                    "crimsonfont.options.invalidFallback",
                    "crimsonfont.options.invalidSource",
                    "crimsonfont.options.invalidLocalFile",
                    "crimsonfont.options.mixedContent",
                    "crimsonfont.options.invalidExclude",
                    "crimsonfont.options.invalidIconSelectors",
                    "crimsonfont.options.invalidVariant",
                    "crimsonfont.api.desc",
                    "crimsonfont.api.view.status",
                    "crimsonfont.api.view.log",
                    "crimsonfont.api.view.presets",
                    "crimsonfont.api.action.setEnabled",
                    "crimsonfont.api.action.setFont",
                    "crimsonfont.api.action.setCspMode",
                    "crimsonfont.api.action.setOption",
                    "crimsonfont.api.action.clearLog",
                    "crimsonfont.api.action.testSource",
                    "crimsonfont.preset.sansbullshit",
                    "crimsonfont.preset.sansserif",
                    "crimsonfont.preset.monospace",
                    "crimsonfont.preset.comicsans",
                    "crimsonfont.options.customPreset",
                    "crimsonfont.options.preset.tooltip",
                    "crimsonfont.options.family.tooltip",
                    "crimsonfont.options.fallback.tooltip",
                    "crimsonfont.options.sourceType.tooltip",
                    "crimsonfont.options.source.tooltip",
                    "crimsonfont.options.weight.tooltip",
                    "crimsonfont.options.style.tooltip",
                    "crimsonfont.options.cspMode.tooltip",
                    "crimsonfont.options.scope.tooltip",
                    "crimsonfont.options.iconSelectors.tooltip",
                    "crimsonfont.options.section.csp",
                    "crimsonfont.options.section.scope",
                    "crimsonfont.options.section.rendering",
                    "crimsonfont.options.preview.sample",
                    "crimsonfont.options.preview.sample.tooltip",
                    "crimsonfont.options.preview.note",
                    "crimsonfont.options.preview.cssHint",
                    "crimsonfont.options.preview.css.tooltip",
                    "crimsonfont.options.copyCss",
                    "crimsonfont.options.copyCss.tooltip",
                    "crimsonfont.options.copied",
                    "crimsonfont.options.copyFailed",
                    "crimsonfont.options.injectScript.revealForced.tooltip",
                    "crimsonfont.options.test.ok",
                    "crimsonfont.options.test.problem",
                    "crimsonfont.options.test.error",
                    "crimsonfont.panel.refresh.tooltip",
                    "crimsonfont.panel.clear.tooltip",
                    "crimsonfont.panel.noMatch",
                    "crimsonfont.panel.all",
                    "crimsonfont.panel.filter",
                    "crimsonfont.panel.search",
                    "crimsonfont.panel.search.tooltip",
                    "crimsonfont.panel.details",
                    "crimsonfont.panel.details.empty",
                    "crimsonfont.panel.empty",
                    "crimsonfont.panel.outcome.modified",
                    "crimsonfont.panel.outcome.skipped",
                    "crimsonfont.panel.outcome.error",
                    "crimsonfont.panel.reason.html",
                    "crimsonfont.panel.reason.font",
                    "crimsonfont.panel.reason.charset",
                    "crimsonfont.panel.reason.encoding",
                    "crimsonfont.panel.reason.too-large",
                    "crimsonfont.panel.reason.attachment",
                    "crimsonfont.panel.reason.cache-304",
                    "crimsonfont.panel.reason.font-encoding",
                    "crimsonfont.panel.reason.exception",
                    "crimsonfont.popup.excludeSite",
                    "crimsonfont.popup.includeSite",
                    "crimsonfont.options.blockRemoteFontRequests",
                    "crimsonfont.options.blockRemoteFontRequests.tooltip",
                    "crimsonfont.options.securityAudit",
                    "crimsonfont.options.securityAudit.tooltip",
                    "crimsonfont.pscan.name",
                    "crimsonfont.panel.outcome.finding",
                    "crimsonfont.panel.reason.font-request",
                    "crimsonfont.panel.reason.font-binary",
                    "crimsonfont.panel.reason.audit-hidden-text",
                    "crimsonfont.panel.reason.audit-font-unicode-range-oracle");

    @BeforeAll
    static void registerMessages() {
        Model.getSingleton();
        if (Constant.messages == null) {
            Constant.messages = new I18N(Locale.ENGLISH);
        }
        ResourceBundle bundle =
                ResourceBundle.getBundle(
                        BUNDLE_NAME, Locale.ENGLISH, OptionsCrimsonFontPanelTest.class.getClassLoader());
        if (!Constant.messages.containsKey("crimsonfont.desc")) {
            Constant.messages.addMessageBundle("crimsonfont", bundle);
        }
    }

    private static ResourceBundle bundle() {
        return ResourceBundle.getBundle(
                BUNDLE_NAME, Locale.ENGLISH, OptionsCrimsonFontPanelTest.class.getClassLoader());
    }

    private static CrimsonFontParam newParam() {
        CrimsonFontParam param = new CrimsonFontParam();
        param.load(new PropertiesConfiguration());
        return param;
    }

    private static OptionsParam newOptions(CrimsonFontParam param) {
        OptionsParam options = new OptionsParam();
        options.load(new PropertiesConfiguration());
        options.addParamSet(param);
        return options;
    }

    private static OptionsCrimsonFontPanel newPanel() {
        return new OptionsCrimsonFontPanel(new ExtensionCrimsonFont());
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void everyMessageKeyTheAddOnNeedsIsPresent() {
        for (String key : REQUIRED_KEYS) {
            assertTrue(Constant.messages.containsKey(key), "missing message key: " + key);
        }
        assertFalse(Constant.messages.getString("crimsonfont.desc").startsWith("crimsonfont."));
    }

    @Test
    void settingsRoundTripThroughThePanel() throws Exception {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        param.setEnabled(false);
        param.setFamily("Roboto Mono");
        param.setFallbackFamily("monospace");
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl("https://example.com/fonts/x.woff2");
        param.setCspMode(CspMode.STRIP);
        param.setNetworkFontReplacement(false);
        param.setInjectScript(false);
        param.setRevealHiddenText(true);
        param.setResetTypography(true);
        param.setPreserveIconFonts(true);
        param.setIconSelectors(".fa,.icon");
        param.setSkipAttachments(true);
        param.setScopeMode(ScopeMode.IN_SCOPE);
        param.setExcludePatterns("^https://example\\.com/private");
        param.setFontWeight("700");
        param.setFontStyle("italic");

        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);

        // Simulate somebody changing the stored settings behind the panel's back.
        param.setEnabled(true);
        param.setFamily("Something Else");
        param.setSourceUrl("");
        param.setCspMode(CspMode.LEAVE);

        panel.validateParam(options);
        panel.saveParam(options);

        assertFalse(param.isEnabled());
        assertEquals("Roboto Mono", param.getFamily());
        assertEquals("monospace", param.getFallbackFamily());
        assertEquals(SourceType.FONT_FILE, param.getSourceType());
        assertEquals("https://example.com/fonts/x.woff2", param.getSourceUrl());
        assertEquals(CspMode.STRIP, param.getCspMode());
        assertFalse(param.isNetworkFontReplacement());
        assertTrue(param.isInjectScript(), "reveal mode forces script injection on save");
        assertTrue(param.isRevealHiddenText());
        assertTrue(param.isResetTypography());
        assertTrue(param.isPreserveIconFonts());
        assertEquals(".fa,.icon", param.getIconSelectors());
        assertTrue(param.isSkipAttachments());
        assertEquals(ScopeMode.IN_SCOPE, param.getScopeMode());
        assertEquals("^https://example\\.com/private", param.getExcludePatterns());
        assertEquals("700", param.getFontWeight());
        assertEquals("italic", param.getFontStyle());
    }

    @Test
    void panelAcceptsALocallyInstalledFont() throws Exception {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        param.setFamily("Comic Sans MS");
        param.setSourceUrl("");

        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        panel.validateParam(options);
        panel.saveParam(options);

        assertEquals("", param.getSourceUrl());
        assertEquals(SourceType.LOCAL, param.getSourceType());
        assertEquals("Comic Sans MS", param.getFamily());
    }

    @Test
    void settingsAreReadFromTheOptionsContainerZAPHandsOver() throws Exception {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        param.setFamily("Comic Sans MS");

        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        panel.saveParam(options);

        assertEquals("Comic Sans MS", param.getFamily());
        assertThrows(ClassCastException.class, () -> panel.initParam(param));
    }

    @Test
    void validationRejectsAFamilyThatCouldEscapeTheStylesheet() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        JTextField family = field(panel, "familyField");
        family.setText("x}body{font-family:\"y");

        assertThrows(Exception.class, () -> panel.validateParam(options));
        javax.swing.JTextArea validation = field(panel, "validationLabel");
        assertNotNull(validation.getText());
        assertFalse(validation.getText().equals(Constant.messages.getString("crimsonfont.options.valid")));
    }

    @Test
    void validationRejectsANonHttpSourceUrl() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl("https://example.com/ok.woff2");
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        JTextField source = field(panel, "sourceField");
        source.setText("file:///etc/passwd");

        assertThrows(Exception.class, () -> panel.validateParam(options));
    }

    @Test
    void validationRejectsBadExcludePatternsAndIconSelectors() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);

        JTextArea patterns = field(panel, "excludePatternsArea");
        patterns.setText("(");
        assertThrows(Exception.class, () -> panel.validateParam(options));
        patterns.setText("");

        JCheckBox preserve = field(panel, "preserveIconsCheckbox");
        preserve.setSelected(true);
        JTextField selectors = field(panel, "iconSelectorsField");
        selectors.setText("{}");
        assertThrows(Exception.class, () -> panel.validateParam(options));
    }

    @Test
    void validationAcceptsAGoogleFontsStylesheetUrl() throws Exception {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        param.setFamily("Roboto");
        param.setSourceType(SourceType.STYLESHEET);
        param.setSourceUrl("https://fonts.googleapis.com/css2?family=Roboto&display=swap");

        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        panel.validateParam(options);
    }

    @Test
    void panelShowsEffectiveCssPreviewAndValidationState() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);

        JTextArea preview = field(panel, "cssPreviewArea");
        assertTrue(preview.getText().contains("data-crimsonfont"), preview.getText());
        assertTrue(preview.getText().contains("/__crimsonfont__/font.ttf"), preview.getText());
        javax.swing.JTextArea validation = field(panel, "validationLabel");
        assertEquals(
                Constant.messages.getString("crimsonfont.options.valid"), validation.getText());
        JLabel sample = field(panel, "previewLabel");
        assertNotNull(sample.getFont());
    }

    @Test
    void refreshShowsWarningForSelectedCspMode() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        javax.swing.JTextArea warning = field(panel, "cspWarningLabel");
        assertTrue(warning.getText().contains("Relax"), warning.getText());
    }

    @Test
    void validationLabelIsGlobalAndPresetSwitchesToCustomOnEdit() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);

        javax.swing.JTextArea validation = field(panel, "validationLabel");
        assertEquals(panel, validation.getParent());
        JComboBox<?> presetCombo = field(panel, "presetCombo");
        assertEquals(1, presetCombo.getSelectedIndex(), "default configuration matches bundled preset");

        JTextField family = field(panel, "familyField");
        family.setText("Another Font");
        assertEquals(0, presetCombo.getSelectedIndex(), "manual edit must switch to Custom");
        assertEquals(
                Constant.messages.getString("crimsonfont.options.valid"), validation.getText());
    }

    @Test
    void revealHiddenTextAutomaticallyEnablesAndLocksScriptCheckbox() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        param.setRevealHiddenText(false);
        param.setInjectScript(false);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);

        JCheckBox reveal = field(panel, "revealCheckbox");
        JCheckBox script = field(panel, "scriptCheckbox");
        assertTrue(script.isEnabled());
        assertFalse(script.isSelected());

        reveal.doClick();
        assertTrue(script.isSelected());
        assertFalse(script.isEnabled());

        reveal.doClick();
        assertTrue(script.isEnabled());
    }

    @Test
    void chooseFileButtonIsAlwaysAvailable() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        JButton choose = field(panel, "chooseFileButton");
        assertTrue(choose.isEnabled());
        JButton test = field(panel, "testButton");
        assertTrue(test.isEnabled());
    }

    @Test
    void resetRestoresAllSettingsToDefaults() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);

        JTextField family = field(panel, "familyField");
        family.setText("Other Font");
        JTextArea exclude = field(panel, "excludePatternsArea");
        exclude.setText("^https://private/.*");
        @SuppressWarnings("unchecked")
        JComboBox<com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode> csp =
                field(panel, "cspModeCombo");
        csp.setSelectedItem(com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode.STRIP);
        JCheckBox reveal = field(panel, "revealCheckbox");
        reveal.doClick();

        panel.reset();

        assertEquals("SansBullshitSans", family.getText());
        assertEquals("", exclude.getText());
        assertEquals(
                com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode.RELAX,
                csp.getSelectedItem());
        assertFalse(reveal.isSelected());
    }

    @Test
    void securityOptionsRoundTripThroughPanel() throws Exception {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        JCheckBox block = field(panel, "blockRemoteCheckbox");
        JCheckBox audit = field(panel, "auditCheckbox");
        assertTrue(block.isSelected());
        assertFalse(audit.isSelected());

        audit.doClick();
        block.doClick();
        panel.saveParam(options);

        assertTrue(param.isSecurityAudit());
        assertFalse(param.isBlockRemoteFontRequests());
    }

    @Test
    void clearExclusionsButtonIsAvailableAndWorks() {
        CrimsonFontParam param = newParam();
        OptionsParam options = newOptions(param);
        OptionsCrimsonFontPanel panel = newPanel();
        panel.initParam(options);
        JTextArea patterns = field(panel, "excludePatternsArea");
        patterns.setText("^https://private/.*");
        JButton clear = field(panel, "clearExclusionsButton");
        assertTrue(clear.isEnabled());
        clear.doClick();
        assertEquals("", patterns.getText());
    }

    @Test
    void extensionExposesDescriptionUrlDefaultsAndPresets() {
        ExtensionCrimsonFont extension = new ExtensionCrimsonFont();
        extension.setMessages(bundle());

        assertNotNull(extension.getAuthor());
        assertNotNull(extension.getDescription());
        assertFalse(extension.getDescription().startsWith("crimsonfont."));
        assertTrue(extension.getURL().toString().contains("crimsonfont"));
        assertTrue(extension.canUnload());
        assertEquals("SansBullshitSans", CrimsonFontParam.DEFAULT_FAMILY);
        assertTrue(extension.getStylePreview().contains(CrimsonFontParam.DEFAULT_FAMILY));
        assertNull(extension.getParam(), "param only exists once the add-on is hooked");
        assertFalse(extension.getPresets().isEmpty());
        assertNotNull(extension.getModificationLog());
        assertTrue(extension.getAssetService().builtinFontBytes().length > 1000);
        assertTrue(CrimsonFontIcon.icon().getIconWidth() > 0);
    }
}
