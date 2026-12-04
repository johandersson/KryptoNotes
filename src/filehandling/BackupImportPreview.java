package filehandling;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class BackupImportPreview {
    private final int backupEntryCount;
    private final int newEntryCount;
    private List<Duplicate> duplicates;

    public BackupImportPreview(int backupEntryCount, int newEntryCount, List<Duplicate> duplicates) {
        this.backupEntryCount = backupEntryCount;
        this.newEntryCount = newEntryCount;
        this.duplicates = new ArrayList<>(duplicates);
    }

    public int backupEntryCount() {
        return backupEntryCount;
    }

    public int newEntryCount() {
        return newEntryCount;
    }

    public List<Duplicate> duplicates() {
        return Collections.unmodifiableList(duplicates);
    }

    public void clearSensitiveData() {
        for (Duplicate duplicate : duplicates) {
            duplicate.clearSensitiveData();
        }
        duplicates = List.of();
    }

    public static final class Duplicate {
        private char[] timestamp;
        private char[] currentContent;
        private char[] backupContent;

        public Duplicate(String timestamp, String currentContent, String backupContent) {
            this.timestamp = chars(timestamp);
            this.currentContent = chars(currentContent);
            this.backupContent = chars(backupContent);
        }

        public String timestamp() {
            return new String(timestamp);
        }

        public String currentContent() {
            return new String(currentContent);
        }

        public String backupContent() {
            return new String(backupContent);
        }

        private void clearSensitiveData() {
            Arrays.fill(timestamp, '\0');
            Arrays.fill(currentContent, '\0');
            Arrays.fill(backupContent, '\0');
            timestamp = new char[0];
            currentContent = new char[0];
            backupContent = new char[0];
        }

        private static char[] chars(String value) {
            return value == null ? new char[0] : value.toCharArray();
        }
    }
}
