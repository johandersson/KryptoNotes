package gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import javax.swing.DefaultListModel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import encryption.EncryptionManager;
import filehandling.BackupDuplicateResolution;
import filehandling.LogFileHandler;
import main.BackupManager;

class BackupRestoreGuiJourneyTest {
    private static final List<String> NOTES = List.of(
        "First isolated note",
        "Second isolated note\nwith another line",
        "Third isolated note"
    );

    @TempDir
    Path tempDir;

    private final char[] password = "isolated-gui-backup-test-password".toCharArray();
    private String originalHome;
    private LogFileHandler logFileHandler;
    private BackupManager backupManager;
    private DefaultListModel<String> listModel;
    private Path isolatedHome;
    private Path logPath;

    @BeforeEach
    void setUp() throws Exception {
        originalHome = System.getProperty("user.home");
        isolatedHome = Files.createDirectory(tempDir.resolve("isolated-home"));
        System.setProperty("user.home", isolatedHome.toString());

        logPath = isolatedHome.resolve("log.txt");
        Path backupDirectory = Files.createDirectory(isolatedHome.resolve("backups"));
        Properties settings = new Properties();
        settings.setProperty("autoBackupEnabled", "true");
        settings.setProperty("backupDirectory", backupDirectory.toString());

        backupManager = new BackupManager(settings);
        logFileHandler = new LogFileHandler(logPath, EncryptionManager.getInstance());
        logFileHandler.setBackupManager(backupManager);
        listModel = new DefaultListModel<>();
        logFileHandler.enableEncryption(password);
        byte[] salt = logFileHandler.getSalt();
        try {
            backupManager.deriveAndSetHmacKey(password, salt);
        } finally {
            Arrays.fill(salt, (byte) 0);
        }
    }

    @AfterEach
    void tearDown() {
        if (logFileHandler != null) {
            logFileHandler.clearSensitiveData();
        }
        if (backupManager != null) {
            backupManager.clearInMemoryHmacKey();
        }
        Arrays.fill(password, '\0');
        if (originalHome == null) {
            System.clearProperty("user.home");
        } else {
            System.setProperty("user.home", originalHome);
        }
    }

    @Test
    void createsNotesBacksThemUpAndRestoresThemTwiceInIsolatedHome() throws Exception {
        assertTrue(logPath.startsWith(isolatedHome));
        assertTrue(Files.exists(logPath));

        for (String note : NOTES) {
            logFileHandler.saveText(note, listModel);
        }
        flushEdt();
        assertEquals(NOTES.size(), listModel.size());

        backupManager.performAutomaticBackup();
        Path backup = findBackup();
        assertTrue(backup.startsWith(isolatedHome));
        assertTrue(Files.exists(Path.of(backup + ".journal.enc")));

        logFileHandler.saveText("Note created after the backup", listModel);
        flushEdt();
        String postBackupEntry = java.util.Collections.list(listModel.elements()).stream()
            .filter(timestamp -> logFileHandler.loadEntry(timestamp).contains("Note created after the backup"))
            .findFirst()
            .orElseThrow();
        logFileHandler.changeTimestamp(postBackupEntry, "23:59 1999-12-31", listModel);
        flushEdt();
        assertTrue(logFileHandler.getLines().contains("Note created after the backup"));

        importThroughGuiWorkflow(backup);
        assertImportedNotes();

        importThroughGuiWorkflow(backup);
        assertImportedNotes();
    }

    private void importThroughGuiWorkflow(Path backup) {
        int[] previews = {0};
        boolean imported = BackupRestoreWorkflow.importBackup(
            logPath,
            backup,
            preview -> {
                previews[0]++;
                assertFalse(preview.duplicates().isEmpty());
                return BackupDuplicateResolution.OVERWRITE;
            },
            (title, message) -> {
                throw new AssertionError(title + ": " + message);
            },
            () -> {},
            logFileHandler::previewBackupImport,
            logFileHandler::importBackup
        );

        assertTrue(imported);
        assertEquals(1, previews[0]);
    }

    private void assertImportedNotes() throws Exception {
        listModel.clear();
        logFileHandler.loadLogEntries(listModel);
        flushEdt();

        List<String> restoredLines = logFileHandler.getLines();
        assertEquals(NOTES.size() + 1, listModel.size());
        for (String note : NOTES) {
            for (String line : note.split("\\R")) {
                assertTrue(restoredLines.contains(line), line);
            }
        }
        assertTrue(restoredLines.contains("Note created after the backup"));
    }

    private Path findBackup() throws Exception {
        try (var files = Files.list(isolatedHome.resolve("backups"))) {
            return files
                .filter(path -> path.getFileName().toString().endsWith(".enc"))
                .filter(path -> !path.getFileName().toString().endsWith(".journal.enc"))
                .findFirst()
                .orElseThrow();
        }
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {});
    }
}
