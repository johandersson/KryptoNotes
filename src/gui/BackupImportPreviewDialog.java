package gui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;

import filehandling.BackupDuplicateResolution;
import filehandling.BackupImportPreview;
import main.LogTextEditor;

final class BackupImportPreviewDialog {
    private static final Color BACKGROUND = new Color(0xF7FAFC);
    private static final Color TEXT = new Color(0x2B3A42);
    private static final Color BORDER = new Color(0xB0B0B0);
    private static final Color BUTTON = new Color(0xE0E0E0);
    private static final Font BODY_FONT = new Font("Segoe UI", Font.PLAIN, 13);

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

        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBackground(BACKGROUND);
        content.setBorder(BorderFactory.createEmptyBorder(18, 18, 14, 18));

        JPanel heading = new JPanel(new BorderLayout(0, 5));
        heading.setBackground(BACKGROUND);
        JLabel title = new JLabel("Choose how to handle duplicate entries");
        title.setFont(new Font("Segoe UI", Font.BOLD, 16));
        title.setForeground(TEXT);
        JLabel description = new JLabel(
            "Review the timestamp conflicts below, then choose how they should be imported.");
        description.setFont(BODY_FONT);
        description.setForeground(TEXT);
        heading.add(title, BorderLayout.NORTH);
        heading.add(description, BorderLayout.CENTER);

        JEditorPane previewPane = new JEditorPane("text/html",
            "<html><body style='font-family:Segoe UI; font-size:13px; color:#2B3A42; "
                + "background-color:#FFFFFF; margin:10px'>"
                + SettingsPanel.buildDuplicatePreview(preview)
                + "</body></html>");
        previewPane.setEditable(false);
        previewPane.setBackground(Color.WHITE);
        previewPane.setFont(BODY_FONT);
        previewPane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        previewPane.setCaretPosition(0);
        previewPane.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        StandardButton overwrite = new StandardButton("Overwrite Duplicates", BUTTON, BORDER);
        overwrite.addActionListener(event -> {
            result.set(BackupDuplicateResolution.OVERWRITE);
            dialog.dispose();
        });
        AccentButton merge = new AccentButton("Merge Duplicates");
        merge.addActionListener(event -> {
            result.set(BackupDuplicateResolution.MERGE);
            dialog.dispose();
        });
        StandardButton cancel = new StandardButton("Cancel", BUTTON, BORDER);
        cancel.addActionListener(event -> dialog.dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        buttons.setBackground(BACKGROUND);
        buttons.add(overwrite);
        buttons.add(merge);
        buttons.add(cancel);

        JScrollPane previewScroll = new JScrollPane(previewPane);
        previewScroll.setBorder(BorderFactory.createLineBorder(BORDER));
        previewScroll.getViewport().setBackground(Color.WHITE);

        content.add(heading, BorderLayout.NORTH);
        content.add(previewScroll, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setMinimumSize(new Dimension(640, 420));
        dialog.setSize(700, 500);
        dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().setDefaultButton(merge);
        dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke("ESCAPE"), "cancel");
        dialog.getRootPane().getActionMap().put("cancel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                dialog.dispose();
            }
        });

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
