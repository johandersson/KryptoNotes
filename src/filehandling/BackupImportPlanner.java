package filehandling;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BackupImportPlanner {
    private static final int PREVIEW_LIMIT = 240;

    private BackupImportPlanner() {}

    static BackupImportPreview preview(List<String> currentLines, List<String> backupLines) {
        List<List<String>> currentEntries = LogParser.parseAllEntries(currentLines);
        List<List<String>> backupEntries = LogParser.parseAllEntries(backupLines);
        Map<String, List<List<String>>> currentByTimestamp = entriesByTimestamp(currentEntries);
        Map<String, List<List<String>>> backupByTimestamp = entriesByTimestamp(backupEntries);
        List<BackupImportPreview.Duplicate> duplicates = new ArrayList<>();
        int newEntryCount = 0;

        for (Map.Entry<String, List<List<String>>> backupGroup : backupByTimestamp.entrySet()) {
            List<List<String>> currentGroup = currentByTimestamp.get(backupGroup.getKey());
            if (currentGroup == null) {
                newEntryCount += backupGroup.getValue().size();
                continue;
            }
            duplicates.add(new BackupImportPreview.Duplicate(
                backupGroup.getKey(),
                previewContent(currentGroup),
                previewContent(backupGroup.getValue())
            ));
        }

        return new BackupImportPreview(backupEntries.size(), newEntryCount, duplicates);
    }

    static List<String> merge(
            List<String> currentLines,
            List<String> backupLines,
            BackupDuplicateResolution resolution) {
        if (resolution == null) {
            throw new IllegalArgumentException("Duplicate resolution is required");
        }

        List<List<String>> currentEntries = LogParser.parseAllEntries(currentLines);
        List<List<String>> backupEntries = LogParser.parseAllEntries(backupLines);
        List<List<String>> importedEntries = new ArrayList<>();

        if (resolution == BackupDuplicateResolution.OVERWRITE) {
            Set<String> backupTimestamps = new LinkedHashSet<>();
            for (List<String> entry : backupEntries) {
                String timestamp = timestamp(entry);
                if (timestamp != null) {
                    backupTimestamps.add(timestamp);
                }
            }
            for (List<String> entry : currentEntries) {
                String timestamp = timestamp(entry);
                if (timestamp == null || !backupTimestamps.contains(timestamp)) {
                    importedEntries.add(entry);
                }
            }
        } else {
            importedEntries.addAll(currentEntries);
        }
        importedEntries.addAll(backupEntries);
        return flatten(importedEntries);
    }

    private static Map<String, List<List<String>>> entriesByTimestamp(List<List<String>> entries) {
        Map<String, List<List<String>>> grouped = new LinkedHashMap<>();
        for (List<String> entry : entries) {
            String timestamp = timestamp(entry);
            if (timestamp != null) {
                grouped.computeIfAbsent(timestamp, ignored -> new ArrayList<>()).add(entry);
            }
        }
        return grouped;
    }

    private static String timestamp(List<String> entry) {
        if (entry == null || entry.isEmpty() || !LogParser.isTimestampLine(entry.get(0))) {
            return null;
        }
        return entry.get(0).trim().replaceAll(" \\(\\d+\\)$", "");
    }

    private static String previewContent(List<List<String>> entries) {
        StringBuilder preview = new StringBuilder();
        for (List<String> entry : entries) {
            if (preview.length() > 0) {
                preview.append(" | ");
            }
            for (int i = 1; i < entry.size(); i++) {
                if (i > 1) {
                    preview.append(' ');
                }
                preview.append(entry.get(i).trim());
            }
        }
        String value = preview.toString().trim();
        if (value.length() <= PREVIEW_LIMIT) {
            return value;
        }
        return value.substring(0, PREVIEW_LIMIT - 3) + "...";
    }

    private static List<String> flatten(List<List<String>> entries) {
        List<String> lines = new ArrayList<>();
        for (List<String> entry : entries) {
            LogFileFormat.ensureEntrySeparator(lines);
            lines.addAll(entry);
        }
        return lines;
    }
}
