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

package gui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.KeyEvent;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;

import main.LogTextEditor;
import markdown.LinkHandler;
import markdown.MarkdownRenderer;
import utils.PlatformSupport;
import utils.UndoRedoTextArea;

public final class EntryPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private final JTextArea textArea;
    private final LogTextEditor editor;
    private final JButton saveBtn;
    private final JButton previewBtn;
    private final JPanel lockPanel;
    private final JScrollPane scrollPane;
    private final JScrollPane previewScrollPane;
    private final JPanel textContainer;
    private final HighlightableTextPane previewPane;
    private final JProgressBar saveProgressBar;
    private boolean isPreviewMode; // default false, no initializer needed
    private boolean isLockedState; // default false, no initializer needed

    public EntryPanel(LogTextEditor editor) {
        this.editor = editor;
        this.textArea = new UndoRedoTextArea();
        this.saveBtn = new AccentButton("Save");
        this.previewBtn = new AccentButton("Preview");
        this.lockPanel = buildLockPanel(editor);
        this.scrollPane = new JScrollPane(textArea);
        this.previewPane = new HighlightableTextPane();
        this.previewScrollPane = new JScrollPane(previewPane);
        this.textContainer = new JPanel(new BorderLayout());
        this.saveProgressBar = new JProgressBar();
        initPanel();
    }

    private void initPanel() {
        setLayout(new BorderLayout());
        setBackground(Color.WHITE);

        textArea.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        textArea.setLineWrap(true);
        textArea.setWrapStyleWord(true);
        textArea.setEditable(true);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());

        // Setup preview pane
        previewPane.setEditable(false);
        previewScrollPane.setBorder(BorderFactory.createEmptyBorder());

        // Create container for text area and formatting
        textContainer.setOpaque(false);

        // Add formatting panel above text area
        var formattingPanel = new FormattingPanel(textArea, editor::hasLogEntry, editor);
        textContainer.add(formattingPanel, BorderLayout.NORTH);
        textContainer.add(scrollPane, BorderLayout.CENTER);

        add(textContainer, BorderLayout.CENTER);

        // Key binding for Ctrl+S
        textArea.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_S, PlatformSupport.menuShortcutMask()), "save");
        textArea.getActionMap().put("save", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                editor.saveLogEntry();
            }
        });

        var bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        bottom.setBackground(Color.WHITE);
        previewBtn.addActionListener(e -> togglePreview());
        saveBtn.addActionListener(e -> editor.saveLogEntry());
        // Integrated progress indicator, matching the Full Log view
        saveProgressBar.setIndeterminate(true);
        saveProgressBar.setVisible(false);
        saveProgressBar.setPreferredSize(new java.awt.Dimension(140, 16));
        bottom.add(saveProgressBar);
        bottom.add(previewBtn);
        bottom.add(saveBtn);
        add(bottom, BorderLayout.SOUTH);
    }

    private void togglePreview() {
        if (isLockedState) return;
        if (isPreviewMode) {
            // Switch to edit mode
            textContainer.remove(previewScrollPane);
            textContainer.add(scrollPane, BorderLayout.CENTER);
            previewBtn.setText("Preview");
            isPreviewMode = false;
        } else {
            // Switch to preview mode
            renderPreview();
            textContainer.remove(scrollPane);
            textContainer.add(previewScrollPane, BorderLayout.CENTER);
            previewBtn.setText("Edit");
            isPreviewMode = true;
        }
        textContainer.revalidate();
        textContainer.repaint();
    }

    private void renderPreview() {
        String content = textArea.getText();
        if (content == null || content.isBlank()) {
            previewPane.setText("No content to preview");
            previewPane.setContentType("text/plain");
            return;
        }

        List<List<String>> entries = MarkdownRenderer.singleEntryFromEditorContent(content);

        // Render using MarkdownRenderer
        MarkdownRenderer.renderMarkdownFromEntries(previewPane, entries, false);
        LinkHandler.addLinkListeners(previewPane, editor::openLogLink);
    }

    private static JPanel buildLockPanel(LogTextEditor ed) {
        JPanel outer = new JPanel(new java.awt.GridBagLayout());
        outer.setOpaque(false);
        JPanel inner = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
        inner.setOpaque(false);
        JLabel staticLbl = new JLabel("File locked.");
        staticLbl.setForeground(Color.GRAY);
        JLabel unlockLbl = new JLabel("<html><u><font color='#1a73e8'>Unlock</font></u></html>");
        unlockLbl.setCursor(new java.awt.Cursor(java.awt.Cursor.HAND_CURSOR));
        unlockLbl.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                ed.manualUnlock();
            }
        });
        inner.add(staticLbl);
        inner.add(unlockLbl);
        outer.add(inner);
        return outer;
    }

    /**
     * Shows or hides the inline progress bar used while an entry is being saved.
     * Safe to call from any thread.
     *
     * @param inProgress true while a save is running
     */
    public void setSaveInProgress(boolean inProgress) {
        Runnable update = () -> {
            saveProgressBar.setVisible(inProgress);
            saveBtn.setEnabled(!inProgress && !isLockedState);
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            javax.swing.SwingUtilities.invokeLater(update);
        }
    }

    public JTextArea getTextArea() {
        return textArea;
    }

    public void setLocked(boolean locked) {
        isLockedState = locked;
        textArea.setEditable(!locked);
        saveBtn.setEnabled(!locked);
        previewBtn.setEnabled(!locked);
        if (locked) {
            saveProgressBar.setVisible(false);
            ((UndoRedoTextArea) textArea).clearSensitiveData();
            FullLogPanel.resetDocument(previewPane);
            // Switch back to edit mode if in preview mode
            if (isPreviewMode) {
                textContainer.remove(previewScrollPane);
                textContainer.add(scrollPane, BorderLayout.CENTER);
                previewBtn.setText("Preview");
                isPreviewMode = false;
            }
            remove(textContainer);
            add(lockPanel, BorderLayout.CENTER);
        } else {
            remove(lockPanel);
            add(textContainer, BorderLayout.CENTER);
        }
        revalidate();
        repaint();
    }
}
