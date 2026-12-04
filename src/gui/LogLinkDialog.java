package gui;

import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import utils.LogEntryLink;

public final class LogLinkDialog extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final int MAX_RESULTS = 50;
    private static final int PREVIEW_LENGTH = 80;
    private static final String SEARCH_HIGHLIGHT_START =
        "<span style='background-color: #ffff00;'>";
    private static final String SEARCH_HIGHLIGHT_END = "</span>";

    final JTextField searchField = new JTextField(24);
    final DefaultListModel<String> resultsModel = new DefaultListModel<>();
    final JList<String> resultsList = new JList<>(resultsModel);
    final JTextField timestampField = new JTextField(24);
    final JLabel errorLabel = new JLabel(" ");
    final JButton insertButton = new AccentButton("OK");
    final JButton cancelButton = new AccentButton("Cancel");

    private final List<String> resultTimestamps = new ArrayList<>();
    private List<List<String>> linkableEntries = List.of();
    private boolean clearingSensitiveState;

    private record SearchMatch(int lineIndex, String line, int start) {}
    private record PreviewContext(String text, int matchStart, boolean clippedStart, boolean clippedEnd) {}

    LogLinkDialog(JTextComponent target, Predicate<String> entryExists, Runnable close) {
        this(target, entryExists, List::of, close);
    }

    LogLinkDialog(JTextComponent target, Predicate<String> entryExists,
            Supplier<List<List<String>>> entriesProvider, Runnable close) {
        super(new BorderLayout(8, 8));
        setBackground(java.awt.Color.WHITE);
        setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));

        var uiFont = new java.awt.Font("Segoe UI", java.awt.Font.PLAIN, 13);
        var hintColor = new java.awt.Color(0x55606A);

        var picker = new JPanel(new BorderLayout(4, 6));
        picker.setBackground(java.awt.Color.WHITE);
        var searchLabel = new JLabel("Search entries (text or date):");
        searchLabel.setFont(uiFont);
        picker.add(searchLabel, BorderLayout.NORTH);
        searchField.setFont(uiFont);
        searchField.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new java.awt.Color(0xB0B0B0)),
            BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        picker.add(searchField, BorderLayout.CENTER);
        resultsList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        resultsList.setVisibleRowCount(8);
        resultsList.setFont(uiFont);
        resultsList.setFixedCellHeight(26);
        resultsList.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        var defaultRenderer = new DefaultListCellRenderer();
        resultsList.setCellRenderer((list, value, index, selected, focused) ->
            defaultRenderer.getListCellRendererComponent(
                list,
                selected ? removeSearchHighlight(value) : value,
                index,
                selected,
                focused));
        var resultsScroll = new JScrollPane(resultsList);
        resultsScroll.setBorder(BorderFactory.createLineBorder(new java.awt.Color(0xB0B0B0)));
        resultsScroll.getViewport().setBackground(java.awt.Color.WHITE);
        picker.add(resultsScroll, BorderLayout.SOUTH);

        var input = new JPanel(new BorderLayout(8, 8));
        input.setBackground(java.awt.Color.WHITE);
        input.add(picker, BorderLayout.NORTH);
        var manual = new JPanel(new BorderLayout(4, 6));
        manual.setBackground(java.awt.Color.WHITE);
        var manualLabel = new JLabel("Log date and time (HH:mm yyyy-MM-dd):");
        manualLabel.setFont(uiFont);
        manual.add(manualLabel, BorderLayout.NORTH);
        timestampField.setFont(uiFont);
        timestampField.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new java.awt.Color(0xB0B0B0)),
            BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        manual.add(timestampField, BorderLayout.CENTER);
        var hintLabel = new JLabel("<html>Pick an entry above or type a date. Also accepts yyyy-MM-dd HH:mm,<br>"
                + "dd/MM/yyyy HH:mm, MM/dd/yyyy HH:mm, dd.MM.yyyy HH:mm, dd-MM-yyyy HH:mm.<br>"
                + "Ambiguous slash dates use day/month/year.</html>");
        hintLabel.setFont(new java.awt.Font("Segoe UI", java.awt.Font.PLAIN, 12));
        hintLabel.setForeground(hintColor);
        manual.add(hintLabel, BorderLayout.SOUTH);
        input.add(manual, BorderLayout.CENTER);
        add(input, BorderLayout.NORTH);
        errorLabel.setFont(uiFont);
        errorLabel.setForeground(java.awt.Color.RED);
        add(errorLabel, BorderLayout.CENTER);
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setBackground(java.awt.Color.WHITE);
        buttons.add(insertButton);
        buttons.add(cancelButton);
        add(buttons, BorderLayout.SOUTH);

        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { refreshResultsUnlessClearing(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { refreshResultsUnlessClearing(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { refreshResultsUnlessClearing(); }
        });
        resultsList.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int index = resultsList.getSelectedIndex();
            if (index >= 0 && index < resultTimestamps.size()) {
                timestampField.setText(resultTimestamps.get(index));
            }
        });
        resultsList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    insertSelected();
                }
            }
        });

        insertButton.addActionListener(e -> {
            String timestamp;
            try {
                timestamp = LogEntryLink.normalize(timestampField.getText());
            } catch (IllegalArgumentException ex) {
                showError("Enter a valid date and time: HH:mm yyyy-MM-dd.");
                return;
            }
            try {
                if (!entryExists.test(timestamp)) {
                    showError("No log entry exists at that date and time.");
                    return;
                }
            } catch (RuntimeException ex) {
                showError("Unable to check log entries. Try again or cancel.");
                return;
            }
            if (!target.isEditable() || !target.isEnabled()) return;
            target.replaceSelection("[" + timestamp + "]");
            clearSearchResults();
            close.run();
            target.requestFocusInWindow();
        });
        cancelButton.addActionListener(e -> {
            clearSearchResults();
            close.run();
        });

        linkableEntries = loadEntries(entriesProvider);
        refreshResults();
    }

    private void refreshResultsUnlessClearing() {
        if (!clearingSensitiveState) refreshResults();
    }

    private static List<List<String>> loadEntries(Supplier<List<List<String>>> entriesProvider) {
        try {
            List<List<String>> entries = entriesProvider.get();
            return entries == null ? List.of() : entries;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private void refreshResults() {
        String query = searchField.getText().trim();
        resultsModel.clear();
        resultTimestamps.clear();
        // Newest entries first: the log file stores entries oldest-first.
        for (int i = linkableEntries.size() - 1; i >= 0 && resultsModel.size() < MAX_RESULTS; i--) {
            List<String> entry = linkableEntries.get(i);
            if (entry == null || entry.isEmpty()) continue;
            String header = entry.get(0).trim();
            String raw = header.replaceAll(" \\(\\d+\\)$", "");
            if (!utils.DateHandler.isTimestamp(raw)) continue;
            SearchMatch match = query.isEmpty() ? null : findFirstMatch(entry, query);
            if (!query.isEmpty() && match == null) continue;
            resultsModel.addElement(resultHtml(header, entry, match, query));
            resultTimestamps.add(raw);
        }
    }

    private static SearchMatch findFirstMatch(List<String> entry, String query) {
        for (int lineIndex = 0; lineIndex < entry.size(); lineIndex++) {
            String line = entry.get(lineIndex);
            if (line == null) continue;
            line = line.trim();
            int start = indexOfIgnoreCase(line, query);
            if (start >= 0) return new SearchMatch(lineIndex, line, start);
        }
        return null;
    }

    private static int indexOfIgnoreCase(String text, String query) {
        int lastStart = text.length() - query.length();
        for (int start = 0; start <= lastStart; start++) {
            if (text.regionMatches(true, start, query, 0, query.length())) return start;
        }
        return -1;
    }

    private static String resultHtml(
            String header, List<String> entry, SearchMatch match, String query) {
        String headerHtml = escapeHtml(header);
        String previewHtml = escapeHtml(contentPreview(entry));
        if (match != null) {
            if (match.lineIndex() == 0) {
                headerHtml = highlightHtml(header, match.start(), query.length());
            } else {
                PreviewContext context = previewAroundMatch(match.line(), match.start(), query.length());
                previewHtml = (context.clippedStart() ? "..." : "")
                    + highlightHtml(context.text(), context.matchStart(), query.length())
                    + (context.clippedEnd() ? "..." : "");
            }
        }
        return "<html>" + headerHtml + " — " + previewHtml + "</html>";
    }

    private static PreviewContext previewAroundMatch(String text, int matchStart, int matchLength) {
        int contextBefore = Math.max(0, (PREVIEW_LENGTH - matchLength) / 2);
        int start = Math.max(0, matchStart - contextBefore);
        int end = Math.min(text.length(), start + PREVIEW_LENGTH);
        start = Math.max(0, end - PREVIEW_LENGTH);
        return new PreviewContext(
            text.substring(start, end),
            matchStart - start,
            start > 0,
            end < text.length());
    }

    private static String highlightHtml(String text, int start, int length) {
        int end = Math.min(text.length(), start + length);
        return escapeHtml(text.substring(0, start))
            + SEARCH_HIGHLIGHT_START
            + escapeHtml(text.substring(start, end))
            + SEARCH_HIGHLIGHT_END
            + escapeHtml(text.substring(end));
    }

    private static String removeSearchHighlight(String html) {
        return html.replace(SEARCH_HIGHLIGHT_START, "").replace(SEARCH_HIGHLIGHT_END, "");
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;");
    }

    void insertSelected() {
        int index = resultsList.getSelectedIndex();
        if (index < 0 || index >= resultTimestamps.size()) return;
        timestampField.setText(resultTimestamps.get(index));
        insertButton.doClick();
    }

    void clearSearchResults() {
        clearingSensitiveState = true;
        try {
            resultsList.clearSelection();
            resultsModel.clear();
            resultTimestamps.clear();
            linkableEntries = List.of();
            clearTextField(searchField);
            clearTextField(timestampField);
            errorLabel.setText(" ");
        } finally {
            clearingSensitiveState = false;
        }
    }

    private static void clearTextField(JTextField field) {
        if (!(field.getDocument() instanceof AbstractDocument document)) {
            throw new IllegalStateException("Sensitive text field must use an AbstractDocument");
        }
        int length = document.getLength();
        if (length == 0) return;
        try {
            document.replace(0, length, "\0".repeat(length), null);
            document.remove(0, length);
        } catch (BadLocationException e) {
            throw new IllegalStateException("Unable to clear sensitive link dialog content", e);
        }
    }

    private static String contentPreview(List<String> entry) {
        StringBuilder preview = new StringBuilder();
        for (int i = 1; i < entry.size() && preview.length() < PREVIEW_LENGTH; i++) {
            String line = entry.get(i).trim();
            if (line.isEmpty()) continue;
            if (preview.length() > 0) preview.append(' ');
            preview.append(line);
        }
        if (preview.length() > PREVIEW_LENGTH) {
            preview.setLength(PREVIEW_LENGTH - 3);
            preview.append("...");
        }
        return preview.toString();
    }

    private void showError(String message) {
        errorLabel.setText(message);
        timestampField.requestFocusInWindow();
    }

    public static void showInsertLogLinkDialog(JTextComponent target, Predicate<String> entryExists) {
        showInsertLogLinkDialog(target, entryExists, null);
    }

    public static void showInsertLogLinkDialog(JTextComponent target, Predicate<String> entryExists,
            main.LogTextEditor editor) {
        if (target == null || !target.isEditable() || !target.isEnabled()) return;
        var parent = SwingUtilities.getWindowAncestor(target);
        var dialog = new JDialog(parent, "Insert Log Link", Dialog.ModalityType.APPLICATION_MODAL);
        Supplier<List<List<String>>> provider = editor == null
                ? List::of
                : editor::getLinkableEntries;
        var content = new LogLinkDialog(target, entryExists, provider, dialog::dispose);
        AutoCloseable registration = editor == null ? null : editor.registerSensitiveWindow(() -> {
            content.clearSearchResults();
            dialog.dispose();
        });
        dialog.setContentPane(content);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.getRootPane().setDefaultButton(content.insertButton);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setSize(Math.max(500, dialog.getWidth()), dialog.getHeight());
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(() -> content.searchField.requestFocusInWindow());
        try {
            dialog.setVisible(true);
        } finally {
            if (registration != null) {
                try {
                    registration.close();
                } catch (Exception ignored) {
                    // Registry cleanup is best effort once the dialog has closed.
                }
            }
            content.clearSearchResults();
            dialog.dispose();
        }
    }
}
