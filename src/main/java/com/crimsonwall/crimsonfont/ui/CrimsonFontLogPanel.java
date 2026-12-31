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
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.extension.AbstractPanel;
import org.zaproxy.zap.utils.DisplayUtils;

/**
 * Work panel showing recent modifications and skips with their reason. Supports outcome filtering,
 * free-text search, a detail pane for long URLs/details and localised outcome/reason labels.
 */
@SuppressWarnings("serial")
public class CrimsonFontLogPanel extends AbstractPanel {

    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private enum Filter {
        ALL,
        MODIFIED,
        SKIPPED,
        ERROR,
        FINDINGS
    }

    private final transient ModificationLog log;
    private final transient ExtensionCrimsonFont extension;
    private final LogTableModel model;
    private final LogTable table;
    private final JLabel summaryLabel;
    private final JLabel emptyLabel;
    private final JTextArea detailArea;
    private final JComboBox<Filter> filterCombo;
    private final JTextField searchField;
    private final JPanel centerCards;
    private final Consumer<ModificationLog.Entry> listener;
    private final AtomicBoolean refreshScheduled = new AtomicBoolean();
    private final List<EntryRow> visibleRows = new ArrayList<>();
    private JCheckBox enableCheckBox;
    private JLabel activeFontLabel;
    private JButton copyUrlButton;
    private JButton copyDetailButton;
    private ModificationLog.Entry selectedEntry;

    /** Creates the panel without the quick-configuration status row. */
    public CrimsonFontLogPanel(ModificationLog log) {
        this(log, null);
    }

    /**
     * Creates the panel.
     *
     * @param log the modification log
     * @param extension optional extension used for the quick enable/status/options row
     */
    public CrimsonFontLogPanel(ModificationLog log, ExtensionCrimsonFont extension) {
        super();
        setLayout(new BorderLayout());
        this.log = log;
        this.extension = extension;
        setName(Constant.messages.getString("crimsonfont.panel.title"));
        setHideable(true);

        model =
                new LogTableModel(
                        new String[] {
                            Constant.messages.getString("crimsonfont.panel.time"),
                            Constant.messages.getString("crimsonfont.panel.result"),
                            Constant.messages.getString("crimsonfont.panel.reason"),
                            Constant.messages.getString("crimsonfont.panel.url"),
                            Constant.messages.getString("crimsonfont.panel.detail"),
                            Constant.messages.getString("crimsonfont.panel.before"),
                            Constant.messages.getString("crimsonfont.panel.after")
                        });
        table = new LogTable(model, visibleRows);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(70);
        table.getColumnModel().getColumn(1).setPreferredWidth(80);
        table.getColumnModel().getColumn(2).setPreferredWidth(140);
        table.getColumnModel().getColumn(3).setPreferredWidth(280);
        table.getColumnModel().getColumn(4).setPreferredWidth(300);
        table.getColumnModel().getColumn(5).setPreferredWidth(70);
        table.getColumnModel().getColumn(6).setPreferredWidth(70);
        // All text columns hold text from tested pages.
        table.setDefaultRenderer(Object.class, new PlainTextRenderer());
        table.getColumnModel().getColumn(1).setCellRenderer(new OutcomeRenderer());
        table.getSelectionModel()
                .addListSelectionListener(
                        e -> {
                            if (!e.getValueIsAdjusting()) {
                                updateDetail();
                            }
                        });

        JPanel north = new JPanel(new BorderLayout(4, 4));
        JPanel summaryRow = new JPanel(new BorderLayout(6, 0));
        summaryLabel = new JLabel();
        summaryRow.add(summaryLabel, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        JButton refresh = new JButton(Constant.messages.getString("crimsonfont.panel.refresh"));
        refresh.setToolTipText(Constant.messages.getString("crimsonfont.panel.refresh.tooltip"));
        refresh.addActionListener((ActionEvent e) -> refresh());
        JButton clear = new JButton(Constant.messages.getString("crimsonfont.panel.clear"));
        clear.setToolTipText(Constant.messages.getString("crimsonfont.panel.clear.tooltip"));
        clear.addActionListener(
                (ActionEvent e) -> {
                    log.clear();
                    refresh();
                });
        buttons.add(refresh);
        buttons.add(clear);
        summaryRow.add(buttons, BorderLayout.EAST);
        north.add(summaryRow, BorderLayout.NORTH);

        if (extension != null) {
            JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            enableCheckBox =
                    new JCheckBox(Constant.messages.getString("crimsonfont.panel.enabled"));
            enableCheckBox.setToolTipText(
                    Constant.messages.getString("crimsonfont.panel.enabled.tooltip"));
            enableCheckBox.addActionListener(
                    (ActionEvent e) -> {
                        if (extension.getParam() != null) {
                            extension.getParam().setEnabled(enableCheckBox.isSelected());
                            extension.applyConfig();
                            syncConfig();
                        }
                    });
            activeFontLabel = new JLabel(" ");
            JButton optionsButton =
                    new JButton(Constant.messages.getString("crimsonfont.panel.options"));
            optionsButton.setToolTipText(
                    Constant.messages.getString("crimsonfont.panel.options.tooltip"));
            optionsButton.addActionListener(e -> extension.openOptionsPanel());
            statusRow.add(enableCheckBox);
            statusRow.add(activeFontLabel);
            statusRow.add(optionsButton);
            north.add(statusRow, BorderLayout.CENTER);
        }

        JPanel filterRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        filterRow.add(new JLabel(Constant.messages.getString("crimsonfont.panel.filter")));
        filterCombo = new JComboBox<>(Filter.values());
        filterCombo.setRenderer(
                new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(
                            JList<?> list,
                            Object value,
                            int index,
                            boolean isSelected,
                            boolean cellHasFocus) {
                        JLabel label =
                                (JLabel)
                                        super.getListCellRendererComponent(
                                                list, value, index, isSelected, cellHasFocus);
                        label.setText(filterLabel((Filter) value));
                        return label;
                    }
                });
        filterCombo.addActionListener(e -> refresh());
        filterRow.add(filterCombo);
        filterRow.add(new JLabel(Constant.messages.getString("crimsonfont.panel.search")));
        searchField = new JTextField(22);
        searchField.setToolTipText(
                Constant.messages.getString("crimsonfont.panel.search.tooltip"));
        searchField
                .getAccessibleContext()
                .setAccessibleDescription(
                        Constant.messages.getString("crimsonfont.panel.search.tooltip"));
        searchField
                .getDocument()
                .addDocumentListener(
                        new DocumentListener() {
                            @Override
                            public void insertUpdate(DocumentEvent e) {
                                refresh();
                            }

                            @Override
                            public void removeUpdate(DocumentEvent e) {
                                refresh();
                            }

                            @Override
                            public void changedUpdate(DocumentEvent e) {
                                refresh();
                            }
                        });
        filterRow.add(searchField);
        north.add(filterRow, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        centerCards = new JPanel(new CardLayout());
        centerCards.add(new JScrollPane(table), "table");
        emptyLabel = new JLabel(" ", JLabel.CENTER);
        emptyLabel.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));
        centerCards.add(emptyLabel, "empty");

        detailArea = new JTextArea(5, 40);
        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        detailArea.setText(Constant.messages.getString("crimsonfont.panel.details.empty"));
        JPanel detailPanel = new JPanel(new BorderLayout());
        detailPanel.setBorder(
                BorderFactory.createTitledBorder(
                        Constant.messages.getString("crimsonfont.panel.details")));
        JPanel detailActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        copyUrlButton = new JButton(Constant.messages.getString("crimsonfont.panel.copyUrl"));
        copyUrlButton.setToolTipText(
                Constant.messages.getString("crimsonfont.panel.copyUrl.tooltip"));
        copyUrlButton.setEnabled(false);
        copyUrlButton.addActionListener(
                e -> {
                    if (selectedEntry != null) {
                        copyToClipboard(selectedEntry.uri(), copyUrlButton, "crimsonfont.panel.copyUrl");
                    }
                });
        copyDetailButton = new JButton(Constant.messages.getString("crimsonfont.panel.copyDetails"));
        copyDetailButton.setToolTipText(
                Constant.messages.getString("crimsonfont.panel.copyDetails.tooltip"));
        copyDetailButton.setEnabled(false);
        copyDetailButton.addActionListener(
                e -> {
                    if (selectedEntry != null) {
                        copyToClipboard(detailArea.getText(), copyDetailButton, "crimsonfont.panel.copyDetails");
                    }
                });
        detailActions.add(copyUrlButton);
        detailActions.add(copyDetailButton);
        detailPanel.add(detailActions, BorderLayout.NORTH);
        detailPanel.add(new JScrollPane(detailArea), BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, centerCards, detailPanel);
        split.setResizeWeight(0.78);
        split.setContinuousLayout(true);
        add(split, BorderLayout.CENTER);

        listener =
                entry -> {
                    if (refreshScheduled.compareAndSet(false, true)) {
                        SwingUtilities.invokeLater(
                                () -> {
                                    refreshScheduled.set(false);
                                    refresh();
                                });
                    }
                };
        log.addListener(listener);
        syncConfig();
        refresh();
    }

    /** Refreshes the quick status row from the current extension configuration. */
    public void syncConfig() {
        if (extension == null) {
            return;
        }
        CrimsonFontSettings settings = extension.getSettings();
        if (settings == null) {
            return;
        }
        if (enableCheckBox != null && enableCheckBox.isSelected() != settings.enabled()) {
            enableCheckBox.setSelected(settings.enabled());
        }
        if (activeFontLabel != null) {
            activeFontLabel.setText(
                    settings.enabled()
                            ? Constant.messages.getString(
                                    "crimsonfont.panel.activeFont", settings.family())
                            : Constant.messages.getString("crimsonfont.panel.disabled"));
            activeFontLabel.setToolTipText(
                    Constant.messages.getString(
                            "crimsonfont.panel.activeFont.tooltip",
                            settings.family(),
                            settings.sourceType().name(),
                            settings.cspMode().name()));
        }
    }

    private void copyToClipboard(String text, JButton button, String resetKey) {
        try {
            Toolkit.getDefaultToolkit()
                    .getSystemClipboard()
                    .setContents(new StringSelection(text == null ? "" : text), null);
            button.setText(Constant.messages.getString("crimsonfont.panel.copied"));
            Timer timer = new Timer(1500, e -> button.setText(Constant.messages.getString(resetKey)));
            timer.setRepeats(false);
            timer.start();
        } catch (RuntimeException e) {
            button.setText(Constant.messages.getString("crimsonfont.panel.copyFailed"));
        }
    }

    private static String filterLabel(Filter filter) {
        switch (filter == null ? Filter.ALL : filter) {
            case MODIFIED:
                return Constant.messages.getString("crimsonfont.panel.outcome.modified");
            case SKIPPED:
                return Constant.messages.getString("crimsonfont.panel.outcome.skipped");
            case ERROR:
                return Constant.messages.getString("crimsonfont.panel.outcome.error");
            case FINDINGS:
                return Constant.messages.getString("crimsonfont.panel.outcome.finding");
            case ALL:
            default:
                return Constant.messages.getString("crimsonfont.panel.all");
        }
    }

    private static String outcomeLabel(ModificationLog.Outcome outcome) {
        switch (outcome) {
            case MODIFIED:
                return Constant.messages.getString("crimsonfont.panel.outcome.modified");
            case SKIPPED:
                return Constant.messages.getString("crimsonfont.panel.outcome.skipped");
            case FINDING:
                return Constant.messages.getString("crimsonfont.panel.outcome.finding");
            case ERROR:
            default:
                return Constant.messages.getString("crimsonfont.panel.outcome.error");
        }
    }

    private static String reasonLabel(String reason) {
        if (reason == null || reason.isEmpty()) {
            return "";
        }
        String key = "crimsonfont.panel.reason." + reason;
        String value = Constant.messages.getString(key);
        return value == null || value.isEmpty() || value.equals(key) ? reason : value;
    }

    /** Reloads the table from the log, applying the active filter and search text. */
    public void refresh() {
        List<ModificationLog.Entry> entries = log.entries();
        Filter filter = filterCombo == null ? Filter.ALL : (Filter) filterCombo.getSelectedItem();
        if (filter == null) {
            filter = Filter.ALL;
        }
        String query =
                searchField == null || searchField.getText() == null
                        ? ""
                        : searchField.getText().trim().toLowerCase(Locale.ROOT);
        model.setRowCount(0);
        visibleRows.clear();
        int modified = 0;
        int skipped = 0;
        int errors = 0;
        int findings = 0;
        int shown = 0;
        for (ModificationLog.Entry entry : entries) {
            switch (entry.outcome()) {
                case MODIFIED:
                    modified++;
                    break;
                case SKIPPED:
                    skipped++;
                    break;
                case FINDING:
                    findings++;
                    break;
                case ERROR:
                    errors++;
                    break;
                default:
                    break;
            }
            if (!matchesFilter(entry, filter)) {
                continue;
            }
            String outcome = outcomeLabel(entry.outcome());
            String reason = reasonLabel(entry.reason());
            if (!query.isEmpty()
                    && !contains(entry.uri(), query)
                    && !contains(entry.detail(), query)
                    && !contains(entry.reason(), query)
                    && !contains(reason, query)
                    && !contains(outcome, query)) {
                continue;
            }
            visibleRows.add(new EntryRow(entry, outcome, reason));
            model.addRow(
                    new Object[] {
                        TIME_FORMAT.format(entry.time()),
                        outcome,
                        reason,
                        entry.uri(),
                        entry.detail(),
                        entry.bytesBefore(),
                        entry.bytesAfter()
                    });
            shown++;
        }
        summaryLabel.setText(
                Constant.messages.getString(
                        "crimsonfont.panel.summary", modified, skipped, errors, findings));
        CardLayout cards = (CardLayout) centerCards.getLayout();
        if (shown == 0) {
            emptyLabel.setText(
                    Constant.messages.getString(
                            entries.isEmpty()
                                    ? "crimsonfont.panel.empty"
                                    : "crimsonfont.panel.noMatch"));
            cards.show(centerCards, "empty");
        } else {
            cards.show(centerCards, "table");
        }
        detailArea.setText(Constant.messages.getString("crimsonfont.panel.details.empty"));
        selectedEntry = null;
        if (copyUrlButton != null) {
            copyUrlButton.setEnabled(false);
        }
        if (copyDetailButton != null) {
            copyDetailButton.setEnabled(false);
        }
    }

    private static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    private static boolean matchesFilter(ModificationLog.Entry entry, Filter filter) {
        switch (filter) {
            case MODIFIED:
                return entry.outcome() == ModificationLog.Outcome.MODIFIED;
            case SKIPPED:
                return entry.outcome() == ModificationLog.Outcome.SKIPPED;
            case ERROR:
                return entry.outcome() == ModificationLog.Outcome.ERROR;
            case FINDINGS:
                return entry.outcome() == ModificationLog.Outcome.FINDING;
            case ALL:
            default:
                return true;
        }
    }

    private void updateDetail() {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            detailArea.setText(Constant.messages.getString("crimsonfont.panel.details.empty"));
            selectedEntry = null;
            if (copyUrlButton != null) {
                copyUrlButton.setEnabled(false);
            }
            if (copyDetailButton != null) {
                copyDetailButton.setEnabled(false);
            }
            return;
        }
        int modelRow = table.convertRowIndexToModel(viewRow);
        if (modelRow < 0 || modelRow >= visibleRows.size()) {
            return;
        }
        ModificationLog.Entry entry = visibleRows.get(modelRow).entry();
        selectedEntry = entry;
        if (copyUrlButton != null) {
            copyUrlButton.setEnabled(true);
        }
        if (copyDetailButton != null) {
            copyDetailButton.setEnabled(true);
        }
        StringBuilder text = new StringBuilder();
        text.append(Constant.messages.getString("crimsonfont.panel.time"))
                .append(": ")
                .append(TIME_FORMAT.format(entry.time()))
                .append('\n');
        text.append(Constant.messages.getString("crimsonfont.panel.result"))
                .append(": ")
                .append(outcomeLabel(entry.outcome()))
                .append('\n');
        text.append(Constant.messages.getString("crimsonfont.panel.reason"))
                .append(": ")
                .append(reasonLabel(entry.reason()))
                .append('\n');
        text.append(Constant.messages.getString("crimsonfont.panel.url"))
                .append(": ")
                .append(entry.uri())
                .append('\n');
        text.append(Constant.messages.getString("crimsonfont.panel.detail"))
                .append(": ")
                .append(entry.detail())
                .append('\n');
        text.append(Constant.messages.getString("crimsonfont.panel.before"))
                .append(": ")
                .append(entry.bytesBefore())
                .append("   ")
                .append(Constant.messages.getString("crimsonfont.panel.after"))
                .append(": ")
                .append(entry.bytesAfter());
        detailArea.setText(text.toString());
        detailArea.setCaretPosition(0);
    }

    /** Detaches the listener when the extension unloads. */
    public void dispose() {
        log.removeListener(listener);
    }

    private record EntryRow(ModificationLog.Entry entry, String outcome, String reason) {}

    // Cell text comes from tested pages. Swing must not read it as HTML.
    private static class PlainTextRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        PlainTextRenderer() {
            putClientProperty("html.disable", Boolean.TRUE);
        }
    }

    private static final class OutcomeRenderer extends PlainTextRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(
                JTable table,
                Object value,
                boolean isSelected,
                boolean hasFocus,
                int row,
                int column) {
            Component component =
                    super.getTableCellRendererComponent(
                            table, value, isSelected, hasFocus, row, column);
            if (!isSelected) {
                Color color = null;
                String text = value == null ? "" : value.toString();
                if (text.equals(Constant.messages.getString("crimsonfont.panel.outcome.modified"))) {
                    color =
                            DisplayUtils.isDarkLookAndFeel()
                                    ? new Color(129, 199, 132)
                                    : new Color(27, 127, 58);
                } else if (text.equals(
                        Constant.messages.getString("crimsonfont.panel.outcome.skipped"))) {
                    color =
                            DisplayUtils.isDarkLookAndFeel()
                                    ? new Color(255, 183, 77)
                                    : new Color(154, 91, 0);
                } else if (text.equals(
                        Constant.messages.getString("crimsonfont.panel.outcome.finding"))) {
                    color =
                            DisplayUtils.isDarkLookAndFeel()
                                    ? new Color(128, 203, 196)
                                    : new Color(0, 105, 131);
                } else if (text.equals(
                        Constant.messages.getString("crimsonfont.panel.outcome.error"))) {
                    color =
                            DisplayUtils.isDarkLookAndFeel()
                                    ? new Color(255, 138, 128)
                                    : new Color(180, 35, 24);
                }
                if (color != null) {
                    component.setForeground(color);
                }
            }
            return component;
        }
    }

    // A tooltip that starts with an HTML tag would be rendered.
    static String plainTooltip(String text) {
        return text != null && text.regionMatches(true, 0, "<html", 0, 5) ? " " + text : text;
    }

    private static final class LogTable extends JTable {
        private static final long serialVersionUID = 1L;
        private final transient List<EntryRow> rows;

        private LogTable(DefaultTableModel model, List<EntryRow> rows) {
            super(model);
            this.rows = rows;
        }

        @Override
        public String getToolTipText(MouseEvent event) {
            int viewRow = rowAtPoint(event.getPoint());
            int viewColumn = columnAtPoint(event.getPoint());
            if (viewRow >= 0 && viewColumn >= 0) {
                int modelRow = convertRowIndexToModel(viewRow);
                if (modelRow >= 0 && modelRow < rows.size()) {
                    ModificationLog.Entry entry = rows.get(modelRow).entry();
                    if (viewColumn == 3) {
                        return plainTooltip(entry.uri());
                    }
                    if (viewColumn == 4) {
                        return plainTooltip(entry.detail());
                    }
                }
            }
            return super.getToolTipText(event);
        }
    }

    private static final class LogTableModel extends DefaultTableModel {
        private static final long serialVersionUID = 1L;

        private LogTableModel(String[] columns) {
            super(new Object[0][], columns);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex >= 5 ? Integer.class : String.class;
        }
    }
}
