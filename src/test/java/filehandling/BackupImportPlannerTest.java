package filehandling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class BackupImportPlannerTest {
    private static final List<String> CURRENT = List.of(
        "09:00 2026-12-01", "Current duplicate", "",
        "10:00 2026-12-01", "Current only"
    );
    private static final List<String> BACKUP = List.of(
        "09:00 2026-12-01", "Backup duplicate", "",
        "11:00 2026-12-01", "Backup only"
    );

    @Test
    void previewListsTimestampDuplicatesAndUniqueBackupEntries() {
        BackupImportPreview preview = BackupImportPlanner.preview(CURRENT, BACKUP);

        assertEquals(2, preview.backupEntryCount());
        assertEquals(1, preview.newEntryCount());
        assertEquals(1, preview.duplicates().size());
        assertEquals("09:00 2026-12-01", preview.duplicates().get(0).timestamp());
        assertTrue(preview.duplicates().get(0).currentContent().contains("Current duplicate"));
        assertTrue(preview.duplicates().get(0).backupContent().contains("Backup duplicate"));
    }

    @Test
    void overwriteReplacesCurrentTimestampDuplicatesAndPreservesUniqueEntries() {
        List<String> imported = BackupImportPlanner.merge(
            CURRENT, BACKUP, BackupDuplicateResolution.OVERWRITE);
        List<List<String>> entries = LogParser.parseAllEntries(imported);

        assertEquals(3, entries.size());
        assertFalse(flatten(entries).contains("Current duplicate"));
        assertTrue(flatten(entries).contains("Backup duplicate"));
        assertTrue(flatten(entries).contains("Current only"));
        assertTrue(flatten(entries).contains("Backup only"));
    }

    @Test
    void mergeKeepsBothTimestampDuplicatesAndAllUniqueEntries() {
        List<String> imported = BackupImportPlanner.merge(
            CURRENT, BACKUP, BackupDuplicateResolution.MERGE);
        List<List<String>> entries = LogParser.parseAllEntries(imported);

        assertEquals(4, entries.size());
        assertTrue(flatten(entries).contains("Current duplicate"));
        assertTrue(flatten(entries).contains("Backup duplicate"));
        assertTrue(flatten(entries).contains("Current only"));
        assertTrue(flatten(entries).contains("Backup only"));
    }

    @Test
    void clearingPreviewDropsDuplicatePlaintextAndTimestamp() {
        BackupImportPreview preview = BackupImportPlanner.preview(CURRENT, BACKUP);

        preview.clearSensitiveData();

        assertTrue(preview.duplicates().isEmpty());
    }

    private static List<String> flatten(List<List<String>> entries) {
        return entries.stream().flatMap(List::stream).toList();
    }
}
