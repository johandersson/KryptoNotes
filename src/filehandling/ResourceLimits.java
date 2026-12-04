package filehandling;

/**
 * Centralized resource limit constants to protect against DoS and memory exhaustion.
 */
public final class ResourceLimits {
    private ResourceLimits() {}
    // Recommended defaults (not configurable yet)
    // Max file size allowed for full-file reads (200 MB)
    public static final long MAX_FILE_SIZE = 200L * 1024L * 1024L;

    // Average entry size assumption (bytes) used to derive collection cap
    public static final int AVG_ENTRY_BYTES = 1000;

    // Safety factor to leave headroom for parsing/JSwing structures
    public static final double COLLECTION_SAFETY_FACTOR = 0.5;

    // Derived max number of entries allowed when parsing files
    public static final int MAX_COLLECTION_SIZE = (int) Math.floor(MAX_FILE_SIZE / (double) AVG_ENTRY_BYTES * COLLECTION_SAFETY_FACTOR);

    // UI render cap for FullLog view (limit how many entries are passed to renderer)
    // Increased to support large log files while still protecting memory.
    public static final int MAX_ENTRIES_TO_RENDER = 1_200_000;

    // Practical UI render cap to keep the Event Dispatch Thread responsive.
    // Rendering more than this number of entries will be delegated to a limited
    // subset so tab switching and UI interactions stay responsive.
    // Increased to allow more entries to be rendered in the UI for large logs.
    // Be cautious: very large values may impact EDT responsiveness on low-RAM systems.
    public static final int MAX_ENTRIES_TO_RENDER_UI = 12_000;

    // Character budget for the initial Full Log document. Styled text consumes
    // substantially more memory than its source characters.
    public static final int MAX_CHARACTERS_TO_RENDER_UI = 2 * 1024 * 1024;

    // Maximum size (in bytes) of a file that is allowed to be decrypted into
    // a single in-memory String. Files larger than this should be streamed
    // and processed incrementally to avoid OOM and secret exposure in heap.
    // Default: 20 MB
    public static final long MAX_DECRYPT_STRING_SIZE = 20L * 1024L * 1024L;
}
