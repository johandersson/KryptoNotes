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
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GridLayout;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComboBox;
import javax.swing.JProgressBar;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.text.AbstractDocument;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.Highlighter;

import filehandling.LogEntrySearcher;
import filehandling.LogFileHandler;
import filehandling.DialogHandler;
import main.LogTextEditor;
import markdown.LinkHandler;
import markdown.MarkdownRenderer;
import utils.PlatformSupport;
import utils.UndoRedoTextArea;

public final class LogListPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private final JList<String> logList;
    private final DefaultListModel<String> listModel;
    private final JTextArea entryArea;
    private final LogFileHandler logFileHandler;
    private final LogTextEditor editor;
    private final JScrollPane entryScroll;
    private final JPanel lockPanel;
    private final JPanel entryContainer;
    private final HighlightableTextPane previewPane;
    private JButton previewToggleBtn;
    private final JScrollPane previewScrollPane;
    private final int shortcutMask = PlatformSupport.menuShortcutMask();
    private boolean isPreviewMode = false;
    // Raw display-timestamp of the entry currently shown in entryArea/preview, or null
    // when nothing is displayed. Used to (a) avoid redundant reloads and (b) prevent
    // the edit view/preview from being cleared just because a save elsewhere caused a
    // transient or permanent loss of the list selection - it must only change when the
    // user actively picks a different entry from the list.
    private String displayedEntryTimestamp;
    private boolean suppressFilterEvents = false;
    private boolean initialFilterApplied = false;
    private JComboBox<Integer> yearCombo;
    private JComboBox<String> monthCombo;
    private final LogInfoPanel infoPanel;
    private final JProgressBar filterProgressBar;
    // Search components
    private JTextField searchField;
    private JCheckBox wholeWordCheck;
    private JCheckBox caseSensitiveCheck;
    private JLabel searchResultLabel;
    private JButton clearSearchBtn;
    // Track current search for highlighting in entry area
    private LogEntrySearcher.SearchOptions currentSearchOptions;
    private final Highlighter.HighlightPainter searchHighlightPainter = 
        new DefaultHighlighter.DefaultHighlightPainter(java.awt.Color.YELLOW);
    private final JProgressBar entryProgressBar;
    private final utils.AsyncRequestGate filterRequests = new utils.AsyncRequestGate();
    private final utils.AsyncRequestGate entryLoadRequests = new utils.AsyncRequestGate();

    public LogListPanel(LogTextEditor editor, LogFileHandler logFileHandler, DefaultListModel<String> listModel, JList<String> logList) {
        this.editor = editor;
        this.logFileHandler = logFileHandler;
        this.listModel = listModel;
        this.logList = logList;
        this.entryArea = new UndoRedoTextArea();
        this.entryScroll = new JScrollPane(entryArea);
        this.lockPanel = buildLockPanel(editor);
        this.entryContainer = new JPanel(new BorderLayout());
        this.previewPane = new HighlightableTextPane();
        this.previewScrollPane = new JScrollPane(previewPane);
        this.infoPanel = new LogInfoPanel();
        this.filterProgressBar = new JProgressBar();
        this.entryProgressBar = new JProgressBar();
        initPanel();
    }

    private void updateCharCountLabel(javax.swing.JLabel label, String text) {
        int len = text == null ? 0 : text.length();
        int left = Math.max(0, InputLimits.ENTRY_MAX_CHARS - len);
        label.setText("Chars left: " + left);
        if (left <= 100) {
            label.setForeground(new java.awt.Color(0xA00000));
        } else {
            label.setForeground(java.awt.Color.GRAY);
        }
    }

    private void initPanel() {
        setLayout(new BorderLayout(8, 8));
        setBackground(Color.WHITE);

        // Top: filter controls
        var filterPanel = createFilterPanel();
        add(filterPanel, BorderLayout.NORTH);

        // Center: list and editor pane in a split
        var split = createLogSplitPane();
        add(split, BorderLayout.CENTER);

        // Do not add the info panel or year scope in the Log List view
        setupListeners(split);
    }

    private JPanel createFilterPanel() {
        var mainPanel = new JPanel(new BorderLayout());
        mainPanel.setOpaque(false);
        
        // Date filter row
        var dateFilterPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        dateFilterPanel.setOpaque(false);
        var filterLabel = new JLabel("Filter");
        filterLabel.setFont(filterLabel.getFont().deriveFont(Font.BOLD));
        dateFilterPanel.add(filterLabel);

        // Initially show current year to avoid blocking UI; populate full year list asynchronously
        int currentYear = Year.now().getValue();
        Integer[] initial = IntStream.rangeClosed(currentYear, currentYear).boxed().toArray(Integer[]::new);
        yearCombo = new JComboBox<>(initial);

        // Populate actual years off the EDT to avoid blocking the UI on large files or encrypted files
        refreshAvailableYearsAsync();
        // Most recent year is already selected by initial combo model (current year)
        dateFilterPanel.add(yearCombo);

        var months = new String[]{
                "All Months",
                "01 - Jan", "02 - Feb", "03 - Mar", "04 - Apr",
                "05 - May", "06 - Jun", "07 - Jul", "08 - Aug",
                "09 - Sep", "10 - Oct", "11 - Nov", "12 - Dec"
        };
        monthCombo = new JComboBox<>(months);
        monthCombo.setSelectedIndex(LocalDate.now().getMonthValue()); // Offset by 1 due to "All Months" at index 0
        dateFilterPanel.add(monthCombo);

        // Progress bar
        filterProgressBar.setIndeterminate(true);
        filterProgressBar.setVisible(false);
        filterProgressBar.setPreferredSize(new Dimension(100, 16));
        dateFilterPanel.add(filterProgressBar);
        
        // Search row
        var searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        searchPanel.setOpaque(false);
        var searchLabel = new JLabel("Search");
        searchLabel.setFont(searchLabel.getFont().deriveFont(Font.BOLD));
        searchPanel.add(searchLabel);
        
        searchField = new JTextField(15);
        searchField.setToolTipText("Search in entry timestamps and content (" + PlatformSupport.primaryShortcutLabel() + "+F)");
        // Limit search query length for safety
        try {
            if (searchField.getDocument() instanceof AbstractDocument) {
                ((AbstractDocument) searchField.getDocument()).setDocumentFilter(new LengthLimitFilter(InputLimits.FIELD_MAX_CHARS));
            }
        } catch (Exception ignore) {
        }
        searchPanel.add(searchField);
        
        wholeWordCheck = new JCheckBox("Whole word");
        wholeWordCheck.setOpaque(false);
        searchPanel.add(wholeWordCheck);
        
        caseSensitiveCheck = new JCheckBox("Case sensitive");
        caseSensitiveCheck.setOpaque(false);
        searchPanel.add(caseSensitiveCheck);
        
        clearSearchBtn = new JButton("Clear");
        clearSearchBtn.setEnabled(false);
        searchPanel.add(clearSearchBtn);
        
        searchResultLabel = new JLabel("");
        searchResultLabel.setForeground(Color.GRAY);
        searchPanel.add(searchResultLabel);

        // Filter/search actions
        yearCombo.addActionListener(e -> applyFilterAndSearch());
        monthCombo.addActionListener(e -> applyFilterAndSearch());
        searchField.addActionListener(e -> applyFilterAndSearch());
        wholeWordCheck.addActionListener(e -> {
            if (!searchField.getText().isEmpty()) applyFilterAndSearch();
        });
        caseSensitiveCheck.addActionListener(e -> {
            if (!searchField.getText().isEmpty()) applyFilterAndSearch();
        });
        clearSearchBtn.addActionListener(e -> {
            searchField.setText("");
            searchResultLabel.setText("");
            clearSearchBtn.setEnabled(false);
            applyFilterAndSearch();
        });
        
        // Shortcut+F focuses search field
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
            KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F, shortcutMask), "focusSearch");
        getActionMap().put("focusSearch", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                searchField.requestFocusInWindow();
                searchField.selectAll();
            }
        });
        
        // Layout both rows
        var rowsPanel = new JPanel(new GridLayout(2, 1, 0, 0));
        rowsPanel.setOpaque(false);
        rowsPanel.add(dateFilterPanel);
        rowsPanel.add(searchPanel);
        mainPanel.add(rowsPanel, BorderLayout.CENTER);

        return mainPanel;
    }
    
    private void applyFilterAndSearch() {
        applyFilterWithCallback(null);
    }

    /**
     * Refresh the available years from the LogFileHandler on a background thread
     * and update the combo model on the EDT. Safe to call repeatedly.
     */
    public void refreshAvailableYearsAsync() {
        refreshAvailableYearsAsync(null);
    }

    /**
     * Refresh the available years and run a callback on the EDT once the year
     * selector has been updated.
     *
     * @param onComplete callback run on the EDT after the combo has been refreshed (may be null)
     */
    public void refreshAvailableYearsAsync(Runnable onComplete) {
        final long session = editor.getSessionGeneration();
        if (!editor.isSessionCurrent(session)) return;
        new SwingWorker<java.util.List<Integer>, Void>() {
            @Override
            protected java.util.List<Integer> doInBackground() throws Exception {
                try {
                    java.util.List<Integer> years = logFileHandler.getAvailableYears(0); // 0 => no cap
                    if (years == null || years.isEmpty()) {
                        // Fast fallback: scan raw lines for timestamp years to avoid returning only current year
                        try {
                            java.util.List<String> lines = logFileHandler.getLines();
                            java.util.LinkedHashSet<Integer> found = new java.util.LinkedHashSet<>();
                            java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\d{2}:\\d{2} (\\d{4})-\\d{2}-\\d{2}");
                            for (String L : lines) {
                                java.util.regex.Matcher m = p.matcher(L);
                                if (m.find()) {
                                    try { found.add(Integer.parseInt(m.group(1))); } catch (Exception ignore) {}
                                }
                            }
                            years = new java.util.ArrayList<>(found);
                        } catch (Exception ignore) {
                            // ignore fallback failures, return what we have
                        }
                    }
                    return years;
                } catch (Exception e) {
                    return java.util.List.of();
                }
            }

            @Override
            protected void done() {
                if (!editor.isSessionCurrent(session)) return;
                try {
                    java.util.List<Integer> yearsList = get();
                    // Always keep the current year and the active selection selectable so the
                    // user can never end up with a year they cannot pick again.
                    java.util.TreeSet<Integer> years = new java.util.TreeSet<>(java.util.Comparator.reverseOrder());
                    if (yearsList != null) {
                        years.addAll(yearsList);
                    }
                    years.add(Year.now().getValue());
                    Integer previousSelection = (Integer) yearCombo.getSelectedItem();
                    if (previousSelection != null) {
                        years.add(previousSelection);
                    }

                    Integer[] yearsArr = years.toArray(new Integer[0]);
                    // Update combo model without triggering filter/search events
                    boolean prevSuppress = suppressFilterEvents;
                    suppressFilterEvents = true;
                    try {
                        yearCombo.setModel(new javax.swing.DefaultComboBoxModel<>(yearsArr));
                        // Preserve the user's selection; fall back to the most recent year
                        yearCombo.setSelectedItem(previousSelection != null ? previousSelection : yearsArr[0]);
                    } finally {
                        suppressFilterEvents = prevSuppress;
                    }
                } catch (Exception ignored) {
                    // keep current year fallback
                } finally {
                    if (onComplete != null && editor.isSessionCurrent(session)) {
                        onComplete.run();
                    }
                }
            }
        }.execute();
    }

    /**
     * Applies the filter currently selected in the year/month combos.
     *
     * @param onComplete callback run on the EDT after the list model has been updated (may be null)
     */
    public void applyCurrentFilter(Runnable onComplete) {
        applyFilterWithCallback(onComplete);
    }

    /**
     * Selects the list entry whose raw timestamp matches {@code rawTimestamp}, using
     * {@code content} to disambiguate when multiple entries share that timestamp.
     * Unlike {@link #setFilterAndApply(int, int)}, this never changes the active
     * year/month filter selection - if the entry falls outside the current filter it
     * simply will not be found, which is expected (the filter is left as the user set it).
     *
     * @param rawTimestamp the raw (unsuffixed) timestamp to look for
     * @param content the entry body to match when timestamps collide (may be null)
     * @return true if a matching entry was found and selected
     */
    public boolean selectEntryByTimestampAndContent(String rawTimestamp, String content) {
        if (rawTimestamp == null || listModel == null) return false;
        String targetRaw = rawTimestamp.trim();

        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < listModel.getSize(); i++) {
            String entry = listModel.getElementAt(i);
            if (entry == null) continue;
            String entryRaw = entry.replaceAll(" \\(\\d+\\)$", "").trim();
            if (entryRaw.equals(targetRaw)) {
                candidates.add(i);
            }
        }
        if (candidates.isEmpty()) return false;

        // Default to the last candidate; when multiple entries share the timestamp,
        // try to disambiguate using the entry body content instead.
        int selectedIndex = candidates.get(candidates.size() - 1);
        if (candidates.size() > 1 && content != null) {
            for (int idx : candidates) {
                String displayTs = listModel.getElementAt(idx);
                try {
                    String entryContent = logFileHandler.loadEntry(displayTs);
                    if (entryContent != null && entryContent.trim().equals(content.trim())) {
                        selectedIndex = idx;
                        break;
                    }
                } catch (Exception ignored) {
                    // Skip entries that fail to load
                }
            }
        }

        logList.setSelectedIndex(selectedIndex);
        logList.ensureIndexIsVisible(selectedIndex);
        return true;
    }

    /**
     * Refreshes the year selector and then applies the currently selected filter, so the
     * list content always matches what the filter controls show. On the very first
     * application the filter falls back to the most recent entry's year/month when the
     * default (current year/month) yields no entries.
     */
    public void refreshYearsAndApplyFilter() {
        boolean firstApply = !initialFilterApplied;
        initialFilterApplied = true;
        refreshAvailableYearsAsync(() ->
            applyFilterWithCallback(firstApply ? this::fallbackToMostRecentIfEmpty : null));
    }

    /**
     * When the default filter shows nothing, switch to the year/month of the most
     * recent entry so the list is not confusingly empty on startup.
     */
    private void fallbackToMostRecentIfEmpty() {
        final long session = editor.getSessionGeneration();
        if (!editor.isSessionCurrent(session)) return;
        if (listModel.getSize() > 0) return;
        if (searchField != null && !searchField.getText().trim().isEmpty()) return;

        new SwingWorker<java.time.LocalDateTime, Void>() {
            @Override
            protected java.time.LocalDateTime doInBackground() {
                try {
                    java.util.List<String> recent = logFileHandler.getRecentLogEntries(1);
                    if (recent == null || recent.isEmpty()) return null;
                    return utils.DateHandler.parseTimestamp(recent.get(0));
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            protected void done() {
                if (!editor.isSessionCurrent(session)) return;
                try {
                    java.time.LocalDateTime dt = get();
                    if (dt != null) {
                        setFilterAndApply(dt.getYear(), dt.getMonthValue());
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                } catch (Exception ignored) {
                    // keep the empty default filter
                }
            }
        }.execute();
    }

    /**
     * Programmatically set the filter selection without triggering the filter action.
     * @param year year value (e.g. 2026)
     * @param month month value 1..12 (use 0 to select "All Months")
     */
    public void setFilterSelection(int year, int month) {
        suppressFilterEvents = true;
        try {
            ensureYearInCombo(year);
            if (yearCombo != null) {
                yearCombo.setSelectedItem(year);
            }
            if (monthCombo != null) {
                // month param uses 1..12 where 0 means "All Months"
                int idx = Math.max(0, Math.min(month, 12));
                monthCombo.setSelectedIndex(idx);
            }
        } finally {
            suppressFilterEvents = false;
        }
    }

    /**
     * Set the filter to the specified year/month and apply it.
     * This is used when navigating from Full Log view to a specific entry.
     * @param year year value (e.g. 2026)
     * @param month month value 1..12 (use 0 to select "All Months")
     */
    public void setFilterAndApply(int year, int month) {
        setFilterAndApply(year, month, null);
    }
    
    /**
     * Set the filter to the specified year/month, apply it, and run callback when complete.
     * @param year year value (e.g. 2026)
     * @param month month value 1..12 (use 0 to select "All Months")
     * @param onComplete callback to run on EDT after filter is applied (can be null)
     */
    public void setFilterAndApply(int year, int month, Runnable onComplete) {
        // Clear search when jumping to specific entry
        clearSearch();
        initialFilterApplied = true;
        setFilterSelection(year, month);
        applyFilterWithCallback(onComplete);
    }
    
    /**
     * Apply filter and run callback when complete.
     */
    private void applyFilterWithCallback(Runnable onComplete) {
        final long session = editor.getSessionGeneration();
        if (!editor.isSessionCurrent(session)) return;
        if (suppressFilterEvents) {
            if (onComplete != null) SwingUtilities.invokeLater(() -> {
                if (editor.isSessionCurrent(session)) onComplete.run();
            });
            return;
        }
        
        var year = (Integer) yearCombo.getSelectedItem();
        var monthIndex = monthCombo.getSelectedIndex();
        if (year == null) {
            if (onComplete != null) SwingUtilities.invokeLater(() -> {
                if (editor.isSessionCurrent(session)) onComplete.run();
            });
            return;
        }
        final long request = filterRequests.start();
        
        // Get search parameters
        String searchQuery = searchField != null ? searchField.getText().trim() : "";
        boolean wholeWord = wholeWordCheck != null && wholeWordCheck.isSelected();
        boolean caseSensitive = caseSensitiveCheck != null && caseSensitiveCheck.isSelected();
        
        // Create search options (null if no search)
        LogEntrySearcher.SearchOptions searchOptions = searchQuery.isEmpty() 
            ? null 
            : new LogEntrySearcher.SearchOptions(searchQuery, wholeWord, caseSensitive);
        
        // Store for highlighting in entry area
        currentSearchOptions = searchOptions;
        
        // When search is active, search ALL entries (ignore date filter)
        final int searchYear = searchQuery.isEmpty() ? year : -1;
        final int searchMonth = searchQuery.isEmpty() ? monthIndex : -1;

        // Provide quick feedback
        SwingUtilities.invokeLater(() -> {
            if (!editor.isSessionCurrent(session) || !filterRequests.isCurrent(request)) return;
            listModel.removeAllElements();
            filterProgressBar.setVisible(true);
            if (searchResultLabel != null) {
                searchResultLabel.setText(searchQuery.isEmpty() ? "" : "Searching...");
            }
        });

        // Compute filtered timestamps off the EDT and update model on completion
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                try {
                    return logFileHandler.getEntryLoader().searchEntries(searchYear, searchMonth, searchOptions);
                } catch (IllegalStateException ise) {
                    throw ise;
                }
            }

            @Override
            protected void done() {
                if (!editor.isSessionCurrent(session) || !filterRequests.isCurrent(request)) return;
                try {
                    List<String> filtered = get();
                    listModel.removeAllElements();
                    filterProgressBar.setVisible(false);
                    
                    // Update search result label
                    if (searchResultLabel != null && clearSearchBtn != null) {
                        if (!searchQuery.isEmpty()) {
                            int count = filtered != null ? filtered.size() : 0;
                            searchResultLabel.setText(count == 0 ? "No matches" : count + " match" + (count == 1 ? "" : "es"));
                            clearSearchBtn.setEnabled(true);
                        } else {
                            searchResultLabel.setText("");
                            clearSearchBtn.setEnabled(false);
                        }
                    }
                    
                    if (filtered != null && !filtered.isEmpty()) {
                        for (String ts : filtered) {
                            listModel.addElement(ts);
                        }
                    }

                    // Re-highlight the selection on the entry currently shown in the
                    // edit view/preview, if it is still present. Its content is never
                    // reloaded here - a filter refresh must never change what the user
                    // is looking at; only explicitly picking a different entry does.
                    restoreDisplayedSelectionIfPresent();
                    
                    // Run callback after all entries are loaded
                    if (onComplete != null) {
                        SwingUtilities.invokeLater(() -> {
                            if (editor.isSessionCurrent(session) && filterRequests.isCurrent(request)) onComplete.run();
                        });
                    }
                } catch (java.util.concurrent.ExecutionException ee) {
                    filterProgressBar.setVisible(false);
                    Throwable cause = ee.getCause();
                    if (cause instanceof IllegalStateException) {
                        DialogHandler.showLimitExceeded("File Too Large", "The log file exceeds configured limits and cannot be filtered.");
                    } else {
                        logFileHandler.showErrorDialog("<html><b>🔍 Search Failed</b><br><br>Unable to search entries.<br><br><i>Tip: Check search query and try again.</i></html>");
                    }
                    if (onComplete != null) SwingUtilities.invokeLater(() -> {
                        if (editor.isSessionCurrent(session) && filterRequests.isCurrent(request)) onComplete.run();
                    });
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    if (onComplete != null) SwingUtilities.invokeLater(() -> {
                        if (editor.isSessionCurrent(session) && filterRequests.isCurrent(request)) onComplete.run();
                    });
                }
            }
        }.execute();
    }
    
    /**
     * Clear the search field and search state without triggering a filter.
     */
    public void clearSearch() {
        if (searchField != null) {
            searchField.setText("");
        }
        if (searchResultLabel != null) {
            searchResultLabel.setText("");
        }
        if (clearSearchBtn != null) {
            clearSearchBtn.setEnabled(false);
        }
        currentSearchOptions = null;
        // Clear any highlights in entry area
        if (entryArea != null) {
            entryArea.getHighlighter().removeAllHighlights();
        }
    }

    /**
     * Ensure the specified year is in the yearCombo. If not present, add it.
     */
    private void ensureYearInCombo(int year) {
        if (yearCombo == null) return;
        boolean found = false;
        for (int i = 0; i < yearCombo.getItemCount(); i++) {
            if (yearCombo.getItemAt(i) == year) {
                found = true;
                break;
            }
        }
        if (!found) {
            // Insert in sorted order (descending - most recent first)
            int insertIndex = 0;
            for (int i = 0; i < yearCombo.getItemCount(); i++) {
                if (yearCombo.getItemAt(i) < year) {
                    insertIndex = i;
                    break;
                }
                insertIndex = i + 1;
            }
            yearCombo.insertItemAt(year, insertIndex);
        }
    }

    private JSplitPane createLogSplitPane() {
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        split.setResizeWeight(0.33);
        split.setBorder(null);
        split.setDividerSize(1);

        logList.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        logList.setModel(listModel);
        logList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        logList.setBackground(Color.WHITE);
        bindDeleteSelectedEntries(logList, editor::deleteSelectedEntry);

        var listScroll = new JScrollPane(logList);
        listScroll.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        listScroll.setBackground(Color.WHITE);
        listScroll.getViewport().setBackground(Color.WHITE);

        var entryContainer = this.entryContainer;
        entryContainer.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        entryArea.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        entryArea.setLineWrap(true);
        entryArea.setWrapStyleWord(true);
        // Enforce maximum entry length in the editor
        try {
            if (entryArea.getDocument() instanceof AbstractDocument) {
                ((AbstractDocument) entryArea.getDocument()).setDocumentFilter(new LengthLimitFilter(InputLimits.ENTRY_MAX_CHARS));
            }
        } catch (Exception ignore) {
        }
        entryArea.setBackground(Color.WHITE);
        entryScroll.setPreferredSize(new Dimension(600, 220));
        entryScroll.setBorder(BorderFactory.createEmptyBorder());
        entryContainer.add(entryScroll, BorderLayout.CENTER);

        // Setup preview pane
        previewPane.setEditable(false);
        previewScrollPane.setPreferredSize(new Dimension(600, 220));
        previewScrollPane.setBorder(BorderFactory.createEmptyBorder());

        // Add formatting buttons panel
        var formattingPanel = new FormattingPanel(entryArea, editor::hasLogEntry, editor);
        entryContainer.add(formattingPanel, BorderLayout.NORTH);

        lockPanel.setOpaque(false);
        // Initially not added

        split.setLeftComponent(listScroll);
        split.setRightComponent(entryContainer);

        // Key bindings
        entryArea.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_S, shortcutMask), "saveEntry");
        entryArea.getActionMap().put("saveEntry", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                editor.saveEditedLogEntry();
            }
        });

        // Override ctrl+c to use secure clipboard
        entryArea.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_C, shortcutMask), "copySecure");
        entryArea.getActionMap().put("copySecure", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                long session = editor.getSessionGeneration();
                if (!editor.isSessionCurrent(session)) return;
                if (entryArea.getSelectionStart() != entryArea.getSelectionEnd()) {
                    if (!clipboard.ClipboardSecurityWarner.showEncryptedFileWarning(entryArea)) {
                        return;
                    }
                    if (!editor.isSessionCurrent(session)) return;
                    String selectedText = entryArea.getSelectedText();
                    if (selectedText == null || selectedText.isEmpty()) return;
                    clipboard.SecureClipboardManager.getInstance().copySecureTextToClipboard(selectedText, entryArea);
                }
            }
        });

        editor.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_N, shortcutMask), "newEntryGlobal");
        editor.getRootPane().getActionMap().put("newEntryGlobal", editor.createNewQuickEntry());

        // Save button
        var entryBottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        entryBottom.setOpaque(false);

        // Character counter label to indicate remaining characters
        var charCountLabel = new JLabel();
        charCountLabel.setOpaque(false);
        updateCharCountLabel(charCountLabel, entryArea.getText());
        entryBottom.add(charCountLabel);

        // Entry-specific progress indicator (hidden by default)
        entryProgressBar.setIndeterminate(true);
        entryProgressBar.setVisible(false);
        entryProgressBar.setPreferredSize(new Dimension(140, 16));
        entryBottom.add(entryProgressBar);

        previewToggleBtn = new AccentButton("Preview");
        previewToggleBtn.addActionListener(e -> togglePreview(previewToggleBtn));
        entryBottom.add(previewToggleBtn);
        var saveEntryBtn = new AccentButton("Save Entry");
        saveEntryBtn.addActionListener(e -> editor.saveEditedLogEntry());
        entryBottom.add(saveEntryBtn);
        entryContainer.add(entryBottom, BorderLayout.SOUTH);

        // Update the char counter as the user types (keep UI updates on EDT)
        entryArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void update() {
                javax.swing.SwingUtilities.invokeLater(() -> updateCharCountLabel(charCountLabel, entryArea.getText()));
            }
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { update(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { update(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { update(); }
        });

        return split;
    }

    static void bindDeleteSelectedEntries(JList<String> logList, Runnable deleteAction) {
        logList.getInputMap(JComponent.WHEN_FOCUSED).put(
            KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_DELETE, 0), "deleteSelectedEntries");
        logList.getActionMap().put("deleteSelectedEntries", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                deleteAction.run();
            }
        });
    }

    private void insertLink() {
        final long session = editor.getSessionGeneration();
        if (!editor.isSessionCurrent(session)) return;
        var selectedText = entryArea.getSelectedText();
        String displayText = selectedText != null && !selectedText.isEmpty() ? selectedText : "";

        // Create link input dialog
        var dialog = new JDialog((Frame) SwingUtilities.getWindowAncestor(this), "Insert Link", true);
        AutoCloseable registration = editor.registerSensitiveWindow(() -> {
            for (java.awt.Component component : dialog.getContentPane().getComponents()) {
                clearSensitiveFields(component);
            }
            dialog.dispose();
        });
        dialog.setLayout(new BorderLayout(10, 10));
        dialog.setSize(400, 180);
        dialog.setLocationRelativeTo(this);
        ((JComponent) dialog.getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        var inputPanel = new JPanel(new GridLayout(3, 2, 5, 5));
        ((JComponent) dialog.getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        // Display text field
        inputPanel.add(new JLabel("Display Text:"));
        var displayField = new JTextField(displayText, 20);
        // Limit display text length
        try {
            if (displayField.getDocument() instanceof AbstractDocument) {
                ((AbstractDocument) displayField.getDocument()).setDocumentFilter(new LengthLimitFilter(InputLimits.DISPLAY_TEXT_MAX));
            }
        } catch (Exception ignore) {
        }
        inputPanel.add(displayField);

        // URL/File path field
        inputPanel.add(new JLabel("URL or File Path:"));
        var urlPanel = new JPanel(new BorderLayout());
        var urlField = new JTextField(20);
        // Limit URL/path length
        try {
            if (urlField.getDocument() instanceof AbstractDocument) {
                ((AbstractDocument) urlField.getDocument()).setDocumentFilter(new LengthLimitFilter(InputLimits.FIELD_MAX_CHARS));
            }
        } catch (Exception ignore) {
        }
        urlPanel.add(urlField, BorderLayout.CENTER);
        var browseBtn = new StandardButton("Browse...", new Color(0xE0E0E0), new Color(0xB0B0B0));
        browseBtn.addActionListener(e -> {
            var fileChooser = new JFileChooser();
            fileChooser.setDialogTitle("Select File to Link");
            if (fileChooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION) {
                urlField.setText(fileChooser.getSelectedFile().getAbsolutePath());
            }
        });
        urlPanel.add(browseBtn, BorderLayout.EAST);
        inputPanel.add(urlPanel);

        // Empty cell for layout
        inputPanel.add(new JPanel());
        inputPanel.add(new JPanel());

        dialog.add(inputPanel, BorderLayout.CENTER);

        // Buttons
        var buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        var okBtn = new StandardButton("OK", new Color(0xE0E0E0), new Color(0xB0B0B0));
        var cancelBtn = new StandardButton("Cancel", new Color(0xE0E0E0), new Color(0xB0B0B0));

        okBtn.addActionListener(e -> {
            if (!editor.isSessionCurrent(session)) { dialog.dispose(); return; }
            var text = displayField.getText().trim();
            var url = urlField.getText().trim();

            // Basic validation: accept http(s)://, file: or local filesystem paths
            if (!url.isEmpty()) {
                String u = url.toLowerCase();
                boolean looksLikeUrl = u.startsWith("http://") || u.startsWith("https://") || u.startsWith("file:");
                boolean looksLikePath = url.matches("^[a-zA-Z]:\\\\.*") || url.startsWith("/");
                if (!looksLikeUrl && !looksLikePath) {
                    DialogHelper.showError(dialog, "Invalid Link", "Invalid URL or file path.", "Only HTTP/HTTPS/file URLs or local file paths are allowed.");
                    return;
                }
            }

            if (!text.isEmpty() && !url.isEmpty()) {
                var link = "[" + text + "](" + url + ")";
                var pos = entryArea.getCaretPosition();
                if (selectedText != null && !selectedText.isEmpty()) {
                    // Replace selected text
                    var start = entryArea.getSelectionStart();
                    var end = entryArea.getSelectionEnd();
                    entryArea.replaceRange(link, start, end);
                } else {
                    // Insert at cursor
                    entryArea.insert(link, pos);
                }
                entryArea.requestFocus();
            }
            dialog.dispose();
        });

        cancelBtn.addActionListener(e -> dialog.dispose());

        buttonPanel.add(okBtn);
        buttonPanel.add(cancelBtn);
        dialog.add(buttonPanel, BorderLayout.SOUTH);

        // Handle Enter key
        dialog.getRootPane().setDefaultButton(okBtn);

        try {
            dialog.setVisible(true);
        } finally {
            clearSensitiveFields(dialog.getContentPane());
            try { registration.close(); } catch (Exception ignored) { }
            dialog.dispose();
        }
    }

    private static void clearSensitiveFields(java.awt.Component component) {
        if (component instanceof javax.swing.text.JTextComponent text) text.setText("");
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) clearSensitiveFields(child);
        }
    }

    private void loadAndDisplayEntry(String timestamp) {
        final long session = editor.getSessionGeneration();
        if (!editor.isSessionCurrent(session)) return;
        final long request = entryLoadRequests.start();
        if (timestamp == null || timestamp.trim().isEmpty()) {
            displayedEntryTimestamp = null;
            entryArea.setText("");
            entryArea.getHighlighter().removeAllHighlights();
            if (isPreviewMode) renderPreview();
            return;
        }

        displayedEntryTimestamp = timestamp;

        // Load heavy content off the EDT and update the editor on completion
        entryProgressBar.setIndeterminate(true);
        entryProgressBar.setVisible(true);
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return logFileHandler.loadEntry(timestamp);
            }

            @Override
            protected void done() {
                if (!editor.isSessionCurrent(session) || !entryLoadRequests.isCurrent(request)) return;
                try {
                    String content = get();
                    entryArea.setText(content != null ? content : "");
                    entryProgressBar.setVisible(false);
                    
                    // Highlight search terms if search is active
                    highlightSearchTermsInEntry();
                    
                    if (isPreviewMode) renderPreview();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException ee) {
                    logFileHandler.showErrorDialog("<html><b>👁️ Display Failed</b><br><br>Unable to display the log entry.</html>");
                }
            }
        }.execute();
    }

    /**
     * Re-selects (highlights) the entry currently shown in the edit view/preview if it
     * is still present in the (possibly just rebuilt or refiltered) list model. Never
     * reloads its content - only the row highlight is restored. If the entry is no
     * longer present (e.g. filtered out), the selection is simply left empty; the
     * edit view/preview keeps showing what it already had.
     */
    private void restoreDisplayedSelectionIfPresent() {
        if (displayedEntryTimestamp == null) return;
        int idx = listModel.indexOf(displayedEntryTimestamp);
        if (idx >= 0) {
            logList.setSelectedIndex(idx);
            logList.ensureIndexIsVisible(idx);
        }
    }
    
    /**
     * Highlight search terms in the entry area and scroll to first match.
     */
    private void highlightSearchTermsInEntry() {
        Highlighter highlighter = entryArea.getHighlighter();
        highlighter.removeAllHighlights();
        
        if (currentSearchOptions == null || currentSearchOptions.isEmpty()) {
            return;
        }
        
        String text = entryArea.getText();
        if (text == null || text.isEmpty()) {
            return;
        }
        
        String query = currentSearchOptions.getQuery();
        boolean wholeWord = currentSearchOptions.isWholeWord();
        boolean caseSensitive = currentSearchOptions.isCaseSensitive();
        
        int firstMatchStart = -1;
        
        try {
            if (wholeWord) {
                // Use regex for whole word matching
                String regex = "\\b" + java.util.regex.Pattern.quote(query) + "\\b";
                int flags = caseSensitive ? 0 : java.util.regex.Pattern.CASE_INSENSITIVE;
                java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(regex, flags);
                java.util.regex.Matcher matcher = pattern.matcher(text);
                
                while (matcher.find()) {
                    if (firstMatchStart < 0) firstMatchStart = matcher.start();
                    highlighter.addHighlight(matcher.start(), matcher.end(), searchHighlightPainter);
                }
            } else {
                // Simple substring search
                String searchText = caseSensitive ? text : text.toLowerCase();
                String searchQuery = caseSensitive ? query : query.toLowerCase();
                int index = 0;
                int queryLen = searchQuery.length();
                
                while ((index = searchText.indexOf(searchQuery, index)) != -1) {
                    if (firstMatchStart < 0) firstMatchStart = index;
                    highlighter.addHighlight(index, index + queryLen, searchHighlightPainter);
                    index += queryLen;
                }
            }
            
            // Scroll to first match
            if (firstMatchStart >= 0) {
                final int scrollTo = firstMatchStart;
                SwingUtilities.invokeLater(() -> {
                    try {
                        var rect = entryArea.modelToView2D(scrollTo);
                        if (rect != null) {
                            entryArea.scrollRectToVisible(rect.getBounds());
                            entryArea.setCaretPosition(scrollTo);
                        }
                    } catch (Exception ignored) {}
                });
            }
        } catch (javax.swing.text.BadLocationException ignored) {
            // Ignore highlight failures
        }
    }

    private void setupListeners(JSplitPane split) {
        // Popup menu
        var contextMenu = new JPopupMenu();
        var copyItem = new JMenuItem("Copy Entry to Clipboard");
        copyItem.addActionListener(editor.copyLogEntryTextToClipBoard());
        contextMenu.add(copyItem);
        logList.setComponentPopupMenu(contextMenu);
        var previewInFullLogItem = new JMenuItem("Preview in Full Log View");
        previewInFullLogItem.addActionListener(e -> {
            String selectedTimestamp = logList.getSelectedValue();
            if (selectedTimestamp != null) {
                editor.getFullLogPanel().setSuppressAutoLoad(true);
                editor.getTabPane().setSelectedIndex(2); // Switch to full log tab
                editor.getFullLogPanel().loadFullLogNoScroll(() -> editor.getFullLogPanel().scrollToEntry(selectedTimestamp));
            }
        });
        contextMenu.add(previewInFullLogItem);
        var deleteItem = new JMenuItem("Delete Selected Entries");
        deleteItem.addActionListener(e -> editor.deleteSelectedEntry());
        contextMenu.add(deleteItem);
        var editDateTimeItem = new JMenuItem("Edit Date/Time");
        editDateTimeItem.addActionListener(e -> editor.editDateTime());
        contextMenu.add(editDateTimeItem);

        // Selection listeners - ensure right-click selects the item under cursor
        logList.addMouseListener(new java.awt.event.MouseAdapter() {
            private void handlePopupSelect(java.awt.event.MouseEvent e) {
                // Some platforms/firewalls may not flag popup triggers consistently.
                // Also accept explicit right-mouse button clicks to ensure selection
                // happens before the popup menu is shown.
                if (e.isPopupTrigger() || SwingUtilities.isRightMouseButton(e)) {
                    int idx = logList.locationToIndex(e.getPoint());
                    if (idx >= 0) {
                        java.awt.Rectangle cell = logList.getCellBounds(idx, idx);
                        if (cell != null && cell.contains(e.getPoint())) {
                            // Preserve an existing multi-selection when right-clicking on an
                            // item that's already part of it (e.g. to delete several entries).
                            // Only collapse to a single selection when the clicked item isn't
                            // already selected.
                            if (!logList.isSelectedIndex(idx)) {
                                logList.setSelectedIndex(idx);
                            }
                        } else {
                            logList.clearSelection();
                        }
                    } else {
                        logList.clearSelection();
                    }
                }
            }

            public void mousePressed(java.awt.event.MouseEvent e) {
                handlePopupSelect(e);
            }

            public void mouseReleased(java.awt.event.MouseEvent e) {
                handlePopupSelect(e);
            }

            public void mouseClicked(java.awt.event.MouseEvent e) {
                var selectedItem = logList.getSelectedValue();
                loadAndDisplayEntry(selectedItem);
            }
        });

        logList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                var selectedItem = logList.getSelectedValue();
                // Only reload when the user actually picked a different entry than what's
                // already shown. When the selection becomes null/invalid (e.g. a save or
                // filter refresh elsewhere transiently rebuilt the list model), intentionally
                // leave the entry area/preview untouched - it must only change when the user
                // actively selects another entry from the list, never as a side effect of a
                // save/reload.
                if (selectedItem != null && listModel.contains(selectedItem)
                        && !selectedItem.equals(displayedEntryTimestamp)) {
                    loadAndDisplayEntry(selectedItem);
                }
            }
        });

        // Update preview when text changes
        entryArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                if (isPreviewMode) {
                    renderPreview();
                }
            }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                if (isPreviewMode) {
                    renderPreview();
                }
            }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                if (isPreviewMode) {
                    renderPreview();
                }
            }
        });

        SwingUtilities.invokeLater(() -> selectFirstLogIfAny());
    }

    private void selectFirstLogIfAny() {
        if (listModel.getSize() > 0) {
            logList.setSelectedIndex(0);
            logList.ensureIndexIsVisible(0);
            var item = listModel.getElementAt(0);
            loadAndDisplayEntry(item);
        } else {
            logList.clearSelection();
            displayedEntryTimestamp = null;
            entryArea.setText("");
            if (isPreviewMode) renderPreview();
        }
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

    public DefaultListModel<String> getListModel() {
        return listModel;
    }

    public JList<String> getLogList() {
        return logList;
    }

    public JTextArea getEntryArea() {
        return entryArea;
    }

    private void updateInfoFromListModel() {
        try {
            var stats = new LogStatistics(listModel.getSize(), new java.util.ArrayList<>(), logFileHandler.getFilePath());
            infoPanel.updateStatistics(stats);
        } catch (Exception ex) {
            infoPanel.resetStatistics();
        }
    }

    private void togglePreview(javax.swing.JButton toggleBtn) {
        if (editor.isLocked() || !entryArea.isEditable()) return;
        if (isPreviewMode) {
            // Switch to edit mode
            entryContainer.remove(previewScrollPane);
            entryContainer.add(entryScroll, BorderLayout.CENTER);
            toggleBtn.setText("Preview");
            isPreviewMode = false;
        } else {
            // Switch to preview mode
            renderPreview();
            entryContainer.remove(entryScroll);
            entryContainer.add(previewScrollPane, BorderLayout.CENTER);
            toggleBtn.setText("Edit");
            isPreviewMode = true;
        }
        entryContainer.revalidate();
        entryContainer.repaint();
    }

    private void renderPreview() {
        if (editor.isLocked()) return;
        String content = entryArea.getText();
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

    public void setLocked(boolean locked) {
        if (locked) {
            filterRequests.invalidate();
            entryLoadRequests.invalidate();
            filterProgressBar.setVisible(false);
            entryProgressBar.setVisible(false);
        }
        entryArea.setEditable(!locked);
        if (previewToggleBtn != null) previewToggleBtn.setEnabled(!locked);
        
        // Disable filter controls when locked
        if (yearCombo != null) {
            yearCombo.setEnabled(!locked);
        }
        if (monthCombo != null) {
            monthCombo.setEnabled(!locked);
        }
        
        // Disable search controls when locked
        if (searchField != null) {
            searchField.setEnabled(!locked);
        }
        if (wholeWordCheck != null) {
            wholeWordCheck.setEnabled(!locked);
        }
        if (caseSensitiveCheck != null) {
            caseSensitiveCheck.setEnabled(!locked);
        }
        if (clearSearchBtn != null) {
            clearSearchBtn.setEnabled(!locked && !searchField.getText().isEmpty());
        }
        
        if (locked) {
            if (previewToggleBtn != null) previewToggleBtn.setText("Preview");
            displayedEntryTimestamp = null;
            ((UndoRedoTextArea) entryArea).clearSensitiveData();
            FullLogPanel.resetDocument(previewPane);
            entryProgressBar.setVisible(false);
            filterProgressBar.setVisible(false);
            // Switch back to edit mode if in preview mode
            if (isPreviewMode) {
                entryContainer.remove(previewScrollPane);
                isPreviewMode = false;
            } else {
                entryContainer.remove(entryScroll);
            }
            entryContainer.add(lockPanel, BorderLayout.CENTER);
        } else {
            entryContainer.remove(lockPanel);
            entryContainer.add(entryScroll, BorderLayout.CENTER);
        }
        entryContainer.revalidate();
        entryContainer.repaint();
    }
}
