/*
 * Copyright (C) 2026 Johan Andersson
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package filehandling;

import gui.InputLimits;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

import encryption.FileEncryptionManager;
import main.BackupManager;

/**
 * Handles CRUD operations for log entries.
 * Extracted from LogFileHandler to separate entry editing logic.
 */
public class EntryEditor {
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("HH:mm yyyy-MM-dd", Locale.ROOT);
    
    private final Path filePath;
    private final FileEncryptionManager encryptionManager;
    private final FileCache cache;
    private final EncryptedIncrementalJournal incrementalJournal;
    private final ReentrantLock mutationLock;
    private BackupManager backupManager;
    
    public EntryEditor(Path filePath, FileEncryptionManager encryptionManager, FileCache cache) {
        this.filePath = filePath;
        this.encryptionManager = encryptionManager;
        this.cache = cache;
        this.incrementalJournal = new EncryptedIncrementalJournal(filePath, encryptionManager);
        this.mutationLock = FileMutationCoordinator.lockFor(filePath);
    }
    
    public void setBackupManager(BackupManager backupManager) {
        this.backupManager = backupManager;
    }
    
    /**
     * Saves a new log entry with timestamp.
     */
    public void saveEntry(String text, String uniqueTimeStamp, boolean encrypted) throws Exception {
        if (text == null || text.isBlank()) return;
        mutationLock.lock();
        try {
            String ls = System.lineSeparator();
            String entry = LogFileFormat.createEntry(uniqueTimeStamp, text);

            if (encrypted) {
                long generation = cache.generation();
                List<String> cachedLines = getEncryptedWorkingLines();
                List<String> entryLines = Arrays.asList(entry.split("\r?\n", -1));
                LogFileFormat.ensureEntrySeparator(cachedLines);
                cachedLines.addAll(entryLines);
                List<String> normalized = LogFileFormat.normalizeSpacing(cachedLines);
                incrementalJournal.appendEntryLines(entryLines);
                cache.updateCachedLinesIfCurrent(normalized, generation);
            } else {
                List<String> contentLines = Arrays.asList(text.split("\r?\n", -1));
                while (!contentLines.isEmpty() && contentLines.get(contentLines.size() - 1).isBlank()) {
                    contentLines = contentLines.subList(0, contentLines.size() - 1);
                }
                String normalizedContent = String.join(LogFileFormat.LINE_SEPARATOR, contentLines);
                String entryToAppend = LogFileFormat.createEntry(uniqueTimeStamp, normalizedContent);

                if (Files.exists(filePath)) {
                    if (backupManager != null) {
                        backupManager.createNumberedBackup();
                    }
                    String separatorPrefix = missingEntrySeparatorSuffix(filePath);
                    byte[] data = (separatorPrefix + entryToAppend).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    java.nio.file.Files.write(filePath, data, java.nio.file.StandardOpenOption.APPEND);
                    try {
                        encryption.CryptoUtils.setOwnerOnlyPermissions(filePath);
                    } catch (Exception ignored) {}
                } else {
                    String contentWithHeader = ".LOG" + ls + ls + entryToAppend;
                    java.nio.file.Files.write(filePath, contentWithHeader.getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE);
                    try {
                        encryption.CryptoUtils.setOwnerOnlyPermissions(filePath);
                    } catch (Exception ignored) {}
                }
            }
        } finally {
            mutationLock.unlock();
        }
    }
    
    /**
     * Returns the line separators that must be written before appending a new entry so
     * the appended timestamp line is preceded by a blank line (an entry boundary).
     * Returns an empty string for empty files or files already ending with a blank line.
     */
    private String missingEntrySeparatorSuffix(Path path) {
        String ls = System.lineSeparator();
        try {
            long size = Files.size(path);
            if (size == 0L) return "";
            int tailLength = (int) Math.min(size, 64L);
            byte[] tail = new byte[tailLength];
            try (var channel = java.nio.channels.FileChannel.open(path, java.nio.file.StandardOpenOption.READ)) {
                channel.position(size - tailLength);
                java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(tail);
                while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                    // keep reading until the tail is filled or EOF
                }
            }
            // ISO-8859-1 is byte-preserving, which is enough to inspect line breaks
            String text = new String(tail, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (text.isBlank()) return "";
            if (text.matches("(?s).*\\R[ \\t]*\\R[ \\t]*")) return "";
            if (text.matches("(?s).*\\R[ \\t]*")) return ls;
            return ls + ls;
        } catch (Exception e) {
            // If the tail cannot be inspected, prefer a safe separator over merged entries
            return ls;
        }
    }

    /**
     * Updates an existing log entry by occurrence index.
     * @param timeStamp the raw timestamp (without display suffix)
     * @param occurrence which occurrence to update (0 = first, 1 = second, etc.)
     * @param newText the new content
     * @param lines all lines in the file
     */
    public List<String> updateEntry(String timeStamp, int occurrence, String newText, List<String> lines) {
        if (newText == null || newText.isBlank()) return lines;

        // Enforce maximum entry length on updates as well (avoid reassigning parameter)
        String updatedText = newText;
        try {
            if (updatedText.length() > InputLimits.ENTRY_MAX_CHARS) {
                updatedText = updatedText.substring(0, InputLimits.ENTRY_MAX_CHARS);
                if (!updatedText.endsWith(System.lineSeparator())) updatedText = updatedText.concat(System.lineSeparator());
                updatedText = updatedText.concat("[TRUNCATED]").concat(System.lineSeparator());
            }
        } catch (Exception ignore) {
        }
        
        String rawTs = normalizeTimestampForMatching(timeStamp);
        List<String> updatedLines = new ArrayList<>();
        boolean inTargetEntry = false;
        int currentOccurrence = 0;
        boolean previousLineBlank = false;
        boolean hasSeenEntryTimestamp = false;

        for (String line : lines) {
            // Normalize file line timestamps for robust matching with display timestamps.
            String normalizedLineTs = normalizeTimestampForMatching(line);
            boolean timestampBoundary = isTimestampLine(line) && (!hasSeenEntryTimestamp || previousLineBlank);
            if (timestampBoundary && normalizedLineTs.equals(rawTs)) {
                // Found a matching timestamp
                if (currentOccurrence == occurrence) {
                    inTargetEntry = true;
                    updatedLines.add(line); // keep the timestamp line
                    updatedLines.addAll(Arrays.asList(updatedText.split("\r?\n", -1)));
                    currentOccurrence++;
                    hasSeenEntryTimestamp = true;
                    previousLineBlank = line.isBlank();
                    continue;
                }
                currentOccurrence++;
                hasSeenEntryTimestamp = true;
            }

            if (inTargetEntry) {
                // stop skipping when we hit the next timestamp line
                if (timestampBoundary) {
                    // Keep exactly one blank line so the next timestamp stays an entry boundary
                    LogFileFormat.ensureEntrySeparator(updatedLines);
                    inTargetEntry = false;
                    updatedLines.add(line); // add the next timestamp line
                    hasSeenEntryTimestamp = true;
                }
                // skip old body lines
            } else {
                updatedLines.add(line);
            }
            if (timestampBoundary) {
                hasSeenEntryTimestamp = true;
            }
            previousLineBlank = line.isBlank();
        }

        return updatedLines;
    }

    private String normalizeTimestampForMatching(String ts) {
        if (ts == null) {
            return "";
        }

        String normalized = ts.trim();
        normalized = normalized.replaceAll("^\\d+\\|(\\d{2}:\\d{2} \\d{4}-\\d{2}-\\d{2})(.*)$", "$1$2");
        normalized = normalized.replaceAll(" \\(\\d+\\)$", "");
        return normalized;
    }

    private boolean isTimestampLine(String line) {
        String normalized = normalizeTimestampForMatching(line);
        return utils.DateHandler.isTimestamp(normalized);
    }
    
    /**
     * Updates an existing log entry (legacy - updates first occurrence).
     */
    public List<String> updateEntry(String timeStamp, String newText, List<String> lines) {
        return updateEntry(timeStamp, 0, newText, lines);
    }
    
    /**
     * Deletes multiple log entries in a single operation.
     * Supports display timestamps with occurrence suffix like "14:30 2026-04-01 (1)".
     */
    public List<String> deleteEntries(List<String> displayTimestamps, List<String> lines) {
        if (displayTimestamps == null || displayTimestamps.isEmpty()) return lines;
        
        // Parse display timestamps to (rawTimestamp -> Set of occurrences to delete)
        Map<String, Set<Integer>> toDelete = new HashMap<>();
        for (String displayTs : displayTimestamps) {
            String trimmed = displayTs.trim();
            String rawTs = trimmed.replaceAll(" \\(\\d+\\)$", "");
            int occurrence = 0;
            var matcher = java.util.regex.Pattern.compile(" \\((\\d+)\\)$").matcher(trimmed);
            if (matcher.find()) {
                occurrence = Integer.parseInt(matcher.group(1));
            }
            toDelete.computeIfAbsent(rawTs, k -> new HashSet<>()).add(occurrence);
        }
        
        // Track current occurrence count per raw timestamp
        Map<String, Integer> occurrenceCount = new HashMap<>();
        
        // Remove matching entries in one pass
        List<String> updatedLines = new ArrayList<>();
        boolean inDeletedEntry = false;
        boolean previousLineBlank = false;
        boolean hasSeenEntryTimestamp = false;
        
        for (String line : lines) {
            String trimmed = line.trim();
            
            // Check if this is a timestamp line
            if (LogParser.isTimestampLine(trimmed) && (!hasSeenEntryTimestamp || previousLineBlank)) {
                hasSeenEntryTimestamp = true;
                // Get raw timestamp (without any old suffix that might exist in file)
                String rawTs = trimmed.replaceAll(" \\(\\d+\\)$", "");
                int currentOccurrence = occurrenceCount.getOrDefault(rawTs, 0);
                occurrenceCount.put(rawTs, currentOccurrence + 1);
                
                // Check if this occurrence should be deleted
                Set<Integer> occurrencesToDelete = toDelete.get(rawTs);
                if (occurrencesToDelete != null && occurrencesToDelete.contains(currentOccurrence)) {
                    inDeletedEntry = true;
                    previousLineBlank = line.isBlank();
                    continue; // Skip this timestamp line
                }
                
                // Not deleting - if we were in a deleted entry, keep exactly one blank
                // line before this timestamp so it remains an entry boundary
                if (inDeletedEntry) {
                    LogFileFormat.ensureEntrySeparator(updatedLines);
                }
                inDeletedEntry = false;
                updatedLines.add(line);
                previousLineBlank = line.isBlank();
                continue;
            }
            
            // Skip lines that are part of a deleted entry
            if (inDeletedEntry) {
                previousLineBlank = line.isBlank();
                continue;
            }
            
            updatedLines.add(line);
            previousLineBlank = line.isBlank();
        }
        
        return updatedLines;
    }
    
    /**
     * Changes a timestamp to a new value.
     */
    public List<String> changeTimestamp(String oldTimestamp, String newTimestamp, List<String> lines) {
        List<String> updatedLines = new ArrayList<>();
        for (String line : lines) {
            if (line.trim().equals(oldTimestamp.trim())) {
                updatedLines.add(newTimestamp);
                continue;
            } else {
                updatedLines.add(line);
            }
        }
        
        return updatedLines;
    }
    
    /**
     * Creates a timestamp for new entries.
     * Note: Duplicate counter is for display only, not stored in file.
     * This maintains Notepad .LOG compatibility.
     */
    public String createUniqueTimestamp(int duplicateCount) {
        // Always return plain timestamp - suffix is for UI display only
        return FORMATTER.format(LocalDateTime.now());
    }

    /**
     * Helper that creates a unique timestamp and writes the entry to disk.
     * Returns the generated unique timestamp or null on failure.
     */
    public String createAndSaveEntry(String text) throws Exception {
        return createAndSaveEntry(text, encryptionManager.isEncrypted());
    }

    String createAndSaveEntry(String text, boolean encrypted) throws Exception {
        return createAndSaveEntry(text, encrypted, cache.securityGeneration());
    }

    String createAndSaveEntry(String text, boolean encrypted, long session) throws Exception {
        if (!cache.isSecurityCurrent(session)) throw new java.util.concurrent.CancellationException();
        if (text == null || text.isBlank()) return null;

        // Enforce maximum entry length to avoid extremely large entries (avoid reassigning parameter)
        String inputText = text;
        try {
            if (inputText.length() > InputLimits.ENTRY_MAX_CHARS) {
                StringBuilder sb = new StringBuilder(inputText.substring(0, InputLimits.ENTRY_MAX_CHARS));
                if (!inputText.endsWith(System.lineSeparator())) sb.append(System.lineSeparator());
                sb.append("[TRUNCATED]").append(System.lineSeparator());
                inputText = sb.toString();
            }
        } catch (Exception ignore) {
        }

        String timeStamp = FORMATTER.format(LocalDateTime.now());
        int count = 0;

        // Determine duplicate count using cache or file read
        if (Files.exists(filePath)) {
            List<String> existingLines = encrypted ? getEncryptedWorkingLines() : Files.readAllLines(filePath);
            if (existingLines != null) {
                count = (int) existingLines.stream().filter(line -> line.trim().startsWith(timeStamp)).count();
            }
        }

        String unique = createUniqueTimestamp(count);
        if (!cache.isSecurityCurrent(session)) throw new java.util.concurrent.CancellationException();
        // Use StringBuilder for string appends if needed in future logic
        saveEntry(inputText, unique, encrypted);
        return unique;
    }

    /**
     * Returns the working line set for encrypted writes.
     * If the cache is empty, it is hydrated from the encrypted file to avoid accidental overwrite.
     */
    private List<String> getEncryptedWorkingLines() throws Exception {
        long generation = cache.generation();
        List<String> cachedLines = cache.getCachedLines();
        if (!cachedLines.isEmpty()) {
            return cachedLines;
        }

        List<String> decryptedLines = incrementalJournal.readMergedLines();
        if (decryptedLines == null) {
            throw new IllegalStateException("Refusing encrypted save: source file is non-empty but decrypted content is empty. This prevents accidental overwrite.");
        }
        if (decryptedLines.isEmpty()) {
            return new ArrayList<>();
        }

        if (!cache.updateCachedLinesIfCurrent(decryptedLines, generation)) {
            throw new java.util.concurrent.CancellationException("Working lines invalidated");
        }
        return new ArrayList<>(decryptedLines);
    }

    public List<String> getMergedEncryptedWorkingLines() throws Exception {
        mutationLock.lock();
        try {
            return getEncryptedWorkingLines();
        } finally {
            mutationLock.unlock();
        }
    }

    public void compactEncryptedJournal() throws Exception {
        mutationLock.lock();
        try {
            incrementalJournal.compactNow();
        } finally {
            mutationLock.unlock();
        }
    }

    public void discardIncrementalJournal() {
        mutationLock.lock();
        try {
            incrementalJournal.clear();
            cache.clearCachedLines();
        } finally {
            mutationLock.unlock();
        }
    }

    /**
     * Must be called after any operation that writes a full, authoritative
     * content snapshot directly to the base encrypted file (bypassing the
     * incremental journal's append path). Without this, the in-memory
     * hydration cache ({@link FileCache#getCachedLines()}) would keep
     * returning stale pre-write content on the next read, since it is
     * consulted before the journal/snapshot are re-read from disk. This
     * caused edits and timestamp changes to appear to "revert" after a
     * tab switch or subsequent save.
     */
    public void syncAfterFullEncryptedWrite(List<String> lines) {
        syncAfterFullEncryptedWrite(lines, cache.generation());
    }

    void syncAfterFullEncryptedWrite(List<String> lines, long generation) {
        mutationLock.lock();
        try {
            incrementalJournal.clear();
            cache.updateCachedLinesIfCurrent(lines, generation);
        } finally {
            mutationLock.unlock();
        }
    }
    
    /**
     * Writes lines to file with backup and normalization.
     */
    public void writeLines(List<String> lines, boolean encrypted) throws Exception {
        mutationLock.lock();
        try {
            List<String> sortedLines = EntrySorter.sortEntriesByTimestamp(lines);
            List<String> normalized = LogFileFormat.normalizeSpacing(sortedLines);

            if (encrypted) {
                if (backupManager != null) {
                    backupManager.createNumberedBackup();
                }
                encryptionManager.encryptFileFromLines(normalized);
                syncAfterFullEncryptedWrite(normalized);
            } else {
                if (backupManager != null) {
                    backupManager.createNumberedBackup();
                }
                Files.write(filePath, normalized);
                try {
                    encryption.CryptoUtils.setOwnerOnlyPermissions(filePath);
                } catch (Exception ignored) {}
            }
        } finally {
            mutationLock.unlock();
        }
    }
}
