package filehandling;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import encryption.EncryptionDetector;
import encryption.EncryptionManager;
import encryption.FileEncryptionManager;

class PlaintextLogImportTest {
    private static final String DUPLICATE_TIMESTAMP = "12:00 2026-01-01";

    @TempDir
    Path tempDir;

    private Path logPath;
    private LogFileHandler handler;
    private byte[] salt;
    private final char[] password = "plaintext-import-test-password".toCharArray();

    @BeforeEach
    void setUp() throws Exception {
        logPath = tempDir.resolve("log.txt");
        salt = EncryptionManager.getInstance().generateSalt();
        FileEncryptionManager writer = new FileEncryptionManager(logPath, EncryptionManager.getInstance());
        try {
            writer.setEncryption(password, salt);
            writer.encryptFileFromLines(List.of(".LOG", "", DUPLICATE_TIMESTAMP, "Current entry"));
        } finally {
            writer.clearSensitiveData();
        }
        handler = new LogFileHandler(logPath, EncryptionManager.getInstance());
        handler.setEncryption(password, salt);
    }

    @AfterEach
    void tearDown() {
        handler.clearSensitiveData();
        Arrays.fill(password, '\0');
        if (salt != null) {
            Arrays.fill(salt, (byte) 0);
        }
    }

    @Test
    void previewDetectsDuplicateAndNewPlaintextEntries() throws Exception {
        Path plain = plaintextLog("plain.txt",
            ".LOG", "", DUPLICATE_TIMESTAMP, "Plain duplicate", "", "13:00 2026-01-02", "Plain new entry");

        BackupImportPreview preview = handler.previewPlaintextImport(plain);
        try {
            assertEquals(2, preview.backupEntryCount());
            assertEquals(1, preview.newEntryCount());
            assertEquals(1, preview.duplicates().size());
            assertEquals(DUPLICATE_TIMESTAMP, preview.duplicates().get(0).timestamp());
            assertEquals("Current entry", preview.duplicates().get(0).currentContent());
            assertEquals("Plain duplicate", preview.duplicates().get(0).backupContent());
        } finally {
            preview.clearSensitiveData();
        }
    }

    @Test
    void mergeImportKeepsBothVersionsAndStoresThemEncrypted() throws Exception {
        Path plain = plaintextLog("plain.txt",
            ".LOG", "", DUPLICATE_TIMESTAMP, "Plain duplicate", "", "13:00 2026-01-02", "Plain new entry");

        handler.importPlaintextLog(plain, BackupDuplicateResolution.MERGE);

        List<String> lines = handler.getLines();
        assertTrue(lines.contains("Current entry"));
        assertTrue(lines.contains("Plain duplicate"));
        assertTrue(lines.contains("Plain new entry"));

        assertTrue(EncryptionDetector.isFileEncrypted(logPath));
        String rawLog = new String(Files.readAllBytes(logPath), StandardCharsets.ISO_8859_1);
        assertFalse(rawLog.contains("Plain new entry"), "imported text must not be stored as plaintext");
        assertTrue(Files.readString(plain, StandardCharsets.UTF_8).contains("Plain new entry"),
            "import must not modify the source file");
    }

    @Test
    void overwriteImportReplacesDuplicateTimestampEntries() throws Exception {
        Path plain = plaintextLog("plain.txt", ".LOG", "", DUPLICATE_TIMESTAMP, "Plain duplicate");

        handler.importPlaintextLog(plain, BackupDuplicateResolution.OVERWRITE);

        List<String> lines = handler.getLines();
        assertFalse(lines.contains("Current entry"));
        assertTrue(lines.contains("Plain duplicate"));
    }

    @Test
    void rejectsEncryptedFileAsPlaintextImport() throws Exception {
        Path encrypted = tempDir.resolve("other.enc");
        FileEncryptionManager writer = new FileEncryptionManager(encrypted, EncryptionManager.getInstance());
        try {
            writer.setEncryption(password, salt);
            writer.encryptFileFromLines(List.of(".LOG", "", "14:00 2026-01-03", "Secret"));
        } finally {
            writer.clearSensitiveData();
        }

        assertThrows(java.io.IOException.class, () -> handler.previewPlaintextImport(encrypted));
        assertThrows(java.io.IOException.class,
            () -> handler.importPlaintextLog(encrypted, BackupDuplicateResolution.MERGE));
        assertTrue(handler.getLines().contains("Current entry"), "rejected import must not change the log");
    }

    @Test
    void rejectsFileWithoutAnyLogEntries() throws Exception {
        Path notALog = plaintextLog("notes.txt", "just some notes", "with no timestamps at all");

        assertThrows(java.io.IOException.class, () -> handler.previewPlaintextImport(notALog));
        assertThrows(java.io.IOException.class,
            () -> handler.importPlaintextLog(notALog, BackupDuplicateResolution.MERGE));
    }

    private Path plaintextLog(String name, String... lines) throws Exception {
        return Files.write(tempDir.resolve(name), List.of(lines), StandardCharsets.UTF_8);
    }
}
