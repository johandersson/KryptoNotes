package gui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import filehandling.BackupDuplicateResolution;
import filehandling.BackupImportPreview;
import security.AppPathPolicy;
import security.BackupRestoreVerifier;

final class BackupRestoreWorkflow {
    @FunctionalInterface
    interface Confirmation {
        boolean confirm(String title, String message);
    }

    @FunctionalInterface
    interface Message {
        void show(String title, String message);
    }

    @FunctionalInterface
    interface Restorer {
        void restore(Path backupPath) throws Exception;
    }

    @FunctionalInterface
    interface Previewer {
        BackupImportPreview preview(Path backupPath) throws Exception;
    }

    @FunctionalInterface
    interface ResolutionSelector {
        BackupDuplicateResolution select(BackupImportPreview preview);
    }

    @FunctionalInterface
    interface Importer {
        void importBackup(Path backupPath, BackupDuplicateResolution resolution) throws Exception;
    }

    @FunctionalInterface
    interface Wiper {
        void wipe(Path file) throws Exception;
    }

    private BackupRestoreWorkflow() {}

    static boolean importBackup(
            Path activeLog,
            Path backup,
            ResolutionSelector resolutionSelector,
            Message errorMessage,
            Runnable successMessage,
            Previewer previewer,
            Importer importer) {
        BackupImportPreview preview = null;
        try {
            if (!isValidBackupSelection(activeLog, backup)) {
                errorMessage.show("Invalid Backup", "Select a valid encrypted backup file.");
                return false;
            }

            preview = previewer.preview(backup);
            BackupDuplicateResolution resolution = resolutionSelector.select(preview);
            if (resolution == null) {
                return false;
            }

            importer.importBackup(backup, resolution);
            successMessage.run();
            return true;
        } catch (Exception e) {
            errorMessage.show("Import Failed", "Unable to import the selected backup. The active log was not changed.");
            return false;
        } finally {
            if (preview != null) {
                preview.clearSensitiveData();
            }
        }
    }

    static boolean importPlaintext(
            Path activeLog,
            Path plainLog,
            ResolutionSelector resolutionSelector,
            Message errorMessage,
            Runnable successMessage,
            Previewer previewer,
            Importer importer,
            Confirmation wipeConfirmation,
            Wiper wiper) {
        BackupImportPreview preview = null;
        try {
            if (!isValidPlaintextSelection(activeLog, plainLog)) {
                errorMessage.show("Invalid File",
                    "Select an unencrypted .LOG file. Encrypted backups are imported with Import from Backup.");
                return false;
            }

            preview = previewer.preview(plainLog);
            BackupDuplicateResolution resolution = resolutionSelector.select(preview);
            if (resolution == null) {
                return false;
            }

            importer.importBackup(plainLog, resolution);
            successMessage.run();
        } catch (Exception e) {
            errorMessage.show("Import Failed",
                "Unable to import the selected .LOG file. The active log was not changed.");
            return false;
        } finally {
            if (preview != null) {
                preview.clearSensitiveData();
            }
        }
        offerSecureWipe(plainLog, wipeConfirmation, errorMessage, wiper);
        return true;
    }

    private static void offerSecureWipe(
            Path plainLog, Confirmation wipeConfirmation, Message errorMessage, Wiper wiper) {
        if (!wipeConfirmation.confirm(
                "Secure Wipe Original",
                "The entries are now stored in your encrypted log.<br><br>"
                    + "Securely wipe the original unencrypted file?<br>"
                    + plainLog.getFileName()
                    + "<br><br>This cannot be undone.")) {
            return;
        }
        try {
            wiper.wipe(plainLog);
        } catch (Exception e) {
            errorMessage.show("Secure Wipe Failed",
                "The import succeeded, but the original unencrypted file could not be wiped. Delete it manually.");
        }
    }

    static boolean restore(
            Path activeLog,
            Path backup,
            Confirmation confirmation,
            Message errorMessage,
            Runnable successMessage,
            Restorer restorer) {
        try {
            if (!isValidBackupSelection(activeLog, backup)) {
                errorMessage.show("Invalid Backup", "Select a valid encrypted backup file.");
                return false;
            }

            long activeSize = Files.exists(activeLog, LinkOption.NOFOLLOW_LINKS) ? Files.size(activeLog) : 0L;
            long backupSize = Files.size(backup);
            String sizeComparison = "Current log.txt: " + formatSize(activeSize)
                + "<br>Selected backup: " + formatSize(backupSize);

            if (!confirmation.confirm(
                    "Restore Backup",
                    "Are you sure you want to replace the whole file?<br><br>" + sizeComparison)) {
                return false;
            }
            if (!confirmation.confirm(
                    "Confirm Restore",
                    "This will replace the entire open log.txt. This cannot be undone. Continue?")) {
                return false;
            }

            restorer.restore(backup);
            successMessage.run();
            return true;
        } catch (Exception e) {
            errorMessage.show("Restore Failed", "Unable to restore the selected backup. The active log was not restored.");
            return false;
        }
    }

    private static boolean isValidBackupSelection(Path activeLog, Path backup) throws IOException {
        AppPathPolicy.assertSafeRegularFile(activeLog);
        AppPathPolicy.assertSafeRegularFile(backup);
        return !activeLog.toAbsolutePath().normalize().equals(backup.toAbsolutePath().normalize())
            && Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)
            && BackupRestoreVerifier.isValidEncryptedBackup(backup);
    }

    private static boolean isValidPlaintextSelection(Path activeLog, Path plainLog) throws IOException {
        AppPathPolicy.assertSafeRegularFile(activeLog);
        AppPathPolicy.assertSafeRegularFile(plainLog);
        return !activeLog.toAbsolutePath().normalize().equals(plainLog.toAbsolutePath().normalize())
            && Files.isRegularFile(plainLog, LinkOption.NOFOLLOW_LINKS)
            && !encryption.EncryptionDetector.isFileEncrypted(plainLog);
    }

    private static String formatSize(long bytes) {
        return String.format(java.util.Locale.ROOT, "%,d bytes", bytes);
    }
}
