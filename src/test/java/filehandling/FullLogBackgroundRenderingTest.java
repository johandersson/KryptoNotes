package filehandling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import encryption.EncryptionManager;
import gui.HighlightableTextPane;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FullLogBackgroundRenderingTest {
    @TempDir Path directory;

    @Test
    void buildsDocumentOffEdtAndInstallsItOnEdt() throws Exception {
        Path file = Files.writeString(directory.resolve("log.txt"), "placeholder");
        LogFileHandler handler = new LogFileHandler(file, EncryptionManager.getInstance()) {
            @Override public boolean isEncrypted() { return true; }
            @Override public List<String> getLines() {
                assertFalse(SwingUtilities.isEventDispatchThread(),
                    "Full-log parsing and document construction must stay off the EDT");
                return List.of("13:00 2026-09-11", "# Heading", "private entry");
            }
        };
        HighlightableTextPane pane = new HighlightableTextPane();
        FullLogFileLoader loader = new FullLogFileLoader(handler, pane);
        var executor = Executors.newSingleThreadExecutor();
        try {
            FullLogFileLoader.PreparedLogView prepared = executor
                .submit(() -> loader.prepareLogView(file, null))
                .get(5, TimeUnit.SECONDS);

            assertEquals(0, pane.getDocument().getLength(),
                "Preparing a full log must not mutate Swing components");

            SwingUtilities.invokeAndWait(() -> loader.installPreparedLogView(prepared, false));
            assertEquals("13:00 2026-09-11\nHeading\nprivate entry",
                pane.getDocument().getText(0, pane.getDocument().getLength()));
        } finally {
            executor.shutdownNow();
            handler.clearSensitiveData();
        }
    }

    @Test
    void invalidatedPreparedViewCannotRepublishContent() throws Exception {
        Path file = Files.writeString(directory.resolve("stale.log"), "placeholder");
        LogFileHandler handler = new LogFileHandler(file, EncryptionManager.getInstance()) {
            @Override public boolean isEncrypted() { return true; }
            @Override public List<String> getLines() {
                return List.of("13:00 2026-09-11", "private entry");
            }
        };
        HighlightableTextPane pane = new HighlightableTextPane();
        FullLogFileLoader loader = new FullLogFileLoader(handler, pane);
        var executor = Executors.newSingleThreadExecutor();
        try {
            FullLogFileLoader.PreparedLogView prepared = executor
                .submit(() -> loader.prepareLogView(file, null))
                .get(5, TimeUnit.SECONDS);
            loader.invalidateCache();

            SwingUtilities.invokeAndWait(() -> loader.installPreparedLogView(prepared, false));

            assertEquals(0, pane.getDocument().getLength());
        } finally {
            executor.shutdownNow();
            handler.clearSensitiveData();
        }
    }
}
