package main;

/*
 * Copyright (C) 2026 Johan Andersson
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */



import java.awt.event.ActionListener;
import java.awt.event.ActionEvent;

import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTabbedPane;

import filehandling.LogFileHandler;
import gui.DialogHelper;
import gui.EntryPanel;
import gui.FullLogPanel;
import gui.LogListPanel;
import gui.SystemTrayMenu;
import utils.Toast;

public class ActionHandler {
    private final LogTextEditor editor;
    private final LogFileHandler logFileHandler;
    private final JList<String> logList;
    private final DefaultListModel<String> listModel;
    private LogListPanel logListPanel;
    private FullLogPanel fullLogPanel;

    public ActionHandler(LogTextEditor editor, LogFileHandler logFileHandler,
                        JList<String> logList, DefaultListModel<String> listModel) {
        this.editor = editor;
        this.logFileHandler = logFileHandler;
        this.logList = logList;
        this.listModel = listModel;
    }

    public void setPanels(LogListPanel logListPanel, FullLogPanel fullLogPanel) {
        this.logListPanel = logListPanel;
        this.fullLogPanel = fullLogPanel;
    }

    public ActionListener createCopyLogEntryAction() {
        return e -> {
            final long session = editor.getSessionGeneration();
            if (!editor.isSessionCurrent(session)) return;
            String selectedItem = logList.getSelectedValue();
            if (selectedItem != null) {
                // Check if file is encrypted and show enhanced warning
                if (logFileHandler.isEncrypted()) {
                    if (!clipboard.ClipboardSecurityWarner.showEncryptedFileWarning(editor)) {
                        return; // User chose not to copy
                    }
                }

                try {
                    if (!editor.isSessionCurrent(session)) return;
                    String text = buildSelectedEntryClipboardText(selectedItem);
                    if (!editor.isSessionCurrent(session)) return;
                    clipboard.SecureClipboardManager.getInstance().copySecureTextToClipboard(
                        text, editor,
                        "Log entry copied to clipboard securely.");
                } catch (Exception ex) {
                    // If anything goes wrong, show a user-friendly message
                    DialogHelper.showError(editor, "Copy Failed", "Unable to copy the selected entry.", null);
                }
            }
        };
    }

    String buildSelectedEntryClipboardText(String selectedItem) {
        String logContent = logFileHandler.loadEntry(selectedItem);
        return selectedItem + "\n\n" + logContent;
    }

    public ActionListener createNewQuickEntryAction() {
        return new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                // Get the EntryPanel and its text area
                EntryPanel entryPanel = editor.getEntryPanel();
                JTextArea textArea = entryPanel.getTextArea();
                
                // Check if there's text in the editor
                String currentText = textArea.getText();
                if (currentText != null && !currentText.isBlank()) {
                    // Show confirmation dialog with three options
                    String[] options = {"Save & Clear", "Clear", "Cancel"};
                    int choice = DialogHelper.showOptions(
                        editor,
                        "Confirm New Entry",
                        "You have unsaved text in the editor.",
                        "What would you like to do?",
                        JOptionPane.QUESTION_MESSAGE,
                        options,
                        options[0]  // Default to "Save & Clear"
                    );
                    
                    if (choice == 0) {
                        // Save & Clear - save first, then clear
                        saveLogEntry();
                        // Switch to Entry tab after save completes
                        SwingUtilities.invokeLater(() -> {
                            JTabbedPane tabPane = editor.getTabPane();
                            tabPane.setSelectedIndex(0);
                            textArea.requestFocus();
                        });
                    } else if (choice == 1) {
                        // Clear - just clear without saving
                        JTabbedPane tabPane = editor.getTabPane();
                        tabPane.setSelectedIndex(0);
                        textArea.setText("");
                        textArea.requestFocus();
                    } else if (choice == 2 || choice == -1) {
                        // Cancel or dialog closed - do nothing
                        return;
                    }
                } else {
                    // No text, just switch to Entry tab and focus
                    JTabbedPane tabPane = editor.getTabPane();
                    tabPane.setSelectedIndex(0);
                    textArea.setText("");
                    textArea.requestFocus();
                }
            }
        };
    }

    public void saveEditedLogEntry() {
        final long session = editor.getSessionGeneration();
        if (editor.isLocked()) {
            DialogHelper.showFileLocked(editor);
            return;
        }
        String selectedItem = logList.getSelectedValue();
        // If nothing is selected (edge cases when jumping from Full Log), try to
        // identify the entry by matching current editor text to list contents.
        if (selectedItem == null) {
            String currentText = logListPanel.getEntryArea().getText();
            if (currentText == null || currentText.isBlank()) {
                DialogHelper.showEntryNotFound(editor);
                return;
            }
            // Try to find an entry with identical content (trimmed comparison)
            for (int i = 0; i < listModel.getSize(); i++) {
                String candidate = listModel.getElementAt(i);
                try {
                    String rawTs = logFileHandler.getRawTimestamp(candidate);
                    String content = logFileHandler.loadEntry(rawTs);
                    if (content != null && content.trim().equals(currentText.trim())) {
                        selectedItem = candidate;
                        logList.setSelectedIndex(i);
                        logList.ensureIndexIsVisible(i);
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
            if (selectedItem == null) {
                // Try to use the timestamp remembered when opening from Full Log
                String remembered = editor.getCurrentEditedDisplayTimestamp();
                if (remembered != null && !remembered.isBlank()) {
                    selectedItem = remembered;
                } else {
                    DialogHelper.showEntryNotFound(editor);
                    return;
                }
            }
        }

        // Make a final copy for use inside the async lambdas (must be effectively final)
        final String selectedCopy = selectedItem;

        // selectedItem contains display timestamp (may include suffix like " (1)")
        // updateEntry handles parsing to find correct occurrence in file.
        // Runs off the EDT with a progress dialog so large files do not freeze the UI.
        logFileHandler.updateEntryAsync(selectedCopy, logListPanel.getEntryArea().getText(), () -> {
            if (!editor.isSessionCurrent(session)) return;
            // If no pending write was produced, the update did not apply.
            if (!logFileHandler.hasPendingWrites()) {
                DialogHelper.showEntryNotFound(editor);
                return;
            }
            flushEditedLogEntry(selectedCopy);
        });
    }

    /**
     * Writes the pending edit to disk and refreshes the views once it completed.
     */
    private void flushEditedLogEntry(final String selectedCopy) {
        final long session = editor.getSessionGeneration();
        // Flush writes asynchronously to avoid blocking UI on large files
        logFileHandler.flushPendingWritesAsync(() -> {
            if (!editor.isSessionCurrent(session)) return;
            if (logFileHandler.hasPendingWrites()) {
                logFileHandler.showErrorDialog("<html><b>Save Failed</b><br><br>Changes are still pending and were not written to disk.<br>Please check file access/permissions and try again.</html>");
                return;
            }
            // Do NOT reload the entire entry list (this would reset filters).
            // Instead, reselect the updated item in the existing model when possible.
            try {
                boolean reselected = false;
                for (int i = 0; i < listModel.getSize(); i++) {
                    if (selectedCopy.equals(listModel.getElementAt(i))) {
                        final int selIndex = i;
                        SwingUtilities.invokeLater(() -> {
                            if (!editor.isSessionCurrent(session)) return;
                            logList.setSelectedIndex(selIndex);
                            logList.ensureIndexIsVisible(selIndex);
                        });
                        reselected = true;
                        break;
                    }
                }
                if (!reselected) {
                    // If the item is no longer present (rare), fall back to reloading safely
                    try {
                        editor.loadLogEntries();
                    } catch (Exception ignore) {}
                }
            } catch (Exception e) {
                // If anything goes wrong, avoid resetting filters; just show a toast
            }
            // Refresh Full Log view to reflect updated content
            fullLogPanel.refreshIfVisible();
            SystemTrayMenu.updateRecentLogsMenu();
            Toast.showToast(editor, "Entry updated successfully!");
        });
    }

    public void saveLogEntry() {
        final long session = editor.getSessionGeneration();
        if (editor.isLocked()) {
            DialogHelper.showFileLocked(editor);
            return;
        }
        // Save asynchronously to avoid UI freeze
        String textToSave = editor.getEntryPanel().getTextArea().getText();
        if (textToSave == null || textToSave.isBlank()) return;
        // Show the integrated progress bar for the whole save + list refresh
        editor.getEntryPanel().setSaveInProgress(true);
        logFileHandler.saveTextAsync(textToSave, listModel, () -> {
            javax.swing.SwingUtilities.invokeLater(() -> {
                if (!editor.isSessionCurrent(session)) return;
                editor.getEntryPanel().setSaveInProgress(false);
                editor.getEntryPanel().getTextArea().setText("");
                editor.updateLogListView();
                logListPanel.refreshYearsAndApplyFilter();
                fullLogPanel.refreshIfVisible();
                SystemTrayMenu.updateRecentLogsMenu();
                Toast.showToast(editor, "Entry saved successfully!");
            });
        });
    }

    public void deleteSelectedEntry() {
        if (editor.isLocked()) {
            DialogHelper.showFileLocked(editor);
            return;
        }
        List<String> selectedItems = logList.getSelectedValuesList();
        if (selectedItems.isEmpty()) return;

        int numEntries = selectedItems.size();
        String title = numEntries == 1 ? "Delete Entry" : "Delete " + numEntries + " Entries";
        String questionText = numEntries == 1 ?
            "Are you sure you want to delete this entry?" :
            "Are you sure you want to delete these " + numEntries + " entries?";

        final long session = editor.getSessionGeneration();
        if (!editor.isSessionCurrent(session)) return;
        // Build preview entries: each is a List<String> with timestamp and trimmed text
        java.util.List<java.util.List<String>> previewEntries = new java.util.ArrayList<>();
        for (String selectedItem : selectedItems) {
            String entryText = logFileHandler.loadEntry(selectedItem);
            String previewBody;
            if (entryText == null || entryText.isBlank()) {
                previewBody = "(no content)";
            } else {
                String trimmed = entryText.length() > 200 ? entryText.substring(0, 200) + "..." : entryText;
                previewBody = trimmed;
            }
            java.util.List<String> entryPreview = new java.util.ArrayList<>();
            entryPreview.add(selectedItem); // timestamp
            entryPreview.add(previewBody);  // trimmed text
            previewEntries.add(entryPreview);
        }

        // Use a JTextPane and MarkdownRenderer for consistent preview styling
        gui.HighlightableTextPane previewPane = new gui.HighlightableTextPane();
        previewPane.setEditable(false);
        previewPane.setBackground(javax.swing.UIManager.getColor("Panel.background"));
        markdown.MarkdownRenderer.renderMarkdownFromEntries(previewPane, previewEntries, false);

        JScrollPane scrollPane = new JScrollPane(previewPane,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setPreferredSize(new java.awt.Dimension(600, Math.min(400, 200 + numEntries * 50)));

        // Compose dialog content: question label above preview
        JPanel panel = new JPanel(new java.awt.BorderLayout(6, 6));
        JLabel question = new JLabel("<html><b>" + questionText + "</b></html>");
        panel.add(question, java.awt.BorderLayout.NORTH);
        panel.add(scrollPane, java.awt.BorderLayout.CENTER);

        AutoCloseable registration = editor.registerSensitiveWindow(() -> {
            gui.FullLogPanel.resetDocument(previewPane);
            previewEntries.clear();
            java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(panel);
            if (window != null) window.dispose();
        });
        int result;
        try {
            result = javax.swing.JOptionPane.showConfirmDialog(editor, panel, title,
                    javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE);
        } finally {
            gui.FullLogPanel.resetDocument(previewPane);
            previewEntries.clear();
            try { registration.close(); } catch (Exception ignored) { }
        }
        if (!editor.isSessionCurrent(session)) return;

        if (result == javax.swing.JOptionPane.YES_OPTION && !editor.isLocked()) {
            // Use batch delete for efficiency (single file I/O instead of N operations)
            logFileHandler.deleteLogEntries(selectedItems, listModel);
            editor.updateLogListView();
            //select top if any
            editor.selectFirstLogIfAny();
            fullLogPanel.loadFullLog(); // update full log view after deletion
            SystemTrayMenu.updateRecentLogsMenu();
            String successMessage = numEntries == 1 ? "Entry deleted successfully!" : numEntries + " entries deleted successfully!";
            Toast.showToast(editor, successMessage);
        }
    }

    public void editDateTime() {
        if (editor.isLocked()) {
            DialogHelper.showFileLocked(editor);
            return;
        }
        String selectedItem = logList.getSelectedValue();
        if (selectedItem == null) return;

        // Get raw timestamp without display suffix for editing
        String rawTimestamp = logFileHandler.getRawTimestamp(selectedItem);
        String newDateTime = rawTimestamp;
        
        // Loop until valid input or cancel
        while (true) {
            if (editor.isLocked()) return;
            newDateTime = (String) JOptionPane.showInputDialog(editor, 
                "Enter new date and time (format: HH:mm yyyy-MM-dd):", newDateTime);
            if (newDateTime == null || editor.isLocked()) return; // User cancelled or file locked
            
            if (newDateTime.isBlank()) {
                DialogHelper.showError(editor, "Error", "Invalid Input", "Date and time cannot be empty.");
                continue;
            }

            // Validate format
            try {
                java.time.format.DateTimeFormatter formatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm yyyy-MM-dd");
                java.time.LocalDateTime.parse(newDateTime.trim(), formatter);
                break; // Valid input, exit loop
            } catch (Exception e) {
                DialogHelper.showError(editor, "Error", "Invalid Format", "Invalid format. Use HH:mm yyyy-MM-dd");
                // Continue loop to let user try again
            }
        }

        // Store plain timestamp (no suffix) - suffixes are display-only
        String plainTimestamp = newDateTime.trim();

        // Capture the entry's body content before the rename so we can re-identify it
        // afterwards even if its new timestamp collides with another entry's timestamp.
        final String editedContent = logFileHandler.loadEntry(selectedItem);

        // Update off the EDT with progress feedback. changeTimestamp already rebuilds the
        // entry list from the freshly parsed file, so only the filter needs re-applying —
        // reloading the entries again here would reparse the whole file a second time.
        logFileHandler.changeTimestampAsync(selectedItem, plainTimestamp, listModel, () -> {
            // Re-apply the filter the user already had selected instead of jumping to the
            // edited entry's (possibly new) year/month - the filter should never reset.
            logListPanel.applyCurrentFilter(() ->
                logListPanel.selectEntryByTimestampAndContent(plainTimestamp, editedContent));
            // Only re-render the full log when it is actually visible
            fullLogPanel.refreshIfVisible();
            SystemTrayMenu.updateRecentLogsMenu();
        });
    }
}