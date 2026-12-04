package gui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;

import filehandling.BackupDuplicateResolution;
import filehandling.BackupImportPreview;
import main.LogTextEditor;

final class BackupImportPreviewDialog {
    private BackupImportPreviewDialog() {}

    static BackupDuplicateResolution show(LogTextEditor owner, BackupImportPreview preview) {
        if (owner == null) {
            preview.clearSensitiveData();
            return null;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            AtomicReference<BackupDuplicateResolution> result = new AtomicReference<>();
            try {
                SwingUtilities.invokeAndWait(() -> result.set(show(owner, preview)));
            } catch (Exception e) {
                preview.clearSensitiveData();
                return null;
            }
            return result.get();
        }

        JDialog dialog = new JDialog(owner, "Duplicate Entries Detected", true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        AtomicReference<BackupDuplicateResolution> result = new AtomicReference<>();

        JEditorPane previewPane = new JEditorPane("text/html",
            "<html><body style='font-family:sans-serif'>"
                + SettingsPanel.buildDuplicatePreview(preview)
                + "</body></html>");
        previewPane.setEditable(false);
        previewPane.setCaretPosition(0);
        previewPane.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JButton overwrite = new JButton("Overwrite Duplicates");
        overwrite.setFont(overwrite.getFont().deriveFont(Font.PLAIN));
        overwrite.addActionListener(event -> {
            result.set(BackupDuplicateResolution.OVERWRITE);
            dialog.dispose();
        });
        JButton merge = new JButton("Merge Duplicates");
        merge.setFont(merge.getFont().deriveFont(Font.PLAIN));
        merge.addActionListener(event -> {
            result.set(BackupDuplicateResolution.MERGE);
            dialog.dispose();
        });
        JButton cancel = new JButton("Cancel");
        cancel.setFont(cancel.getFont().deriveFont(Font.PLAIN));
        cancel.addActionListener(event -> dialog.dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(overwrite);
        buttons.add(merge);
        buttons.add(cancel);

        dialog.add(new JScrollPane(previewPane), BorderLayout.CENTER);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.setSize(680, 480);
        dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().setDefaultButton(merge);

        AutoCloseable registration = owner.registerSensitiveWindow(() -> {
            result.set(null);
            clearPreviewDocument(previewPane);
            preview.clearSensitiveData();
            dialog.dispose();
        });
        try {
            dialog.setVisible(true);
            return result.get();
        } finally {
            try {
                registration.close();
            } catch (Exception ignored) {
                // Registry cleanup is best effort after the dialog is already closed.
            }
            clearPreviewDocument(previewPane);
            preview.clearSensitiveData();
            dialog.dispose();
        }
    }

    private static void clearPreviewDocument(JEditorPane previewPane) {
        AbstractDocument document = (AbstractDocument) previewPane.getDocument();
        int length = document.getLength();
        try {
            if (length > 0) {
                document.replace(0, length, "\0".repeat(length), null);
                document.remove(0, length);
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException("Unable to clear backup preview content", e);
        } finally {
            previewPane.setDocument(previewPane.getEditorKit().createDefaultDocument());
        }
    }
}
