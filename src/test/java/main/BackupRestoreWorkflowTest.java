package main;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Properties;

import javax.swing.DefaultListModel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import encryption.EncryptionDetector;
import encryption.EncryptionException;
import encryption.EncryptionManager;
import encryption.FileEncryptionManager;
import filehandling.BackupDuplicateResolution;
import filehandling.BackupImportPreview;
import filehandling.LogFileHandler;
import filehandling.LogParser;

class BackupRestoreWorkflowTest {
    private static final String TIMESTAMP = "12:34 2026-09-11";
    private static final List<String> CONTENT = List.of(TIMESTAMP, "Recovered entry");

    enum BackupType { AUTOMATIC, MANUAL_COPY }

    @TempDir
    Path tempDir;

    private String originalHome;
    private Path logPath;
    private Path backupDir;
    private byte[] salt;
    private final char[] password = "backup-restore-test-password".toCharArray();

    @BeforeEach
    void setUp() throws Exception {
        originalHome = System.getProperty("user.home");
        Path sourceHome = Files.createDirectory(tempDir.resolve("source-home"));
        System.setProperty("user.home", sourceHome.toString());
        logPath = sourceHome.resolve("log.txt");
        backupDir = Files.createDirectory(tempDir.resolve("backups"));
        salt = EncryptionManager.getInstance().generateSalt();

        FileEncryptionManager writer = new FileEncryptionManager(logPath, EncryptionManager.getInstance());
        try {
            writer.setEncryption(password, salt);
            writer.encryptFileFromLines(List.of(".LOG", "", TIMESTAMP, "Recovered entry"));
        } finally {
            writer.clearSensitiveData();
        }
    }

    @AfterEach
    void tearDown() {
        if (originalHome == null) {
            System.clearProperty("user.home");
        } else {
            System.setProperty("user.home", originalHome);
        }
        Arrays.fill(password, '\0');
        if (salt != null) {
            Arrays.fill(salt, (byte) 0);
        }
    }

    @ParameterizedTest
    @EnumSource(BackupType.class)
    void renamedBackupLoadsWithCorrectPasswordAndMatchingSalt(BackupType type) throws Exception {
        Path restoredPath = restoreAsHomeLog(createBackup(type));
        assertTrue(EncryptionDetector.isFileEncrypted(restoredPath));
        assertArrayEquals(salt, EncryptionDetector.extractSaltFromHeader(restoredPath));

        LogFileHandler restored = new LogFileHandler(restoredPath, EncryptionManager.getInstance());
        try {
            restored.setEncryption(password, salt);
            assertRecoveredEntry(restored);
        } finally {
            restored.clearSensitiveData();
        }
    }

    @ParameterizedTest
    @EnumSource(BackupType.class)
    void correctPasswordOpensBackupEvenWhenSettingsSaltDiffersFromHeader(BackupType type) throws Exception {
        Path restoredPath = restoreAsHomeLog(createBackup(type));
        byte[] differentSalt = salt.clone();
        differentSalt[0] ^= 1;
        Properties currentSettings = new Properties();
        currentSettings.setProperty("salt", Base64.getEncoder().encodeToString(differentSalt));

        LogFileHandler restored = new LogFileHandler(restoredPath, EncryptionManager.getInstance());
        try {
            restored.setEncryption(password, Base64.getDecoder().decode(currentSettings.getProperty("salt")));
            assertRecoveredEntry(restored);
            assertArrayEquals(salt, restored.getSalt());
        } finally {
            restored.clearSensitiveData();
            Arrays.fill(differentSalt, (byte) 0);
        }
    }

    @ParameterizedTest
    @EnumSource(BackupType.class)
    void backupCanRecoverSaltWithoutSettings(BackupType type) throws Exception {
        Path restoredPath = restoreAsHomeLog(createBackup(type));
        byte[] beforeUnlock = Files.readAllBytes(restoredPath);
        LogFileHandler restored = new LogFileHandler(restoredPath, EncryptionManager.getInstance());
        try {
            restored.setEncryption(password, null);
            assertRecoveredEntry(restored);
            assertArrayEquals(salt, restored.getSalt());
            assertArrayEquals(beforeUnlock, Files.readAllBytes(restoredPath));
        } finally {
            restored.clearSensitiveData();
        }
    }

    @org.junit.jupiter.api.Test
    void settingsRestoreReplacesActiveSnapshotAndDiscardsItsJournal() throws Exception {
        Path backup = backupDir.resolve("restore-source.enc");
        FileEncryptionManager backupWriter = new FileEncryptionManager(backup, EncryptionManager.getInstance());
        try {
            backupWriter.setEncryption(password, salt);
            backupWriter.encryptFileFromLines(List.of(".LOG", "", "09:10 2026-09-12", "Restored entry"));
        } finally {
            backupWriter.clearSensitiveData();
        }

        Path journal = logPath.resolveSibling(logPath.getFileName().toString() + ".journal.enc");
        Files.writeString(journal, "stale journal");
        LogFileHandler handler = new LogFileHandler(logPath, EncryptionManager.getInstance());
        handler.restoreBackup(backup);
        assertFalse(Files.exists(journal));

        try {
            handler.setEncryption(password, salt);
            assertEquals(List.of("09:10 2026-09-12", "Restored entry"), handler.getLines());
        } finally {
            handler.clearSensitiveData();
        }
    }

    @org.junit.jupiter.api.Test
    void automaticBackupRestoreIncludesEntriesStoredInJournal() throws Exception {
        FileEncryptionManager snapshotWriter = new FileEncryptionManager(logPath, EncryptionManager.getInstance());
        try {
            snapshotWriter.setEncryption(password, salt);
            snapshotWriter.encryptFileFromLines(List.of(".LOG", ""));
        } finally {
            snapshotWriter.clearSensitiveData();
        }

        LogFileHandler handler = new LogFileHandler(logPath, EncryptionManager.getInstance());
        Properties settings = new Properties();
        settings.setProperty("autoBackupEnabled", "true");
        settings.setProperty("backupDirectory", backupDir.toString());
        BackupManager manager = new BackupManager(settings);
        try {
            handler.setEncryption(password, salt);
            handler.saveText("Recovered journal entry", new DefaultListModel<>());
            manager.deriveAndSetHmacKey(password, salt);
            manager.performAutomaticBackup();

            Path backup;
            try (var files = Files.list(backupDir)) {
                backup = files
                    .filter(path -> path.getFileName().toString().endsWith(".enc"))
                    .filter(path -> !path.getFileName().toString().endsWith(".journal.enc"))
                    .findFirst()
                    .orElseThrow();
            }
            assertTrue(Files.exists(Path.of(backup + ".journal.enc")));

            handler.restoreBackup(backup);

            assertTrue(handler.getLines().contains("Recovered journal entry"));
        } finally {
            manager.clearInMemoryHmacKey();
            handler.clearSensitiveData();
        }
    }

    @org.junit.jupiter.api.Test
    void encryptedBackupImportOverwritesDuplicateTimestampsAndKeepsUniqueEntries() throws Exception {
        Path backup = createImportBackup();
        LogFileHandler handler = new LogFileHandler(logPath, EncryptionManager.getInstance());
        try {
            handler.setEncryption(password, salt);
            BackupImportPreview preview = handler.previewBackupImport(backup);
            assertEquals(1, preview.duplicates().size());
            assertEquals(TIMESTAMP, preview.duplicates().get(0).timestamp());
            assertEquals(1, preview.newEntryCount());

            handler.importBackup(backup, BackupDuplicateResolution.OVERWRITE);

            List<String> lines = handler.getLines();
            assertFalse(lines.contains("Recovered entry"));
            assertTrue(lines.contains("Backup replacement"));
            assertTrue(lines.contains("Backup only"));
        } finally {
            handler.clearSensitiveData();
        }
    }

    @org.junit.jupiter.api.Test
    void encryptedBackupImportMergesDuplicateTimestamps() throws Exception {
        Path backup = createImportBackup();
        LogFileHandler handler = new LogFileHandler(logPath, EncryptionManager.getInstance());
        try {
            handler.setEncryption(password, salt);
            handler.importBackup(backup, BackupDuplicateResolution.MERGE);

            List<String> lines = handler.getLines();
            assertTrue(lines.contains("Recovered entry"));
            assertTrue(lines.contains("Backup replacement"));
            assertTrue(lines.contains("Backup only"));
            assertEquals(3, LogParser.parseAllEntries(lines).size());
        } finally {
            handler.clearSensitiveData();
        }
    }

    @ParameterizedTest
    @EnumSource(BackupType.class)
    void renamedBackupStillRejectsWrongPassword(BackupType type) throws Exception {
        Path restoredPath = restoreAsHomeLog(createBackup(type));
        char[] wrongPassword = "wrong-backup-test-password".toCharArray();
        LogFileHandler restored = new LogFileHandler(restoredPath, EncryptionManager.getInstance());
        try {
            restored.setEncryption(wrongPassword, salt);
            assertThrows(EncryptionException.class,
                () -> restored.loadLogEntries(new DefaultListModel<>()));
            SwingUtilities.invokeAndWait(() -> {});
        } finally {
            restored.clearSensitiveData();
            Arrays.fill(wrongPassword, '\0');
        }
    }

    private Path createBackup(BackupType type) throws Exception {
        byte[] original = Files.readAllBytes(logPath);
        Path backup;
        if (type == BackupType.AUTOMATIC) {
            Properties settings = new Properties();
            settings.setProperty("autoBackupEnabled", "true");
            settings.setProperty("backupDirectory", backupDir.toString());
            BackupManager manager = new BackupManager(settings);
            try {
                manager.deriveAndSetHmacKey(password, salt);
                manager.performAutomaticBackup();
                try (var files = Files.list(backupDir)) {
                    backup = files.filter(path -> path.getFileName().toString().endsWith(".enc"))
                        .findFirst().orElseThrow();
                }
            } finally {
                manager.clearInMemoryHmacKey();
            }
            assertEquals(original.length + 32L, Files.size(backup));
        } else {
            // Mock only SettingsPanel's chooser/background task; its manual backup is a raw copy.
            backup = backupDir.resolve("kryptonotes-backup-manual.enc");
            Files.copy(logPath, backup);
            assertArrayEquals(original, Files.readAllBytes(backup));
        }
        assertArrayEquals(original, Arrays.copyOf(Files.readAllBytes(backup), original.length));
        return backup;
    }

    private Path createImportBackup() throws Exception {
        Path backup = backupDir.resolve("import-source.enc");
        FileEncryptionManager writer = new FileEncryptionManager(backup, EncryptionManager.getInstance());
        try {
            writer.setEncryption(password, salt);
            writer.encryptFileFromLines(List.of(
                ".LOG", "",
                TIMESTAMP, "Backup replacement", "",
                "13:00 2026-09-11", "Backup only"
            ));
            return backup;
        } finally {
            writer.clearSensitiveData();
        }
    }

    private Path restoreAsHomeLog(Path backup) throws Exception {
        Path restoredHome = Files.createDirectory(tempDir.resolve("restored-home"));
        Path restoredPath = restoredHome.resolve("log.txt");
        Files.copy(backup, restoredPath, StandardCopyOption.REPLACE_EXISTING);
        System.setProperty("user.home", restoredHome.toString());
        return restoredPath;
    }

    private void assertRecoveredEntry(LogFileHandler restored) throws Exception {
        DefaultListModel<String> model = new DefaultListModel<>();
        restored.loadLogEntries(model);
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals(List.of(TIMESTAMP), java.util.Collections.list(model.elements()));
        assertEquals(CONTENT, restored.getLines());
    }
}
