package gui;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import encryption.EncryptionManager;
import encryption.FileEncryptionManager;
import filehandling.BackupDuplicateResolution;
import filehandling.BackupImportPreview;

class BackupRestoreWorkflowTest {
    @TempDir
    Path tempDir;

    @Test
    void confirmsTwiceShowsBothFileSizesAndRestoresOnlyAfterBothYesAnswers() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current log");
        Path backup = encryptedBackup("backup");
        List<String> prompts = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int[] confirmations = {0};
        int[] restores = {0};
        int[] successes = {0};

        boolean restored = BackupRestoreWorkflow.restore(
            active,
            backup,
            (title, message) -> {
                confirmations[0]++;
                prompts.add(message);
                return true;
            },
            (title, message) -> errors.add(message),
            () -> successes[0]++,
            selected -> {
                assertEquals(backup, selected);
                restores[0]++;
            }
        );

        assertTrue(restored);
        assertEquals(2, confirmations[0]);
        assertEquals(1, restores[0]);
        assertEquals(1, successes[0]);
        assertTrue(errors.isEmpty());
        assertTrue(prompts.get(0).contains("Are you sure you want to replace the whole file?"));
        assertTrue(prompts.get(0).contains("Current log.txt: " + Files.size(active) + " bytes"));
        assertTrue(prompts.get(0).contains("Selected backup: " + Files.size(backup) + " bytes"));
        assertTrue(prompts.get(1).contains("cannot be undone"));
    }

    @Test
    void decliningEitherConfirmationNeverRestores() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path backup = encryptedBackup("backup");

        for (int declineAt = 1; declineAt <= 2; declineAt++) {
            int confirmationToDecline = declineAt;
            int[] confirmations = {0};
            int[] restores = {0};
            boolean restored = BackupRestoreWorkflow.restore(
                active,
                backup,
                (title, message) -> ++confirmations[0] != confirmationToDecline,
                (title, message) -> fail(message),
                () -> fail("Cancellation must not report success"),
                selected -> restores[0]++
            );
            assertFalse(restored);
            assertEquals(confirmationToDecline, confirmations[0]);
            assertEquals(0, restores[0]);
        }
    }

    @Test
    void duplicateImportPreviewsAndAppliesSelectedResolution() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path backup = encryptedBackup("backup");
        BackupImportPreview preview = new BackupImportPreview(
            2,
            1,
            List.of(new BackupImportPreview.Duplicate(
                "09:00 2026-12-01", "Current text", "Backup text"))
        );
        AtomicReference<BackupDuplicateResolution> applied = new AtomicReference<>();

        boolean imported = BackupRestoreWorkflow.importBackup(
            active,
            backup,
            selectedPreview -> {
                assertEquals(preview, selectedPreview);
                return BackupDuplicateResolution.OVERWRITE;
            },
            (title, message) -> fail(message),
            () -> {},
            selected -> preview,
            (selected, resolution) -> applied.set(resolution)
        );

        assertTrue(imported);
        assertEquals(BackupDuplicateResolution.OVERWRITE, applied.get());
        assertTrue(preview.duplicates().isEmpty());
    }

    @Test
    void cancellingDuplicatePreviewDoesNotImport() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path backup = encryptedBackup("backup");
        BackupImportPreview preview = new BackupImportPreview(1, 0, List.of());

        boolean imported = BackupRestoreWorkflow.importBackup(
            active,
            backup,
            selectedPreview -> null,
            (title, message) -> fail(message),
            () -> fail("Cancelled import must not report success"),
            selected -> preview,
            (selected, resolution) -> fail("Cancelled import must not modify the log")
        );

        assertFalse(imported);
        assertTrue(preview.duplicates().isEmpty());
    }

    @Test
    void plaintextImportOffersSecureWipeAfterSuccessfulImport() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path plain = Files.writeString(tempDir.resolve("old.txt"), ".LOG\n\n09:00 2026-12-01\nPlain entry\n");
        BackupImportPreview preview = new BackupImportPreview(1, 1, List.of());
        AtomicReference<Path> wiped = new AtomicReference<>();
        List<String> wipePrompts = new ArrayList<>();

        boolean imported = BackupRestoreWorkflow.importPlaintext(
            active,
            plain,
            selectedPreview -> BackupDuplicateResolution.MERGE,
            (title, message) -> fail(message),
            () -> {},
            selected -> preview,
            (selected, resolution) -> assertEquals(BackupDuplicateResolution.MERGE, resolution),
            (title, message) -> {
                wipePrompts.add(message);
                return true;
            },
            wiped::set
        );

        assertTrue(imported);
        assertEquals(plain, wiped.get());
        assertEquals(1, wipePrompts.size());
        assertTrue(wipePrompts.get(0).contains("wipe"));
        assertTrue(preview.duplicates().isEmpty());
    }

    @Test
    void decliningSecureWipeKeepsOriginalPlaintextFile() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path plain = Files.writeString(tempDir.resolve("old.txt"), ".LOG\n\n09:00 2026-12-01\nPlain entry\n");

        boolean imported = BackupRestoreWorkflow.importPlaintext(
            active,
            plain,
            selectedPreview -> BackupDuplicateResolution.MERGE,
            (title, message) -> fail(message),
            () -> {},
            selected -> new BackupImportPreview(1, 1, List.of()),
            (selected, resolution) -> {},
            (title, message) -> false,
            file -> fail("Declined wipe must not delete the file")
        );

        assertTrue(imported);
        assertTrue(Files.exists(plain));
    }

    @Test
    void cancellingPlaintextImportNeverImportsOrPromptsForWipe() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path plain = Files.writeString(tempDir.resolve("old.txt"), ".LOG\n\n09:00 2026-12-01\nPlain entry\n");
        BackupImportPreview preview = new BackupImportPreview(1, 0, List.of());

        boolean imported = BackupRestoreWorkflow.importPlaintext(
            active,
            plain,
            selectedPreview -> null,
            (title, message) -> fail(message),
            () -> fail("Cancelled import must not report success"),
            selected -> preview,
            (selected, resolution) -> fail("Cancelled import must not modify the log"),
            (title, message) -> {
                fail("Cancelled import must not offer secure wipe");
                return false;
            },
            file -> fail("Cancelled import must not wipe the file")
        );

        assertFalse(imported);
        assertTrue(preview.duplicates().isEmpty());
    }

    @Test
    void plaintextImportRejectsEncryptedFileSelection() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path encrypted = encryptedBackup("secret");
        List<String> errors = new ArrayList<>();

        boolean imported = BackupRestoreWorkflow.importPlaintext(
            active,
            encrypted,
            selectedPreview -> fail("Encrypted selection must never reach duplicate resolution"),
            (title, message) -> errors.add(message),
            () -> fail("Rejected selection must not report success"),
            selected -> fail("Rejected selection must not be previewed"),
            (selected, resolution) -> fail("Rejected selection must not be imported"),
            (title, message) -> false,
            file -> fail("Rejected selection must not be wiped")
        );

        assertFalse(imported);
        assertEquals(1, errors.size());
    }

    @Test
    void wipeFailureReportsErrorButImportStillSucceeds() throws Exception {
        Path active = Files.writeString(tempDir.resolve("log.txt"), "current");
        Path plain = Files.writeString(tempDir.resolve("old.txt"), ".LOG\n\n09:00 2026-12-01\nPlain entry\n");
        List<String> errors = new ArrayList<>();

        boolean imported = BackupRestoreWorkflow.importPlaintext(
            active,
            plain,
            selectedPreview -> BackupDuplicateResolution.MERGE,
            (title, message) -> errors.add(title),
            () -> {},
            selected -> new BackupImportPreview(1, 1, List.of()),
            (selected, resolution) -> {},
            (title, message) -> true,
            file -> {
                throw new java.io.IOException("wipe failed");
            }
        );

        assertTrue(imported);
        assertEquals(List.of("Secure Wipe Failed"), errors);
    }

    private Path encryptedBackup(String content) throws Exception {
        Path backup = tempDir.resolve("backup.enc");
        byte[] salt = EncryptionManager.getInstance().generateSalt();
        FileEncryptionManager manager = new FileEncryptionManager(backup, EncryptionManager.getInstance());
        try {
            manager.setEncryption("restore-workflow-test-password".toCharArray(), salt);
            manager.encryptFileFromLines(List.of(".LOG", "", content));
            return backup;
        } finally {
            manager.clearSensitiveData();
            java.util.Arrays.fill(salt, (byte) 0);
        }
    }
}
