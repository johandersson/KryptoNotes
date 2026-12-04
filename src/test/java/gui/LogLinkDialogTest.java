package gui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class LogLinkDialogTest {
    @Test
    void insertsCanonicalLinksFromAllSupportedDateFormats() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String input : java.util.List.of("2022-12-19 13:23", "19/12/2022 13:23",
                    "12/19/2022 13:23", "19.12.2022 13:23", "19-12-2022 13:23")) {
                var target = new JTextArea();
                var closes = new AtomicInteger();
                var panel = new LogLinkDialog(target,
                        timestamp -> timestamp.equals("13:23 2022-12-19"), closes::incrementAndGet);
                panel.timestampField.setText(input);
                panel.insertButton.doClick();
                assertEquals("[13:23 2022-12-19]", target.getText(), input);
                assertEquals(1, closes.get(), input);
            }
        });
    }

    @Test
    void lookupFailureCanBeRetriedWithoutClosing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea("text");
            target.setCaretPosition(4);
            var checks = new AtomicInteger();
            var closes = new AtomicInteger();
            var panel = new LogLinkDialog(target, timestamp -> {
                if (checks.getAndIncrement() == 0) throw new IllegalStateException("Unavailable");
                return true;
            }, closes::incrementAndGet);
            panel.timestampField.setText("13:23 2022-12-12");
            panel.insertButton.doClick();
            assertEquals(0, closes.get());
            assertEquals("text", target.getText());
            assertTrue(panel.errorLabel.getText().contains("Unable to check"));
            panel.insertButton.doClick();
            assertEquals("text[13:23 2022-12-12]", target.getText());
            assertEquals(1, closes.get());
        });
    }

    @Test
    void cannotInsertAfterEditorBecomesReadOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea("text");
            var panel = new LogLinkDialog(target, timestamp -> true, () -> fail("Must not succeed"));
            panel.timestampField.setText("13:23 2022-12-12");
            target.setEditable(false);
            panel.insertButton.doClick();
            assertEquals("text", target.getText());
        });
    }

    @Test
    void modalDialogRemainsVisibleOnErrorsAndClosesOnSuccess() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        SwingUtilities.invokeAndWait(() -> {
            var parent = new javax.swing.JFrame();
            var target = new JTextArea("text");
            parent.add(target);
            parent.pack();
            SwingUtilities.invokeLater(() -> {
                javax.swing.JDialog dialog = null;
                try {
                    for (var window : java.awt.Window.getWindows()) {
                        if (window instanceof javax.swing.JDialog candidate
                                && candidate.getTitle().equals("Insert Log Link") && candidate.isVisible()) {
                            dialog = candidate;
                            break;
                        }
                    }
                    assertNotNull(dialog);
                    var panel = (LogLinkDialog) dialog.getContentPane();
                    panel.timestampField.setText("not a timestamp");
                    panel.insertButton.doClick();
                    assertTrue(dialog.isVisible());
                    panel.timestampField.setText("13:24 2022-12-12");
                    panel.insertButton.doClick();
                    assertTrue(dialog.isVisible());
                    panel.timestampField.setText("13:23 2022-12-12");
                    panel.insertButton.doClick();
                    assertFalse(dialog.isVisible());
                    assertTrue(target.getText().contains("[13:23 2022-12-12]"));
                } catch (Throwable ex) {
                    failure.set(ex);
                } finally {
                    if (dialog != null) dialog.dispose();
                }
            });
            try {
                LogLinkDialog.showInsertLogLinkDialog(target, timestamp -> timestamp.equals("13:23 2022-12-12"));
            } finally {
                parent.dispose();
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    @Test
    void invalidAndMissingTargetsKeepInputOpenUntilSuccess() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea("before after");
            target.select(7, 12);
            var checks = new AtomicInteger();
            var closes = new AtomicInteger();
            var panel = new LogLinkDialog(target, timestamp -> {
                checks.incrementAndGet();
                return timestamp.equals("13:23 2022-12-12");
            }, closes::incrementAndGet);

            panel.timestampField.setText("13:23 2022-02-30");
            panel.insertButton.doClick();
            assertEquals(0, checks.get(), "Format must be checked before existence");
            assertEquals(0, closes.get());
            assertTrue(panel.errorLabel.getText().contains("HH:mm yyyy-MM-dd"));
            assertEquals("before after", target.getText());
            assertEquals("13:23 2022-02-30", panel.timestampField.getText());

            panel.timestampField.setText("13:24 2022-12-12");
            panel.insertButton.doClick();
            assertEquals(1, checks.get());
            assertEquals(0, closes.get());
            assertTrue(panel.errorLabel.getText().contains("No log entry"));

            panel.timestampField.setText("2022-12-12 13:23");
            panel.insertButton.doClick();
            assertEquals("before [13:23 2022-12-12]", target.getText());
            assertEquals(1, closes.get());
        });
    }

    @Test
    void cancelLeavesTextAndSelectionUntouched() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea("unchanged");
            target.selectAll();
            var closes = new AtomicInteger();
            var panel = new LogLinkDialog(target, timestamp -> true, closes::incrementAndGet);
            panel.cancelButton.doClick();
            assertEquals("unchanged", target.getText());
            assertEquals("unchanged", target.getSelectedText());
            assertEquals(1, closes.get());
        });
    }

    @Test
    void toolbarOffersLogLinkAlongsideExternalLink() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new FormattingPanel(new JTextArea(), timestamp -> true);
            assertTrue(java.util.Arrays.stream(panel.getComponents())
                    .anyMatch(c -> c instanceof JButton b && b.getText().equals("Log link")));
            assertTrue(java.util.Arrays.stream(panel.getComponents())
                    .anyMatch(c -> c instanceof JButton b && b.getText().equals("Link")));
        });
    }

    private static final java.util.List<java.util.List<String>> PICKER_ENTRIES = java.util.List.of(
            java.util.List.of("13:23 2022-12-19", "Bought groceries", "and milk"),
            java.util.List.of("09:00 2023-01-02 (1)", "Dentist appointment"));

    @Test
    void emptySearchListsAllEntriesNewestFirstWithContentPreview() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LogLinkDialog(new JTextArea(), timestamp -> true, () -> PICKER_ENTRIES, () -> {});
            assertEquals(2, panel.resultsModel.size());
            assertTrue(panel.resultsModel.get(0).contains("09:00 2023-01-02"), "newest entry must be listed first");
            assertTrue(panel.resultsModel.get(0).contains("Dentist appointment"));
            assertTrue(panel.resultsModel.get(1).contains("13:23 2022-12-19"));
            assertTrue(panel.resultsModel.get(1).contains("Bought groceries"));
        });
    }

    @Test
    void searchFiltersByContentAndSelectionFillsTimestampWithoutSuffix() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea();
            var panel = new LogLinkDialog(target, timestamp -> true, () -> PICKER_ENTRIES, () -> {});
            panel.searchField.setText("dentist");
            assertEquals(1, panel.resultsModel.size());
            panel.resultsList.setSelectedIndex(0);
            assertEquals("09:00 2023-01-02", panel.timestampField.getText(),
                    "occurrence suffix must be stripped from the inserted link timestamp");
            panel.insertButton.doClick();
            assertEquals("[09:00 2023-01-02]", target.getText());
        });
    }

    @Test
    void searchAlsoMatchesTimestampText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LogLinkDialog(new JTextArea(), timestamp -> true, () -> PICKER_ENTRIES, () -> {});
            panel.searchField.setText("2022-12");
            assertEquals(1, panel.resultsModel.size());
            String result = panel.resultsModel.get(0);
            assertTrue(result.contains("13:23 "));
            assertTrue(result.contains("<span style='background-color: #ffff00;'>2022-12</span>-19"));
        });
    }

    @Test
    void searchMatchesContentBeyondDisplayedPreview() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var entries = java.util.List.of(java.util.List.of(
                    "13:23 2022-12-19",
                    "x".repeat(120) + " <captain> deeply hidden narwhal & whale"));
            var panel = new LogLinkDialog(new JTextArea(), timestamp -> true, () -> entries, () -> {});

            panel.searchField.setText("narwhal");

            assertEquals(1, panel.resultsModel.size());
            String result = panel.resultsModel.get(0);
            assertTrue(result.contains("13:23 2022-12-19"));
            assertTrue(result.contains("deeply hidden"));
            assertTrue(result.contains("<span style='background-color: #ffff00;'>narwhal</span>"));
            assertTrue(result.contains("&lt;captain&gt;"));
            assertTrue(result.contains("&amp; whale"));
            assertFalse(result.contains("x".repeat(80)),
                    "The preview should surround the hit instead of showing the entry start");
        });
    }

    @Test
    void selectedResultHidesOnlyItsYellowSearchMark() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var entries = java.util.List.of(
                    java.util.List.of("13:23 2022-12-19", "first narwhal"),
                    java.util.List.of("14:23 2022-12-19", "second narwhal"));
            var panel = new LogLinkDialog(new JTextArea(), timestamp -> true, () -> entries, () -> {});
            panel.searchField.setText("narwhal");
            panel.resultsList.setSelectedIndex(0);

            var renderer = panel.resultsList.getCellRenderer();
            String selected = ((javax.swing.JLabel) renderer.getListCellRendererComponent(
                    panel.resultsList, panel.resultsModel.get(0), 0, true, false)).getText();
            String other = ((javax.swing.JLabel) renderer.getListCellRendererComponent(
                    panel.resultsList, panel.resultsModel.get(1), 1, false, false)).getText();

            assertFalse(selected.contains("background-color: #ffff00"));
            assertTrue(other.contains("background-color: #ffff00"));
        });
    }

    @Test
    void pickingSelectedEntryInsertsLinkAndCloses() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea();
            var closes = new AtomicInteger();
            var panel = new LogLinkDialog(target, timestamp -> true, () -> PICKER_ENTRIES, closes::incrementAndGet);
            panel.resultsList.setSelectedIndex(1);
            panel.insertSelected();
            assertEquals("[13:23 2022-12-19]", target.getText());
            assertEquals(1, closes.get());
        });
    }

    @Test
    void clearingSearchStateEmptiesResultsAndQuery() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var providerCalls = new AtomicInteger();
            var panel = new LogLinkDialog(new JTextArea(), timestamp -> true, () -> {
                providerCalls.incrementAndGet();
                return PICKER_ENTRIES;
            }, () -> {});
            int callsAfterOpen = providerCalls.get();
            panel.searchField.setText("groceries");
            assertEquals(callsAfterOpen, providerCalls.get(),
                    "Typing must search the entries already loaded by the dialog");
            panel.timestampField.setText("13:23 2022-12-19");
            int callsBeforeClear = providerCalls.get();

            panel.clearSearchResults();

            assertEquals(0, panel.resultsModel.size());
            assertEquals("", panel.searchField.getText());
            assertEquals("", panel.timestampField.getText());
            assertEquals(callsBeforeClear, providerCalls.get(),
                    "Clearing sensitive state must not recreate entry previews");
        });
    }

    @Test
    void failingEntriesProviderLeavesManualTimestampEntryUsable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var target = new JTextArea();
            var closes = new AtomicInteger();
            var panel = new LogLinkDialog(target, timestamp -> true,
                    () -> { throw new IllegalStateException("locked"); }, closes::incrementAndGet);
            assertEquals(0, panel.resultsModel.size());
            panel.timestampField.setText("13:23 2022-12-12");
            panel.insertButton.doClick();
            assertEquals("[13:23 2022-12-12]", target.getText());
            assertEquals(1, closes.get());
        });
    }
}
