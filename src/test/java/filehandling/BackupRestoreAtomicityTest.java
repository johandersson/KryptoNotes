package filehandling;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import encryption.EncryptionManager;
import encryption.FileEncryptionManager;

class BackupRestoreAtomicityTest {
    @TempDir
    Path directory;

    @Test
    void journalInstallFailureRollsBackSnapshotAndJournalTogether() throws Exception {
        Path active = directory.resolve("log.txt");
        Path backup = directory.resolve("backup.enc");
        Path backupJournal = Path.of(backup + ".journal.enc");
        byte[] salt = EncryptionManager.getInstance().generateSalt();
        char[] password = "restore-atomicity-test-password".toCharArray();
        writeEncrypted(active, password, salt, List.of(".LOG", "", "09:00 2026-12-01", "Current"));
        writeEncrypted(backup, password, salt, List.of(".LOG", "", "09:00 2026-12-01", "Backup"));
        writeEncrypted(backupJournal, password, salt, List.of("10:00 2026-12-01", "Journal"));
        byte[] originalSnapshot = Files.readAllBytes(active);

        LogFileHandler handler = new LogFileHandler(active, EncryptionManager.getInstance()) {
            @Override
            void moveReplacing(Path source, Path target) throws IOException {
                if (target.getFileName().toString().endsWith(".journal.enc")) {
                    throw new IOException("simulated journal install failure");
                }
                super.moveReplacing(source, target);
            }
        };
        try {
            handler.setEncryption(password, salt);

            assertThrows(IOException.class, () -> handler.restoreBackup(backup));

            assertArrayEquals(originalSnapshot, Files.readAllBytes(active));
            assertFalse(Files.exists(Path.of(active + ".journal.enc")));
        } finally {
            handler.clearSensitiveData();
            Arrays.fill(password, '\0');
            Arrays.fill(salt, (byte) 0);
            Arrays.fill(originalSnapshot, (byte) 0);
        }
    }

    private static void writeEncrypted(
            Path path, char[] password, byte[] salt, List<String> lines) throws Exception {
        FileEncryptionManager manager = new FileEncryptionManager(path, EncryptionManager.getInstance());
        try {
            manager.setEncryption(password, salt);
            manager.encryptFileFromLines(lines);
        } finally {
            manager.clearSensitiveData();
        }
    }
}
