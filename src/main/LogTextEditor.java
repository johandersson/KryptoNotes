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

package main;

import java.awt.Menu;
import java.awt.MenuItem;
import java.awt.SystemTray;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.util.Base64;
import java.util.ArrayList;

import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.DefaultListModel;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JRootPane;
import javax.swing.JTabbedPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import filehandling.LogFileHandler;
import gui.AccentButton;
import gui.DialogHelper;
import gui.EntryPanel;
import gui.FullLogPanel;
import gui.LogListPanel;
import gui.NavItem;
import gui.SettingsPanel;
import gui.SystemTrayMenu;
import gui.LoadingProgressDialog;
import security.AppPathPolicy;
import security.SecurityFilePolicy;
import utils.PlatformSupport;

public final class LogTextEditor extends JFrame {
    private static final long serialVersionUID = 1L;

    private final Application application;
    private final JList<String> logList = new JList<>();

    private LogFileHandler logFileHandler;
    LogFileHandler getLogFileHandler() {
        return logFileHandler;
    }

    public FullLogPanel getFullLogPanel() {
        return fullLogPanel;
    }

    public EntryPanel getEntryPanel() {
        return entryPanel;
    }

    public LogListPanel getLogListPanel() {
        return logListPanel;
    }

    public SettingsPanel getSettingsPanel() {
        return settingsPanel;
    }

    public JTabbedPane getTabPane() {
        return tabPane;
    }

    private gui.StatusBar statusBar;

    public gui.StatusBar getStatusBar() {
        return statusBar;
    }

    void setStatusBar(gui.StatusBar statusBar) {
        this.statusBar = statusBar;
    }

    @Override
    public JRootPane getRootPane() {
        return super.getRootPane();
    }
    private final DefaultListModel<String> listModel = new DefaultListModel<>();

    private final java.util.List<NavItem> navItems = new ArrayList<>();
    AccentButton refreshButton = new AccentButton("Refresh");
    private final JTabbedPane tabPane = new JTabbedPane();

    private FullLogPanel fullLogPanel;

    private EntryPanel entryPanel;
    private LogListPanel logListPanel;
    private SettingsPanel settingsPanel;

    private final java.util.Properties settings = new java.util.Properties();
    private final java.nio.file.Path settingsPath = AppPathPolicy.settingsFilePath();

    private boolean isLocked;
    private final utils.AsyncRequestGate logLinkRequests = new utils.AsyncRequestGate();
    private final Object lockObject = new Object();
    private security.SensitiveWindowRegistry sensitiveWindows = new security.SensitiveWindowRegistry();
    private BackupManager backupManager;
    private javax.swing.Timer periodicBackupTimer;
    private javax.swing.Timer autoLockTimer;
    private boolean autoLockEnabled;
    private int autoLockTimeoutSeconds = 900; // Default 15 minutes

    // Remember the display timestamp currently shown in the entry editor when
    // the selection in the Log List is not present (e.g., opened from Full Log)
    private String currentEditedDisplayTimestamp = null;

    public void setCurrentEditedDisplayTimestamp(String ts) {
        this.currentEditedDisplayTimestamp = ts;
    }

    public String getCurrentEditedDisplayTimestamp() {
        return this.currentEditedDisplayTimestamp;
    }

    public boolean isLocked() {
        synchronized (lockObject) {
            return isLocked;
        }
    }

    public void setLocked(boolean locked) {
        if (!SwingUtilities.isEventDispatchThread()) {
            try {
                SwingUtilities.invokeAndWait(() -> setLocked(locked));
            } catch (Exception e) {
                throw new IllegalStateException("Unable to update lock state", e);
            }
            return;
        }
        synchronized (lockObject) {
            this.isLocked = locked;
            if (locked) {
                logLinkRequests.invalidate();
                sensitiveWindows().invalidate();
                currentEditedDisplayTimestamp = null;
                try {
                    clearSensitiveRuntimeState();
                } finally {
                    listModel.clear();
                    clearSystemTrayRecentLogs();
                    updateUILockState();
                }
                return;
            }
            updateUILockState();
            // Refresh system tray recent logs when unlocking
            SystemTrayMenu.updateRecentLogsMenu();
        }
    }

    private security.SensitiveWindowRegistry sensitiveWindows() {
        synchronized (lockObject) {
            if (sensitiveWindows == null) sensitiveWindows = new security.SensitiveWindowRegistry();
            return sensitiveWindows;
        }
    }

    public long getSessionGeneration() { return sensitiveWindows().generation(); }

    public boolean isSessionCurrent(long generation) {
        synchronized (lockObject) {
            return !isLocked && sensitiveWindows().isCurrent(generation);
        }
    }

    public AutoCloseable registerSensitiveWindow(Runnable cleanup) {
        return sensitiveWindows().register(cleanup);
    }

    private UIInitializer uiInitializer;
    private ActionHandler actionHandler;
    private SystemInitializer systemInitializer;
    private EncryptionHandler encryptionHandler;
    private LockShortcutDispatcher lockShortcutDispatcher;

    public LogTextEditor() {
        // Initialize application with services
        java.nio.file.Path logFilePath = java.nio.file.Paths.get(System.getProperty("user.home"), "log.txt");
        application = new Application(logFilePath);

        logFileHandler = (LogFileHandler) application.getLogFileOperations();

        // Load settings file FIRST so all features can use existing settings.
        loadSettingsFromDisk();

        // Initialize backup manager
        backupManager = new BackupManager(settings);
        backupManager.setParentFrame(this); // Set parent for progress dialogs
        logFileHandler.setBackupManager(backupManager);
        
        try {
            // Initialize action handler first (needed by components)
            actionHandler = new ActionHandler(this, logFileHandler, logList, listModel);

            // Initialize components (they may depend on actionHandler)
            initializeComponents();

            // Set panels on action handler
            actionHandler.setPanels(logListPanel, fullLogPanel);

            // Initialize UI using extracted class
            uiInitializer = new UIInitializer(this, tabPane, navItems, settings);
            uiInitializer.initializeUI();

            // Initialize system components (system tray, etc.)
            systemInitializer = new SystemInitializer(this);
            systemInitializer.initializeSystemComponents();

            // Initialize encryption handler before loading settings
            encryptionHandler = new EncryptionHandler(this, logFileHandler, settings,
                () -> {
                    try {
                        loadLogEntries();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                },
                this::updateUILockState,
                () -> {
                    try {
                        fullLogPanel.loadFullLog();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                },
                this::saveSettings,
                backupManager);

            // Setup key bindings and system components
            setupKeyBindings();
            loadSettings();

            // Initialize clipboard security settings
            initializeSecureClipboard();

            // Initialize auto-lock timer
            initializeAutoLock();

            // Persist always-on security defaults to normalize legacy settings.
            saveSettings();

            // Update system tray recent logs menu now that settings are loaded
            SystemTrayMenu.updateRecentLogsMenu();
            
            // Validate log file exists and is accessible before starting backups
            validateLogFileAccess();
            
            // Perform startup backup to protect against crashes
            backupManager.performStartupBackup();
            
            // Start periodic backup timer (checks every minute for changes)
            startPeriodicBackupTimer();

        } catch (Exception e) {
            // Security: Don't log exception details to console
            throw e;
        }
    }

    private void initializeComponents() {
        // Initialize panels
        entryPanel = new EntryPanel(this);
        logListPanel = new LogListPanel(this, logFileHandler, listModel, logList);
        fullLogPanel = new FullLogPanel(this, logFileHandler);
        settingsPanel = new SettingsPanel(this, settings, settingsPath, logFileHandler);
    }

    private java.nio.file.Path getLegacySettingsPath() {
        return java.nio.file.Paths.get(System.getProperty("user.home"), "kryptonotes_settings.properties");
    }

    private void loadSettingsFromDisk() {
        java.nio.file.Path legacyPath = getLegacySettingsPath();
        java.nio.file.Path sourcePath = java.nio.file.Files.exists(settingsPath) ? settingsPath : legacyPath;

        if (sourcePath == null || !java.nio.file.Files.exists(sourcePath)) {
            return;
        }

        try (java.io.InputStream fis = java.nio.file.Files.newInputStream(sourcePath)) {
            settings.load(fis);
            if (sourcePath.equals(legacyPath)) {
                saveSettings();
            }
        } catch (Exception e) {
            // Settings will use defaults if load fails
        }
    }

    public ActionListener copyLogEntryTextToClipBoard() {
        return actionHandler.createCopyLogEntryAction();
    }

    public void quickEntry() {
        actionHandler.createNewQuickEntryAction().actionPerformed(null);
    }

    public boolean hasLogEntry(String timestamp) {
        if (isLocked()) return false;
        try {
            return utils.LogEntryLink.findTimestamp(timestamp, logFileHandler.getParsedEntries()) != null;
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to check log entries", ex);
        }
    }

    /**
     * Entries available for the log-link picker. Empty while locked or on read failure.
     */
    public java.util.List<java.util.List<String>> getLinkableEntries() {
        if (isLocked()) return java.util.List.of();
        try {
            return logFileHandler.getParsedEntries();
        } catch (Exception ex) {
            return java.util.List.of();
        }
    }

    public void openLogLink(String timestamp) {
        if (isLocked()) return;
        final long request = logLinkRequests.start();
        new javax.swing.SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return utils.LogEntryLink.findTimestamp(timestamp, logFileHandler.getParsedEntries());
            }

            @Override
            protected void done() {
                if (isLocked() || !logLinkRequests.isCurrent(request)) return;
                try {
                    String rawTimestamp = get();
                    if (rawTimestamp == null) {
                        gui.DialogHelper.showError(LogTextEditor.this, "Log Link", "No log entry exists at that date and time.");
                        return;
                    }
                    var date = utils.DateHandler.parseTimestamp(rawTimestamp);
                    tabPane.setSelectedIndex(1);
                    logListPanel.setFilterAndApply(date.getYear(), date.getMonthValue(), () -> {
                        if (isLocked() || !logLinkRequests.isCurrent(request)) return;
                        if (!logListPanel.selectEntryByTimestampAndContent(rawTimestamp, null)) {
                            gui.DialogHelper.showEntryNotFound(logListPanel);
                        }
                    });
                } catch (Exception ex) {
                    gui.DialogHelper.showError(LogTextEditor.this, "Log Link", "Unable to open the linked log entry.");
                }
            }
        }.execute();
    }

    public AbstractAction createNewQuickEntry() {
        return (AbstractAction) actionHandler.createNewQuickEntryAction();
    }

    public void saveEditedLogEntry() {
        actionHandler.saveEditedLogEntry();
    }

    // Helper: choose and show first log if list has any entries
    private void loadAndDisplayEntry(String timestamp) {
        if (timestamp != null && !timestamp.isBlank()) {
            String content = logFileHandler.loadEntry(timestamp);
            logListPanel.getEntryArea().setText(content);
            // Remember the timestamp shown in the editor
            setCurrentEditedDisplayTimestamp(timestamp);
        } else {
            logListPanel.getEntryArea().setText("");
            setCurrentEditedDisplayTimestamp(null);
        }
    }

    public void selectFirstLogIfAny() {
        if (listModel.getSize() > 0) {
            // choose index 0 (first in model). If your model is sorted newest-first,
            // index 0 will be the newest; adjust if your model ordering differs.
            logList.setSelectedIndex(0);
            logList.ensureIndexIsVisible(0);
            String item = listModel.getElementAt(0);
            loadAndDisplayEntry(item);
        } else {
            // nothing to show
            logList.clearSelection();
            logListPanel.getEntryArea().setText("");
        }
    }

    public void deleteSelectedEntry() {
        actionHandler.deleteSelectedEntry();
    }

    public void editDateTime() {
        actionHandler.editDateTime();
    }

    public void saveLogEntry() {
        actionHandler.saveLogEntry();
    }

    /**
     * Reloads all entries from the log file and then re-applies the filter that is
     * currently selected in the Log List view, so the list content always matches
     * the year/month selection shown to the user.
     */
    public void loadLogEntries() throws Exception {
        loadAllLogEntries();
        if (logListPanel != null) {
            logListPanel.refreshYearsAndApplyFilter();
        }
    }

    /**
     * Reloads all entries without applying the Log List date filter.
     */
    public void loadAllLogEntries() throws Exception {
        logFileHandler.loadLogEntries(listModel);
        updateLogListView();
    }

    public void updateLogListView() {
        logList.setModel(listModel);
    }

    // updated setupKeyBindings method
    private void setupKeyBindings() {
        lockShortcutDispatcher = new LockShortcutDispatcher(this, this::isLocked, this::manualLock);
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .addKeyEventDispatcher(lockShortcutDispatcher);

        JRootPane rootPane = getRootPane();
        InputMap inputMap = rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = rootPane.getActionMap();

        int shortcutMask = PlatformSupport.menuShortcutMask();
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_R, shortcutMask), "load");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_F, shortcutMask), "find");

        actionMap.put("load", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                if (isLocked) {
                    DialogHelper.showFileLocked(LogTextEditor.this);
                    return;
                }
                try {
                    loadLogEntries();
                    fullLogPanel.loadFullLog();
                    SystemTrayMenu.updateRecentLogsMenu();
                } catch (Exception ex) {
                    // Security: Don't expose exception details (Guideline 2-1)
                    logFileHandler.showErrorDialog("<html><b>🔄 Reload Failed</b><br><br>Unable to reload log data.<br><br><i>Tip: Check the log file and try again.</i></html>");
                }
            }
        });
        actionMap.put("find", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                showFindDialogAndSearch();
            }
        });
    }

    // new method: shows input dialog and triggers search
    private void showFindDialogAndSearch() {
        //if in some other tab, first jump to Full Log tab, first check if not already there
        if (tabPane.getSelectedIndex() != 2) {
            tabPane.setSelectedIndex(2);
        }
        fullLogPanel.openSearchDialog();
    }
    public static void main(String[] args) {
        installGlobalExceptionLogging();

        // Check if running in headless environment
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            // Log and exit when running in an unsupported headless environment
            utils.Log.error("LogHog cannot run in a headless environment. Exiting.");
            System.exit(1);
        }
        
        // Set up native look and feel for all platforms
        try {
            String os = System.getProperty("os.name").toLowerCase();
            if (os.contains("mac")) {
                // macOS-specific settings
                System.setProperty("apple.laf.useScreenMenuBar", "true");
                System.setProperty("apple.awt.application.name", "LogHog");
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } else if (os.contains("linux")) {
                // Try GTK+ on Linux for native look
                try {
                    UIManager.setLookAndFeel("com.sun.java.swing.plaf.gtk.GTKLookAndFeel");
                } catch (Exception e) {
                    // Fall back to system default
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                }
            } else {
                // Windows or other - use Windows L&F if available
                for (javax.swing.UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                    if ("Windows".equals(info.getName())) {
                        UIManager.setLookAndFeel(info.getClassName());
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            // Some JDK/OS combinations throw ExceptionInInitializerError (an Error, not
            // an Exception) here when a native L&F fails to load its resources.
            utils.Log.error("Failed to initialize native look and feel; continuing with defaults", t);
        }

        // Let the OS draw the title bar and buttons (native chrome)
        JFrame.setDefaultLookAndFeelDecorated(false);
        
        if (SingleInstanceManager.isAnotherInstanceRunning()) {
            SingleInstanceManager.showAlreadyRunningDialog();
            SingleInstanceManager.notifyExistingInstance();
            System.exit(0);
        }

        // Construct the main UI on the EDT. The constructor and loadSettings
        // will show splash and the loading progress at the appropriate times.
        SwingUtilities.invokeLater(() -> {
            try {
                new LogTextEditor();
                // don't call setVisible here: loadSettings will make the
                // window visible after any loading/decryption completes.
                // Note: Single-instance enforcement now uses file locking (see SingleInstanceManager)
            } catch (Throwable t) {
                // Catch Throwable so startup Errors are captured when no console is attached.
                logFatalAndExit("Fatal error starting UI", t);
            }
        });
    }

    private static void installGlobalExceptionLogging() {
        if (Thread.getDefaultUncaughtExceptionHandler() != null) {
            return;
        }
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) ->
            logFatalAndExit("Uncaught exception on thread " + thread.getName(), throwable));
    }

    private static void logFatalAndExit(String message, Throwable throwable) {
        logFatal(message, throwable);
        System.exit(1);
    }

    private static void logFatal(String message, Throwable throwable) {
        try {
            utils.Log.error(message, throwable);
        } catch (Throwable ignored) {
            // Fall back below.
        }
        try {
            System.err.println(message);
            // Security: Don't print full stack trace in fallback logging
            // Stack traces may contain sensitive information
            if (throwable != null) {
                String exceptionMsg = throwable.getMessage();
                if (exceptionMsg != null && !exceptionMsg.isBlank()) {
                    System.err.println("Details: " + exceptionMsg);
                }
            }
        } catch (Throwable ignored) {
            // Last-resort logging must never throw.
        }
    }

    public void updateRecentLogsMenu(Menu recentLogsMenu) {
        //return 5 most recent log entries as menu items
        recentLogsMenu.removeAll();
        java.util.List<String> recentLogs = logFileHandler.getRecentLogEntries(10);

        for (String logEntry : recentLogs) {
            MenuItem logItem = new MenuItem(logEntry);
            logItem.addActionListener(e -> {
                checkIfWindowIsVisible();
                loadAndDisplayEntry(logEntry);
                tabPane.setSelectedIndex(1); // switch to Log Entries tab
                logList.setSelectedValue(logEntry, true); // select the log entry in the list
                logListPanel.getEntryArea().requestFocusInWindow();
            });
            recentLogsMenu.add(logItem);
        }
    }

    /**
     * Clears sensitive recent log entries from the system tray menu.
     * Called when the file is locked to prevent sensitive information from being visible.
     */
    private void clearSystemTrayRecentLogs() {
        if (SystemTrayMenu.recentLogsMenu != null) {
            SystemTrayMenu.recentLogsMenu.removeAll();
        }
    }

    private void checkIfWindowIsVisible() {
        //if LogTextEditor is not visible, make it visible when a recent log is clicked
        boolean isMinimized = (this.getExtendedState() & JFrame.ICONIFIED) == JFrame.ICONIFIED;
        if (!this.isVisible() || isMinimized) {
            this.setVisible(true);
            this.setExtendedState(JFrame.NORMAL);
            this.toFront();
        }
    }

    private void showStartupWindow() {
        if (SwingUtilities.isEventDispatchThread()) {
            checkIfWindowIsVisible();
            return;
        }
        SwingUtilities.invokeLater(this::checkIfWindowIsVisible);
    }

    private void showStartupWindowWithError(String message) {
        showStartupWindow();
        logFileHandler.showErrorDialog(message);
    }

    private void loadSettings() {
        if (java.nio.file.Files.exists(settingsPath)) {
            try (java.io.InputStream fis = java.nio.file.Files.newInputStream(settingsPath)) {
                settings.load(fis);
                settings.setProperty("encrypted", "true");
                saveSettings();
                settingsPanel.loadCurrentSettings();
                // Show splash screen on startup if enabled
                if ("true".equals(settings.getProperty("showSplashOnStartup", "true"))) {
                    new gui.SplashScreen().setVisible(true);
                }
                String backupDir = settings.getProperty("backupDirectory", "");
                logFileHandler.setBackupDirectory(backupDir);
                boolean dataLoaded = false;
                if (!java.nio.file.Files.exists(logFileHandler.getFilePath())) {
                    bootstrapEncryptedLogIfNeeded();
                }

                dataLoaded = encryptionHandler.handleEncryptionSetup();
                if (!dataLoaded) {
                    setLocked(true);
                    showStartupWindow();
                    return;
                }
                setLocked(false);
                try {
                    fullLogPanel.loadFullLog();
                    showStartupWindow();
                } catch (Exception e) {
                    utils.Log.error("Startup failed while loading full log data (existing settings path)", e);
                    showStartupWindowWithError("<html><b>📂 Load Failed</b><br><br>Unable to load full log data.<br><br><i>Tip: The file may be missing or corrupted.</i></html>");
                }
            } catch (Exception e) {
                // Security: Don't expose exception details (Guideline 2-1)
                utils.Log.error("Startup failed while loading settings", e);
                showStartupWindowWithError("<html><b>⚙️ Settings Load Failed</b><br><br>Unable to load application settings.<br><br><i>Tip: Settings will use defaults.</i></html>");
            }
        } else {
            settings.setProperty("encrypted", "true");
            if (!java.nio.file.Files.exists(logFileHandler.getFilePath())) {
                bootstrapEncryptedLogIfNeeded();
            }
            if (java.nio.file.Files.exists(logFileHandler.getFilePath()) && !logFileHandler.isEncrypted()
                    && !encryptionHandler.handleEncryptionSetup()) {
                setLocked(true);
                showStartupWindow();
                return;
            }
            if (logFileHandler.isEncrypted()) setLocked(false);

            LoadingProgressDialog progressDialog = new LoadingProgressDialog(this, "Loading");
            if (java.nio.file.Files.exists(logFileHandler.getFilePath())) {
                progressDialog.setStatus("Loading log entries...");
                progressDialog.setIndeterminate(true);
                progressDialog.show();
            }

            Runnable startupLoad2 = () -> {
                try {
                    loadLogEntries();
                    fullLogPanel.loadFullLog();
                    showStartupWindow();
                } catch (Exception e) {
                    utils.Log.error("Startup failed while loading log data (no settings path)", e);
                    showStartupWindowWithError("<html><b>📂 Load Failed</b><br><br>Unable to load log data.<br><br><i>Tip: The file may be missing or corrupted.</i></html>");
                } finally {
                    try { progressDialog.close(); } catch (Exception ignore) {}
                }
            };
            Thread startupThread2 = new Thread(startupLoad2, "kryptonotes-startup-load");
            startupThread2.setDaemon(true);
            startupThread2.start();
        }
    }

    private void saveSettings() {
        try {
            AppPathPolicy.assertSafeDirectory(settingsPath.getParent());
            AppPathPolicy.assertSafeRegularFile(settingsPath);
            java.nio.file.Files.createDirectories(settingsPath.getParent());
        } catch (Exception ignored) {
            // Fall through to write attempt for consistent user-facing error behavior.
        }

        try (java.io.OutputStream fos = java.nio.file.Files.newOutputStream(settingsPath)) {
            settings.store(fos, "LogHog settings");
            SecurityFilePolicy.ensureOwnerOnlyPermissions(settingsPath);
            if (SecurityFilePolicy.persistPermissionWarningFlagIfNeeded(settings, settingsPath)) {
                logFileHandler.showErrorDialog("<html><b>⚠️ Security Notice</b><br><br>Strict owner-only file permission verification is unavailable on this platform.<br><br><i>Tip: Ensure your OS account and disk are protected.</i></html>");
            }
        } catch (Exception e) {
            // Security: Don't expose exception details (Guideline 2-1)
            logFileHandler.showErrorDialog("<html><b>💾 Settings Save Failed</b><br><br>Unable to save application settings.<br><br><i>Tip: Settings may not persist between sessions.</i></html>");
        }
    }

    private void bootstrapEncryptedLogIfNeeded() {
        Object[] options = {"Create Encrypted", "Cancel"};
        int choice = DialogHelper.showOptions(
            this,
            "Secure Setup",
            "No Log File Found",
            "For better security, create an encrypted log file now.",
            JOptionPane.QUESTION_MESSAGE,
            options,
            options[0]
        );

        if (choice != 0) {
            return;
        }

        try (gui.PasswordDialog.PasswordResult pwdResult =
                 gui.PasswordDialog.showPasswordDialog(this,
                     "Create Encryption Password",
                     "Create a password to protect your new log file.",
                     true)) {
            char[] password = pwdResult.password;
            if (password == null || password.length == 0) {
                return;
            }

            java.nio.file.Path logPath = logFileHandler.getFilePath();
            java.nio.file.Files.createDirectories(logPath.getParent());

            logFileHandler.enableEncryption(password);
            byte[] salt = logFileHandler.getSalt();
            if (salt != null) {
                settings.setProperty("encrypted", "true");
                settings.setProperty("salt", Base64.getEncoder().encodeToString(salt));
                saveSettings();
            }
        } catch (Exception e) {
            logFileHandler.showErrorDialog("<html><b>🔐 Encryption Setup Failed</b><br><br>Unable to initialize encrypted storage.<br><br><i>Tip: You can retry from Settings.</i></html>");
        }
    }

    public void manualLock() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::manualLock);
            return;
        }
        synchronized (lockObject) {
            isLocked = true;
            sensitiveWindows().invalidate();
            try {
                logFileHandler.compactEncryptedJournal();
            } catch (Exception ignored) {}
            setLocked(true);
            fullLogPanel.loadFullLog(); // This will show empty since locked
            
            // Stop auto-lock timer since file is now locked
            if (autoLockTimer != null) {
                autoLockTimer.stop();
            }
        }
    }

    public void manualUnlock() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::manualUnlock);
            return;
        }
        boolean success = encryptionHandler.reloadEncryptedLog();
        if (success) {
            synchronized (lockObject) {
                setLocked(false);
                
                // Restart auto-lock timer if enabled
                if (autoLockEnabled) {
                    startAutoLockTimer();
                }
            }
            SwingUtilities.invokeLater(() -> {
                if (!isLocked() && tabPane.getSelectedIndex() == 0) {
                    var textArea = entryPanel.getTextArea();
                    textArea.requestFocusInWindow();
                    textArea.setCaretPosition(textArea.getDocument().getLength());
                }
            });
        }
    }    

    /**
     * Initializes the auto-lock timer if enabled.
     * Reads settings and sets up activity tracking.
     */
    private void initializeAutoLock() {
        autoLockEnabled = true;
        settings.setProperty("autoLockEnabled", "true");
        try {
            autoLockTimeoutSeconds = Integer.parseInt(settings.getProperty("autoLockTimeout", "900"));
            // Validate timeout is within reasonable bounds (10 seconds to 24 hours)
            if (autoLockTimeoutSeconds < 10 || autoLockTimeoutSeconds > 86400) {
                autoLockTimeoutSeconds = 900; // Default to 15 minutes
            }
        } catch (NumberFormatException e) {
            autoLockTimeoutSeconds = 900; // Default to 15 minutes
        }

        if (autoLockEnabled) {
            startAutoLockTimer();
            setupActivityTracking();
        }
    }

    /**
     * Updates auto-lock settings and restarts timer if needed.
     */
    public void updateAutoLockSettings(boolean enabled, String timeoutStr) {
        autoLockEnabled = true;
        settings.setProperty("autoLockEnabled", "true");
        try {
            autoLockTimeoutSeconds = Integer.parseInt(timeoutStr);
            // Validate timeout is within reasonable bounds (10 seconds to 24 hours)
            if (autoLockTimeoutSeconds < 10 || autoLockTimeoutSeconds > 86400) {
                autoLockTimeoutSeconds = 900; // Default to 15 minutes
            }
        } catch (NumberFormatException e) {
            autoLockTimeoutSeconds = 900;
        }

        // Stop existing timer
        if (autoLockTimer != null) {
            autoLockTimer.stop();
            autoLockTimer = null;
        }

        // Keep auto-lock always enabled.
        if (autoLockEnabled && !isLocked) {
            startAutoLockTimer();
        }
    }

    /**
     * Starts the auto-lock timer that will lock the file after inactivity.
     */
    private void startAutoLockTimer() {
        if (autoLockTimer != null) {
            autoLockTimer.stop();
        }

        // Convert seconds to milliseconds for Timer
        int timeoutMs = autoLockTimeoutSeconds * 1000;
        autoLockTimer = new javax.swing.Timer(timeoutMs, e -> {
            if (!isLocked && autoLockEnabled) {
                SwingUtilities.invokeLater(() -> {
                    manualLock();
                });
            }
        });
        autoLockTimer.setRepeats(false); // Only fire once
        autoLockTimer.start();
    }

    /**
     * Resets the auto-lock timer when user activity is detected.
     */
    private void resetAutoLockTimer() {
        if (autoLockEnabled && !isLocked && autoLockTimer != null) {
            autoLockTimer.restart();
        }
    }

    /**
     * Sets up activity tracking to reset auto-lock timer on user interaction.
     */
    private void setupActivityTracking() {
        // Add global mouse and keyboard listeners to detect activity
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
            if (event instanceof java.awt.event.MouseEvent || 
                event instanceof java.awt.event.KeyEvent) {
                resetAutoLockTimer();
            }
        }, java.awt.AWTEvent.MOUSE_EVENT_MASK | 
           java.awt.AWTEvent.KEY_EVENT_MASK |
           java.awt.AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    /**
     * Starts a timer that periodically checks if backup is needed.
     * Runs every 60 seconds with minimal overhead.
     */
    private void startPeriodicBackupTimer() {
        periodicBackupTimer = new javax.swing.Timer(60000, e -> {
            // Run backup check in background to avoid blocking UI
            Thread backupChecker = new Thread(() -> backupManager.checkPeriodicBackup(), "kryptonotes-backup-check");
            backupChecker.setDaemon(true);
            backupChecker.start();
        });
        periodicBackupTimer.start();
    }
    private void updateUILockState() {
        if (isLocked) {
            if (logListPanel != null) logListPanel.clearSearch();
            if (fullLogPanel != null) fullLogPanel.clearSearch();
        }
        if (entryPanel != null) entryPanel.setLocked(isLocked);
        if (logListPanel != null) logListPanel.setLocked(isLocked);
        if (fullLogPanel != null) fullLogPanel.updateLockButton();
        // Also disable logListPanel if needed, but since listModel is cleared, maybe not necessary
    }

    private void initializeSecureClipboard() {
        // Keep clipboard auto-clear always enabled.
        settings.setProperty("clipboardAutoClear", "true");
        // If a previous run crashed after copying sensitive content, clear clipboard on next start.
        clipboard.SecureClipboardManager.recoverClipboardAfterCrash();
        int timeout = Integer.parseInt(settings.getProperty("clipboardTimeout", "30"));
        // Validate timeout is within SecureClipboardManager bounds (5-30 seconds)
        if (timeout < 5 || timeout > 30) {
            timeout = 15; // Default to 15 seconds
        }

        clipboard.SecureClipboardManager.setAutoClearEnabled(true);
        try {
            clipboard.SecureClipboardManager.setTimeoutSeconds(timeout);
        } catch (IllegalArgumentException e) {
            // If saved timeout is invalid, use default
            try {
                clipboard.SecureClipboardManager.setTimeoutSeconds(30);
            } catch (IllegalArgumentException e2) {
                // This should never happen with hardcoded 30
            }
        }

        // Cleanup is now handled directly in UIInitializer before System.exit(0)
        // No shutdown hook needed
    }
    
    /**
     * Validates that the log file exists and is accessible before starting the application.
     * Shows warning dialog if file is missing or has permission issues.
     */
    private void validateLogFileAccess() {
        java.io.File logFile = new java.io.File(logFileHandler.getFilePath().toString());
        if (!logFile.exists()) {
            return;
        }

        // Check if file is readable
        if (!logFile.canRead()) {
            DialogHelper.showError(this, "Permission Error", "Cannot Read Log File",
                "The log file exists but cannot be read:<br>" +
                "<code>" + logFile.getAbsolutePath() + "</code><br><br>" +
                "Possible solutions:<br>• Check file permissions<br>• Close other programs that may have locked the file<br>• Ensure your user account has access to this file");
        }
        
        // Check if file is writable
        if (!logFile.canWrite()) {
            DialogHelper.showWarning(this, "Read-Only File", "Log File is Read-Only",
                "The log file exists but cannot be modified:<br>" +
                "<code>" + logFile.getAbsolutePath() + "</code><br><br>To fix this:<br>1. Open your file manager and locate the file<br>2. Open file information/properties and grant write permission to your user<br>3. Save the change and restart the application");
        }
    }

    /**
     * Shuts down background timers and resources before application exit.
     * Call this before System.exit() to ensure clean shutdown.
     */
    public void shutdown() {
        try {
            if (lockShortcutDispatcher != null) {
                java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                        .removeKeyEventDispatcher(lockShortcutDispatcher);
                lockShortcutDispatcher = null;
            }
            setLocked(true);
            if (autoLockTimer != null) {
                autoLockTimer.stop();
                autoLockTimer = null;
            }
            if (periodicBackupTimer != null) {
                periodicBackupTimer.stop();
                periodicBackupTimer = null;
            }
            if (fullLogPanel != null) fullLogPanel.dispose();
            if (SystemTray.isSupported() && gui.SystemTrayMenu.trayIcon != null) {
                SystemTray.getSystemTray().remove(gui.SystemTrayMenu.trayIcon);
            }
        } catch (Exception ignored) {
            // Best-effort cleanup; always continue to release instance lock.
        } finally {
            try {
                clipboard.SecureClipboardManager.shutdown();
            } finally {
                SingleInstanceManager.releaseLock();
            }
        }
    }

    private void clearSensitiveRuntimeState() {
        logLinkRequests.invalidate();
        try {
            if (logFileHandler != null) logFileHandler.clearSensitiveData();
        } finally {
            try {
                if (backupManager != null) backupManager.clearInMemoryHmacKey();
            } finally {
                try {
                    if (fullLogPanel != null) {
                        fullLogPanel.clearRuntimeCaches();
                        fullLogPanel.clearSensitiveDisplayData();
                    }
                } finally {
                    clipboard.SecureClipboardManager.onLock();
                }
            }
        }
    }

}
