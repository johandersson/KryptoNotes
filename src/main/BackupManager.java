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

import java.awt.Frame;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import main.HmacUtils;
import main.SecurityEventLogger;
import main.TamperDetector;
import main.SecureDeletionUtils;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import gui.DialogHelper;
import gui.LoadingProgressDialog;
import filehandling.FileMutationCoordinator;
import security.AppPathPolicy;
import security.BackupKeyDerivation;
import security.SecurityFilePolicy;
import utils.SafeExecution;

/**
 * Manages automatic and manual backups of log files.
 * Provides secure backup operations with configurable settings.
 */
public class BackupManager {
    private static final String PROP_BACKUP_DIRECTORY = "backupDirectory";
    private static final String PROP_BACKUP_DIRECTORY_CONFIGURED = "backupDirectoryConfigured";
    private static final String PROP_AUTO_BACKUP_ENABLED = "autoBackupEnabled";
    private static final String PROP_AUTO_BACKUP_INTERVAL = "autoBackupInterval";
    private static final String BOOL_TRUE = "true";
    private static final String BOOL_FALSE = "false";
    private static final String PROP_USER_HOME = "user.home";
    private static final int OPTION_CONFIGURE_DIRECTORY = 0;
    private static final int OPTION_USE_HOME_DIRECTORY = 1;
    private static final int LOGH_MAGIC_SIZE = 4;
    private static final int HMAC_SIZE_BYTES = 32;
    private static final String AUTO_BACKUP_PREFIX = "kryptonotes-auto-backup-";
    private static final String ENCRYPTED_BACKUP_EXTENSION = ".enc";
    private static final String JOURNAL_BACKUP_SUFFIX = ".journal.enc";

    private final Properties settings;
    private static final int MAX_NUMBERED_BACKUPS = 5;
    private static final int MAX_AUTO_BACKUPS = 10;
    private static final long SHOW_PROGRESS_THRESHOLD = 1024 * 1024; // Show progress for files > 1MB
    private long lastBackupTime;
    private long lastFileModified;
    private Frame parentFrame;

    public BackupManager(Properties settings) {
        this.settings = settings;
    }
    
    /**
     * Sets the parent frame for showing progress dialogs.
     */
    public void setParentFrame(Frame parent) {
        this.parentFrame = parent;
    }
    
    /**
     * Checks if backup directory is configured, and prompts user to set it up if not.
     * Should be called once on first use of auto-backup feature.
     */
    public void ensureBackupDirectoryConfigured() {
        String backupDir = settings.getProperty(PROP_BACKUP_DIRECTORY, "");
        String configuredFlag = settings.getProperty(PROP_BACKUP_DIRECTORY_CONFIGURED, BOOL_FALSE);
        
        // If already configured (either explicitly set or user made a choice), skip
        if (!backupDir.isEmpty() || BOOL_TRUE.equals(configuredFlag)) {
            return;
        }
        
        // Show one-time setup dialog
        if (parentFrame != null) {
            SwingUtilities.invokeLater(() -> showBackupDirectorySetupDialog());
        }
    }
    
    /**
     * Shows a dialog prompting user to configure backup directory.
     */
    private void showBackupDirectorySetupDialog() {
        String homeDir = System.getProperty(PROP_USER_HOME);
        String message = String.format(
            "<html><b>Backup Directory Not Configured</b><br><br>" +
            "You haven't set up a backup directory yet.<br><br>" +
            "<b>Current default:</b> %s<br><br>" +
            "Would you like to:<br>" +
            "• <b>Use your home directory</b> (default, easy)<br>" +
            "• <b>Configure a custom directory</b> (recommended)<br><br>" +
            "<i>This dialog will only appear once.</i></html>",
            homeDir
        );
        
        Object[] options = {"Configure Directory", "Use Home Directory"};
        int choice = DialogHelper.showOptions(
            parentFrame,
            "Backup Directory Setup",
            "Please configure your backup directory.",
            message,
            JOptionPane.QUESTION_MESSAGE,
            options,
            options[0]
        );

        if (choice == OPTION_CONFIGURE_DIRECTORY) { // Configure Directory
            JFileChooser fileChooser = new JFileChooser();
            fileChooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fileChooser.setDialogTitle("Select Backup Directory");
            fileChooser.setCurrentDirectory(new File(System.getProperty(PROP_USER_HOME)));

            int result = fileChooser.showDialog(parentFrame, "Select");

            if (result == JFileChooser.APPROVE_OPTION) {
                File selectedDir = fileChooser.getSelectedFile();
                String dirPath = selectedDir.getAbsolutePath();

                // Verify directory is writable
                if (!selectedDir.canWrite()) {
                    DialogHelper.showError(
                        parentFrame,
                        "Error",
                        "Permission Denied",
                        "Cannot write to selected directory.<br>" +
                        "Please choose a different location."
                    );
                    // Try again
                    showBackupDirectorySetupDialog();
                    return;
                }

                settings.setProperty(PROP_BACKUP_DIRECTORY, dirPath);
                settings.setProperty(PROP_BACKUP_DIRECTORY_CONFIGURED, BOOL_TRUE);
                saveSettings();

                DialogHelper.showInfo(
                    parentFrame,
                    "Backup Directory Set",
                    "Backup Directory Set",
                    "Backups will be saved to:<br><b>" + dirPath + "</b><br><br>" +
                    "You can change this later in Settings."
                );
            }
        } else if (choice == OPTION_USE_HOME_DIRECTORY) { // Use Home Directory
            settings.setProperty(PROP_BACKUP_DIRECTORY, homeDir);
            settings.setProperty(PROP_BACKUP_DIRECTORY_CONFIGURED, BOOL_TRUE);
            saveSettings();
        }
    }
    
    /**
     * Saves settings to file.
     */
    private void saveSettings() {
        try {
            Path settingsPath = AppPathPolicy.settingsFilePath();
            AppPathPolicy.assertSafeDirectory(settingsPath.getParent());
            AppPathPolicy.assertSafeRegularFile(settingsPath);
            Files.createDirectories(settingsPath.getParent());
            try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(settingsPath)) {
                settings.store(out, "LogHog Settings");
            }
            SecurityFilePolicy.ensureOwnerOnlyPermissions(settingsPath);
        } catch (IOException | SecurityException e) {
            // Security: Don't log exception details to console
        }
    }

    private void setOwnerOnlyPermissions(Path path) {
        SecurityFilePolicy.ensureOwnerOnlyPermissions(path);
    }

    /**
     * Creates a backup on application startup if file exists.
     * This protects against data loss from crashes or bugs.
     * Also ensures backup directory is configured if auto-backup is enabled.
     */
    public void performStartupBackup() {
        if (!isAutoBackupEnabled()) {
            return;
        }
        
        // Ensure backup directory is configured (only if auto-backup is already enabled)
        // Note: On first startup, auto-backup is disabled, so this won't trigger.
        // The main trigger is when user enables auto-backup in Settings.
        ensureBackupDirectoryConfigured();
        
        try {
            Path logPath = getLogFilePath();
            if (Files.exists(logPath) && Files.size(logPath) > 0) {
                performAutomaticBackup();
            }
        } catch (IOException e) {
            // Silently fail - don't block startup
        }
    }

    /**
     * Checks if periodic backup is needed based on time and file changes.
     * Call this periodically (e.g., every minute) for minimal overhead.
     */
    public void checkPeriodicBackup() {
        if (!isAutoBackupEnabled()) {
            return;
        }
        
        try {
            Path logPath = getLogFilePath();
            if (!Files.exists(logPath)) {
                return;
            }
            
            long currentModified = Files.getLastModifiedTime(logPath).toMillis();
            long currentTime = System.currentTimeMillis();
            int intervalMinutes = getBackupIntervalMinutes();
            
            // Only backup if: file changed AND enough time passed
            if (currentModified > lastFileModified && 
                (currentTime - lastBackupTime) > (intervalMinutes * 60000L)) {
                performAutomaticBackup();
                lastBackupTime = currentTime;
                lastFileModified = currentModified;
            }
        } catch (IOException e) {
            // Silently fail
        }
    }

    /**
     * Performs automatic backup if enabled in settings.
     * Called after encryption/decryption operations or periodically.
     */
    public void performAutomaticBackup() {
        if (!isAutoBackupEnabled()) {
            return;
        }

        // If called on the EDT, run the backup in a background thread to avoid blocking UI.
        if (SwingUtilities.isEventDispatchThread()) {
            Thread bg = new Thread(() -> performAutomaticBackupImpl(), "kryptonotes-automatic-backup");
            bg.setDaemon(true);
            bg.start();
            return;
        }

        // Otherwise run synchronously (useful for tests and non-UI callers)
        performAutomaticBackupImpl();
    }

    private void performAutomaticBackupImpl() {
        LoadingProgressDialog progressDialog = null;
        try {
            Path backupPath = createBackupPath();
            Path logPath = getLogFilePath();
            AppPathPolicy.assertSafeRegularFile(logPath);
            AppPathPolicy.assertSafeDirectory(backupPath.getParent());
            AppPathPolicy.assertSafeRegularFile(backupPath);

            // Show progress dialog for larger files (only if parentFrame is set)
            long fileSize = Files.exists(logPath) ? Files.size(logPath) : 0;
            if (fileSize > SHOW_PROGRESS_THRESHOLD && parentFrame != null) {
                progressDialog = new LoadingProgressDialog(parentFrame, "Automatic Backup");
                LoadingProgressDialog finalDialog = progressDialog;
                SwingUtilities.invokeLater(() -> {
                    finalDialog.setStatus("Saving backup...");
                    finalDialog.setProgress(0);
                    finalDialog.show();
                });
            }

            // Ensure backup directory exists
            Files.createDirectories(backupPath.getParent());
            AppPathPolicy.assertSafeDirectory(backupPath.getParent());

            if (progressDialog != null) {
                LoadingProgressDialog finalDialog = progressDialog;
                SwingUtilities.invokeLater(() -> finalDialog.setProgress(25));
            }

            ReentrantLock mutationLock = FileMutationCoordinator.lockFor(logPath);
            mutationLock.lock();
            try {
                wipeBackupPair(backupPath);

                if (progressDialog != null) {
                    LoadingProgressDialog finalDialog = progressDialog;
                    SwingUtilities.invokeLater(() -> finalDialog.setProgress(50));
                }

                TamperDetector tamperDetector = new TamperDetector();
                SafeExecution.run(() -> tamperDetector.recordBaseline(logPath));

                Files.copy(logPath, backupPath, StandardCopyOption.REPLACE_EXISTING);
                SafeExecution.run(() -> setOwnerOnlyPermissions(backupPath));
                copyJournalSidecarIfPresent(logPath, backupPath);

                if (SafeExecution.testOrFalse(() -> tamperDetector.isTampered(logPath))) {
                    SecurityEventLogger.log("TamperDetected", "Log file was modified during backup: " + logPath);
                }

                appendBackupHmac(backupPath);
                SecurityEventLogger.log("BackupCreated", "Backup file created and HMAC appended: " + backupPath);

                if (!verifyBackupWithHmac(logPath, backupPath)) {
                    SecurityEventLogger.log("BackupVerificationFailed", "Backup verification failed for: " + backupPath);
                    wipeBackupPair(backupPath);
                    return;
                }
            } finally {
                mutationLock.unlock();
            }

            if (progressDialog != null) {
                LoadingProgressDialog finalDialog = progressDialog;
                SwingUtilities.invokeLater(() -> finalDialog.setProgress(75));
            }


            if (progressDialog != null) {
                LoadingProgressDialog finalDialog = progressDialog;
                SwingUtilities.invokeLater(() -> finalDialog.setProgress(100));
            }

            // Rotate old backups asynchronously to avoid blocking
            Thread t = new Thread(() -> rotateAutoBackups());
            t.setDaemon(true);
            t.start();

        } catch (IOException | RuntimeException e) {
            // Security: Don't log exception details to console
            // Don't show UI errors for automatic backups
        } finally {
            // Close progress dialog after a brief delay to show completion
            if (progressDialog != null) {
                LoadingProgressDialog finalDialog = progressDialog;
                Thread t2 = new Thread(() -> {
                    try {
                        Thread.sleep(500); // Show completion briefly
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    finalDialog.close();
                });
                t2.setDaemon(true);
                t2.start();
            }
        }
    }

    /**
     * Session-only HMAC key derived from the user's password after authentication.
        * Never persisted to disk — derived fresh each session from password + salt.
     */
    private byte[] inMemoryHmacKey = null;

    /**
     * Derives and stores the backup HMAC key from the user's credentials.
     * Called after successful password authentication.
     */
    public void deriveAndSetHmacKey(char[] password, byte[] salt) {
        byte[] derivedV2 = BackupKeyDerivation.deriveV2(password, salt);
        clearInMemoryHmacKey();
        inMemoryHmacKey = derivedV2;
    }

    /**
     * Zeros and discards the in-memory HMAC key. Call on file lock.
     */
    public void clearInMemoryHmacKey() {
        if (inMemoryHmacKey != null) {
            java.util.Arrays.fill(inMemoryHmacKey, (byte) 0);
            inMemoryHmacKey = null;
        }
    }

    /**
     * Returns the session-derived HMAC key.
     * In encrypted-only mode, backups require successful authentication.
     */
    private byte[] getSessionHmacKeyOrThrow() {
        if (inMemoryHmacKey == null) {
            throw new IllegalStateException("Backup HMAC key unavailable until the encrypted file is unlocked.");
        }
        // Return a defensive copy — caller must not hold this reference
        return java.util.Arrays.copyOf(inMemoryHmacKey, inMemoryHmacKey.length);
    }

    private void appendBackupHmac(Path backupPath) throws IOException {
        byte[] key = null;
        byte[] data = null;
        byte[] hmac = null;
        try {
            key = getSessionHmacKeyOrThrow();
            data = Files.readAllBytes(backupPath);
            hmac = HmacUtils.computeHmacSha256(key, data);
            Files.write(backupPath, hmac, StandardOpenOption.APPEND);
            SafeExecution.run(() -> setOwnerOnlyPermissions(backupPath));
        } finally {
            if (key != null) {
                java.util.Arrays.fill(key, (byte) 0);
            }
            if (data != null) {
                java.util.Arrays.fill(data, (byte) 0);
            }
            if (hmac != null) {
                java.util.Arrays.fill(hmac, (byte) 0);
            }
        }
    }

    /**
     * Verifies backup by size and HMAC.
     */
    private boolean verifyBackupWithHmac(Path original, Path backup) {
        byte[] orig = null;
        byte[] backupAll = null;
        byte[] backupData = null;
        byte[] backupHmac = null;
        byte[] key = null;
        try {
            long originalSize = Files.size(original);
            long backupSize = Files.size(backup);
            if (backupSize < HMAC_SIZE_BYTES || originalSize + HMAC_SIZE_BYTES != backupSize) return false;

            orig = Files.readAllBytes(original);
            backupAll = Files.readAllBytes(backup);
            backupData = java.util.Arrays.copyOf(backupAll, backupAll.length - HMAC_SIZE_BYTES);
            backupHmac = java.util.Arrays.copyOfRange(backupAll, backupAll.length - HMAC_SIZE_BYTES, backupAll.length);
            key = getSessionHmacKeyOrThrow();
            boolean sizeMatch = orig.length == backupData.length;
            boolean hmacMatch = HmacUtils.verifyHmacSha256(key, backupData, backupHmac);
            return sizeMatch && hmacMatch;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (orig != null) {
                java.util.Arrays.fill(orig, (byte) 0);
            }
            if (backupAll != null) {
                java.util.Arrays.fill(backupAll, (byte) 0);
            }
            if (backupData != null) {
                java.util.Arrays.fill(backupData, (byte) 0);
            }
            if (backupHmac != null) {
                java.util.Arrays.fill(backupHmac, (byte) 0);
            }
            if (key != null) {
                java.util.Arrays.fill(key, (byte) 0);
            }
        }
    }

    /**
     * Creates a numbered backup (.bak, .bak.1, .bak.2, etc.) before file modifications.
     * This is fast and keeps recent history without accumulating files.
     * Backups are stored in the configured backup directory.
     */
    public void createNumberedBackup() {
        ReentrantLock mutationLock = null;
        try {
            Path logPath = getLogFilePath();
            mutationLock = FileMutationCoordinator.lockFor(logPath);
            mutationLock.lock();
            AppPathPolicy.assertSafeRegularFile(logPath);
            if (!Files.exists(logPath)) {
                return;
            }
            // Determine if the log file is encrypted by inspecting header magic
            boolean isEncrypted = false;
            try (java.io.InputStream in = Files.newInputStream(logPath)) {
                byte[] hdr = new byte[LOGH_MAGIC_SIZE];
                int r = in.read(hdr);
                if (r == LOGH_MAGIC_SIZE) {
                    isEncrypted = hdr[0] == 'L' && hdr[1] == 'O' && hdr[2] == 'G' && hdr[3] == 'H';
                }
            }
            if (!isEncrypted) {
                // Encrypted-only policy: skip numbered backup creation for non-encrypted files.
                return;
            }

            // Get backup directory
            Path backupDirPath = getSafeBackupDirectoryPath();
            AppPathPolicy.assertSafeDirectory(backupDirPath);
            Files.createDirectories(backupDirPath);

            // Create backup file path in the backup directory
            String bakFilename = logPath.getFileName().toString() + ".bak.enc";
            Path bakPath = backupDirPath.resolve(bakFilename);
            AppPathPolicy.assertSafeRegularFile(bakPath);
            
            // Rotate existing numbered backups (bak.4 -> delete, bak.3 -> bak.4, etc.)
            for (int i = MAX_NUMBERED_BACKUPS - 1; i > 0; i--) {
                Path oldBackup = Paths.get(bakPath.toString() + "." + i);
                Path oldBackupJournal = getJournalSidecarPath(oldBackup);
                if (i == MAX_NUMBERED_BACKUPS - 1) {
                    // Securely delete oldest backup to prevent recovery
                    if (Files.exists(oldBackup)) {
                        SecureDeletionUtils.wipeFile(oldBackup);
                    }
                    if (Files.exists(oldBackupJournal)) {
                        SecureDeletionUtils.wipeFile(oldBackupJournal);
                    }
                } else {
                    Path newBackup = Paths.get(bakPath.toString() + "." + (i + 1));
                    Path newBackupJournal = getJournalSidecarPath(newBackup);
                    if (Files.exists(oldBackup)) {
                        Files.move(oldBackup, newBackup, StandardCopyOption.REPLACE_EXISTING);
                    }
                    if (Files.exists(oldBackupJournal)) {
                        Files.move(oldBackupJournal, newBackupJournal, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            
            // Move previous backup to numbered slot (.bak -> .bak.1 or .bak.enc -> .bak.enc.1)
            if (Files.exists(bakPath)) {
                Files.move(bakPath, Paths.get(bakPath.toString() + ".1"), StandardCopyOption.REPLACE_EXISTING);
                Path bakJournal = getJournalSidecarPath(bakPath);
                if (Files.exists(bakJournal)) {
                    Files.move(bakJournal, getJournalSidecarPath(Paths.get(bakPath.toString() + ".1")), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            
            // Create new backup (encrypted files are copied as .bak.enc)
            Files.copy(logPath, bakPath, StandardCopyOption.REPLACE_EXISTING);
            copyJournalSidecarIfPresent(logPath, bakPath);
            appendBackupHmac(bakPath);
            
        } catch (IOException | RuntimeException e) {
            // Don't fail the save operation if backup fails
            // Security: Don't log exception details to console
        } finally {
            if (mutationLock != null && mutationLock.isHeldByCurrentThread()) {
                mutationLock.unlock();
            }
        }
    }

    /**
     * Creates a manual backup with user interaction.
     * Returns the backup path if successful, null if cancelled or failed.
     */
    public Path createManualBackup() {
        // This would be implemented in the UI layer
        // For now, return null to indicate manual backup should be handled by SettingsPanel
        return null;
    }

    /**
     * Checks if automatic backup is enabled.
     */
    public boolean isAutoBackupEnabled() {
        return BOOL_TRUE.equals(settings.getProperty(PROP_AUTO_BACKUP_ENABLED, BOOL_FALSE));
    }

    /**
     * Rotates auto backups, keeping only the most recent MAX_AUTO_BACKUPS files.
     */
    private void rotateAutoBackups() {
        ReentrantLock mutationLock = FileMutationCoordinator.lockFor(getLogFilePath());
        mutationLock.lock();
        try {
            Path backupDirPath = getSafeBackupDirectoryPath();
            
            if (!Files.exists(backupDirPath)) {
                return;
            }
            
            // Find all auto backup files
            List<Path> backups;
            try (var files = Files.list(backupDirPath)) {
                backups = files
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.startsWith(AUTO_BACKUP_PREFIX)
                            && name.endsWith(ENCRYPTED_BACKUP_EXTENSION)
                            && !name.endsWith(JOURNAL_BACKUP_SUFFIX);
                    })
                    .sorted(Comparator.comparing(p -> {
                        try {
                            return Files.getLastModifiedTime(p);
                        } catch (IOException e) {
                            return java.nio.file.attribute.FileTime.fromMillis(0L);
                        }
                    }))
                    .collect(Collectors.toList());
            }
            
            // Securely delete oldest backups if we exceed the limit
            while (backups.size() > MAX_AUTO_BACKUPS) {
                Path oldest = backups.remove(0);
                SafeExecution.run(() -> SecureDeletionUtils.wipeFile(oldest));
                SafeExecution.run(() -> SecureDeletionUtils.wipeFile(getJournalSidecarPath(oldest)));
            }
            
        } catch (IOException | RuntimeException e) {
            // Silently fail rotation
        } finally {
            mutationLock.unlock();
        }
    }
    
    /**
     * Gets the backup interval in minutes from settings.
     */
    private int getBackupIntervalMinutes() {
        try {
            return Integer.parseInt(settings.getProperty(PROP_AUTO_BACKUP_INTERVAL, "30"));
        } catch (NumberFormatException e) {
            return 30; // Default 30 minutes
        }
    }

    /**
     * Gets the configured auto-backup directory.
     */
    public String getAutoBackupDirectory() {
        String backupDir = settings.getProperty(PROP_BACKUP_DIRECTORY, "");
        if (backupDir.isEmpty()) {
            // Fallback to user home
            backupDir = System.getProperty(PROP_USER_HOME);
        }
        return backupDir;
    }

    private Path getSafeBackupDirectoryPath() {
        Path fallback = AppPathPolicy.userHomePath();
        Path normalized = AppPathPolicy.normalizeUserPath(getAutoBackupDirectory());
        return normalized != null ? normalized : fallback;
    }

    /**
     * Creates a unique backup file path with timestamp.
     */
    private Path createBackupPath() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        String filename = AUTO_BACKUP_PREFIX + timestamp + ENCRYPTED_BACKUP_EXTENSION;
        return getSafeBackupDirectoryPath().resolve(filename);
    }

    /**
     * Gets the path to the log file.
     */
    private Path getLogFilePath() {
        return AppPathPolicy.userHomePath().resolve("log.txt");
    }

    private Path getJournalSidecarPath(Path basePath) {
        return Paths.get(basePath.toString() + JOURNAL_BACKUP_SUFFIX);
    }

    private void copyJournalSidecarIfPresent(Path sourceLogPath, Path backupPath) throws IOException {
        Path sourceJournalPath = getJournalSidecarPath(sourceLogPath);
        if (!Files.exists(sourceJournalPath)) {
            return;
        }

        Path backupJournalPath = getJournalSidecarPath(backupPath);
        Files.copy(sourceJournalPath, backupJournalPath, StandardCopyOption.REPLACE_EXISTING);
        setOwnerOnlyPermissions(backupJournalPath);
    }

    private void wipeBackupPair(Path backupPath) {
        try {
            if (Files.exists(backupPath)) {
                SecureDeletionUtils.wipeFile(backupPath);
            }
        } catch (IOException ignored) {
        }

        try {
            Path backupJournalPath = getJournalSidecarPath(backupPath);
            if (Files.exists(backupJournalPath)) {
                SecureDeletionUtils.wipeFile(backupJournalPath);
            }
        } catch (IOException ignored) {
        }
    }

    /**
     * Securely deletes a file by overwriting it multiple times.
     * This method is public static so it can be used throughout the application
     * for consistent secure deletion of sensitive backup files.
     */
    // Secure deletion now uses SecureDeletionUtils.wipeFile
}