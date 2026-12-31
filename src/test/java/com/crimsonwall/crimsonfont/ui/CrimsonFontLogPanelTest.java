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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import java.lang.reflect.Field;
import java.util.Locale;
import java.util.ResourceBundle;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.model.Model;
import org.zaproxy.zap.utils.I18N;

/** Headless tests for the diagnostics panel filters, search, localisation and detail view. */
class CrimsonFontLogPanelTest {

    private static final String BUNDLE_NAME =
            "com.crimsonwall.crimsonfont.resources.Messages";

    @BeforeAll
    static void registerMessages() {
        Model.getSingleton();
        if (Constant.messages == null) {
            Constant.messages = new I18N(Locale.ENGLISH);
        }
        ResourceBundle bundle =
                ResourceBundle.getBundle(
                        BUNDLE_NAME,
                        Locale.ENGLISH,
                        CrimsonFontLogPanelTest.class.getClassLoader());
        if (!Constant.messages.containsKey("crimsonfont.desc")) {
            Constant.messages.addMessageBundle("crimsonfont", bundle);
        }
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

    private static ModificationLog sampleLog() {
        ModificationLog log = new ModificationLog();
        log.record(
                ModificationLog.Outcome.MODIFIED,
                "html",
                "https://example.com/page",
                "family=SansBullshitSans, csp=RELAX, source=BUILTIN",
                100,
                900);
        log.record(
                ModificationLog.Outcome.SKIPPED,
                "charset",
                "https://example.com/legacy",
                "Charset 'ISO-8859-1' would not round-trip losslessly",
                200,
                200);
        log.record(
                ModificationLog.Outcome.ERROR,
                "exception",
                "https://example.com/broken",
                "boom",
                50,
                50);
        return log;
    }

    @Test
    void showsLocalisedOutcomesReasonsAndSummary() {
        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(sampleLog());
        JTable table = field(panel, "table");
        assertEquals(3, table.getRowCount());
        // Newest entry first: error, skipped, modified.
        assertEquals(
                Constant.messages.getString("crimsonfont.panel.outcome.error"),
                table.getModel().getValueAt(0, 1));
        assertEquals(
                Constant.messages.getString("crimsonfont.panel.outcome.skipped"),
                table.getModel().getValueAt(1, 1));
        assertEquals(
                Constant.messages.getString("crimsonfont.panel.reason.charset"),
                table.getModel().getValueAt(1, 2));
        assertEquals(
                Constant.messages.getString("crimsonfont.panel.outcome.modified"),
                table.getModel().getValueAt(2, 1));
        assertEquals(
                Constant.messages.getString("crimsonfont.panel.reason.html"),
                table.getModel().getValueAt(2, 2));
        JLabel summary = field(panel, "summaryLabel");
        assertTrue(summary.getText().contains("1") && summary.getText().contains("Modified"));
    }

    @Test
    void filtersByOutcomeAndSearchText() {
        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(sampleLog());
        JTable table = field(panel, "table");
        JComboBox<?> filter = field(panel, "filterCombo");
        filter.setSelectedIndex(2); // SKIPPED
        assertEquals(1, table.getRowCount());
        assertEquals("https://example.com/legacy", table.getModel().getValueAt(0, 3));

        filter.setSelectedIndex(0); // ALL
        JTextField search = field(panel, "searchField");
        search.setText("broken");
        assertEquals(1, table.getRowCount());
        assertEquals("https://example.com/broken", table.getModel().getValueAt(0, 3));

        search.setText("no-such-entry");
        assertEquals(0, table.getRowCount());
        JLabel empty = field(panel, "emptyLabel");
        assertTrue(empty.getText().contains("No entries match"));
    }

    @Test
    void selectingRowShowsFullDetails() {
        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(sampleLog());
        JTable table = field(panel, "table");
        table.setRowSelectionInterval(1, 1);
        JTextArea detail = field(panel, "detailArea");
        assertTrue(detail.getText().contains("https://example.com/legacy"));
        assertTrue(detail.getText().contains("Charset"));
        assertNotNull(detail.getText());
    }

    @Test
    void emptyLogShowsHelpfulEmptyState() {
        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(new ModificationLog());
        JTable table = field(panel, "table");
        assertEquals(0, table.getRowCount());
        JLabel empty = field(panel, "emptyLabel");
        assertTrue(empty.getText().contains("No responses recorded"));
    }

    @Test
    void panelWithExtensionShowsQuickStatusAndTogglesReplacement() throws Exception {
        ExtensionCrimsonFont extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        extension.getParam().load(new org.apache.commons.configuration.PropertiesConfiguration());

        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(sampleLog(), extension);
        JLabel active = field(panel, "activeFontLabel");
        assertTrue(active.getText().contains("SansBullshitSans"));
        JCheckBox enabled = field(panel, "enableCheckBox");
        assertTrue(enabled.isSelected());

        enabled.doClick();
        assertFalse(extension.getParam().isEnabled());
        assertTrue(active.getText().contains("Disabled"));

        JTable table = field(panel, "table");
        JButton copyUrl = field(panel, "copyUrlButton");
        JButton copyDetails = field(panel, "copyDetailButton");
        assertFalse(copyUrl.isEnabled());
        table.setRowSelectionInterval(0, 0);
        assertTrue(copyUrl.isEnabled());
        assertTrue(copyDetails.isEnabled());
    }

    // Page text in any column must not become HTML.
    @Test
    void noColumnRendersHtml() {
        ModificationLog log = new ModificationLog();
        String html = "<html><img src=\"http://crimsonwall.com/CW.png\">";
        log.record(ModificationLog.Outcome.FINDING, "audit-CW", html, html, 0, 0);
        CrimsonFontLogPanel panel = new CrimsonFontLogPanel(log);
        JTable table = field(panel, "table");
        for (int column = 0; column < 5; column++) {
            java.awt.Component cell =
                    table.prepareRenderer(table.getCellRenderer(0, column), 0, column);
            assertEquals(
                    null,
                    ((JLabel) cell).getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey),
                    "column " + column);
        }
    }
}
