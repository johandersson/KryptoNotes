package filehandling;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

import encryption.FileEncryptionManager;
import main.BackupManager;

/**
 * Encapsulates asynchronous save and flush operations so UI code can delegate.
 */
public class AsyncSaver {
    private final Path filePath;
    private final FileEncryptionManager encryptionManager;
    private final EntryEditor entryEditor;
    private final FileCache cache;
    private final ReentrantLock mutationLock;
    private BackupManager backupManager;
    public void setBackupManager(BackupManager backupManager) {
        this.backupManager = backupManager;
    }

    public AsyncSaver(Path filePath, FileEncryptionManager encryptionManager, EntryEditor entryEditor, FileCache cache, BackupManager backupManager) {
        this.filePath = filePath;
        this.encryptionManager = encryptionManager;
        this.entryEditor = entryEditor;
        this.cache = cache;
        this.mutationLock = FileMutationCoordinator.lockFor(filePath);
        this.backupManager = backupManager;
    }

    public void saveTextAsync(String text, javax.swing.DefaultListModel<String> listModel, Runnable onComplete) {
        saveTextAsync(text, listModel, null, onComplete);
    }

    private void completeIfCurrent(long session, Runnable callback) {
        if (callback == null) return;
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (cache.isSecurityCurrent(session)) callback.run();
        });
    }

    /**
     * Saves an entry on a background thread while a progress dialog is shown.
     * <p>
     * The dialog stays open until {@code postSaveWork} has finished too, so slow
     * follow-up work (such as reparsing a very large log file to rebuild the entry
     * list) keeps giving the user feedback instead of freezing the UI silently.
     *
     * @param text the entry text to save
     * @param listModel the list model backing the entry list (unused here, kept for API compatibility)
     * @param postSaveWork optional work run on the background thread after the save, may be null
     * @param onComplete optional callback run on the EDT once everything is done, may be null
     */
    public void saveTextAsync(String text, javax.swing.DefaultListModel<String> listModel,
                              Runnable postSaveWork, Runnable onComplete) {
        if (text == null || text.isBlank()) return;
        final long session = cache.securityGeneration();
        final boolean encrypted = encryptionManager.isEncrypted();
        Thread t = new Thread(() -> {
            if (!cache.isSecurityCurrent(session)) return;
            gui.BackgroundProgress progress = gui.BackgroundProgress.show("Saving", "Saving entry...");

            try {
                try {
                    entryEditor.setBackupManager(backupManager);
                    entryEditor.createAndSaveEntry(text, encrypted, session);
                    if (cache.isSecurityCurrent(session)) cache.invalidateEntryCache();
                } catch (Exception e) {
                    completeIfCurrent(session, () -> {
                        filehandling.DialogHandler.showErrorDialog("<html><b>💾 Save Failed</b><br><br>Unable to save your log entry.</html>");
                    });
                }

                if (postSaveWork != null && cache.isSecurityCurrent(session)) {
                    progress.setStatus("Updating entry list...");
                    postSaveWork.run();
                }
            } finally {
                progress.close();
            }

            // Signal completion - caller handles list refresh for proper occurrence counting
            completeIfCurrent(session, onComplete);
        }, "kryptonotes-save-thread");
        t.setDaemon(false);
        t.start();
    }

    /**
     * Runs a potentially slow file operation on a background thread while showing
     * the same progress dialog used for loading large files, so the UI stays
     * responsive and the user can see that work is in progress.
     *
     * @param title dialog title
     * @param status initial status message
     * @param backgroundWork the work to run off the EDT
     * @param onComplete optional callback run on the EDT afterwards, may be null
     */
    public void runWithProgressAsync(String title, String status, Runnable backgroundWork, Runnable onComplete) {
        final long session = cache.securityGeneration();
        if (backgroundWork == null) {
            completeIfCurrent(session, onComplete);
            return;
        }
        Thread t = new Thread(() -> {
            if (!cache.isSecurityCurrent(session)) return;
            gui.BackgroundProgress progress = gui.BackgroundProgress.show(title, status);
            try {
                backgroundWork.run();
            } finally {
                progress.close();
            }
            completeIfCurrent(session, onComplete);
        }, "kryptonotes-progress-task");
        t.setDaemon(false);
        t.start();
    }

    public void flushPendingWritesAsync(Runnable onComplete) {
        final long session = cache.securityGeneration();
        final boolean encrypted = encryptionManager.isEncrypted();
        if (!cache.hasPendingWrites()) {
            completeIfCurrent(session, onComplete);
            return;
        }

        Thread t2 = new Thread(() -> {
            if (!cache.isSecurityCurrent(session)) return;
            gui.BackgroundProgress progress = gui.BackgroundProgress.show("Saving", "Saving file...");

            mutationLock.lock();
            try {
                if (!cache.isSecurityCurrent(session) || !cache.hasPendingWrites()) {
                    return;
                }
                long generation = cache.generation();
                List<String> pendingLines = cache.getPendingLines();
                if (encrypted) {
                    if (backupManager != null) backupManager.createNumberedBackup();
                    if (encryptionManager != null) {
                        encryptionManager.encryptFileFromLines(pendingLines);
                    }
                    entryEditor.syncAfterFullEncryptedWrite(pendingLines, generation);
                } else {
                    if (backupManager != null) backupManager.createNumberedBackup();
                    Files.write(filePath, pendingLines);
                    try { encryption.CryptoUtils.setOwnerOnlyPermissions(filePath); } catch (Exception ignored) {}
                }
                if (cache.isSecurityCurrent(session)) cache.clearPendingWrites();
            } catch (Exception e) {
                completeIfCurrent(session, () -> filehandling.DialogHandler.showErrorDialog("<html><b>💾 Write Failed</b><br><br>Unable to save changes to disk.</html>"));
            } finally {
                mutationLock.unlock();
                progress.close();
            }

            completeIfCurrent(session, onComplete);
        }, "kryptonotes-flush-thread");
        t2.setDaemon(false);
        t2.start();
    }
}
