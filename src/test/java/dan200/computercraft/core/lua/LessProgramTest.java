package dan200.computercraft.core.lua;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Drives {@code rom/programs/less} through the real BIOS, shell and terminal.
 *
 * <p>
 * The pager is mostly a viewport and an input loop, so mocking {@code term} would prove very
 * little. These tests run the shipped ROM program and assert what a player would see on the screen,
 * including the status row, page navigation, wrapping, and the cleanup after quitting.
 * </p>
 */
class LessProgramTest {

    private static BiosInputHarness bootWithFile(String name, String contents) throws Exception {
        return BiosInputHarness.boot(dir -> {
            try {
                Files.write(
                    dir.toPath()
                        .resolve(name),
                    contents.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private static String numberedLines(int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            out.append(String.format("line %02d\n", i));
        }
        return out.toString();
    }

    private static void quit(BiosInputHarness harness) {
        harness.press(BiosInputHarness.KEY_Q);
        harness.type("q");
        harness.pump(15);
    }

    @Test
    void shortFileIsPrintedWithoutEnteringThePager() throws Exception {
        BiosInputHarness harness = bootWithFile("short.txt", "alpha\nbeta\n");
        try {
            harness.pump(5);
            harness.run("less short.txt");

            String screen = harness.screen();
            assertTrue(screen.contains("alpha"), "the first line should be printed. Screen:\n" + screen);
            assertTrue(screen.contains("beta"), "the second line should be printed. Screen:\n" + screen);
            assertFalse(
                screen.contains("Q: quit"),
                "a file that fits on one screen should not open the pager. Screen:\n" + screen);
        } finally {
            harness.close();
        }
    }

    @Test
    void longFilePagesAndScrollsBackAndForth() throws Exception {
        BiosInputHarness harness = bootWithFile("long.txt", numberedLines(40));
        try {
            harness.pump(5);
            harness.run("less long.txt");

            String first = harness.screen();
            assertTrue(first.contains("line 01"), "first page should start at line 1. Screen:\n" + first);
            assertTrue(first.contains("line 18"), "first page should fill 18 content rows. Screen:\n" + first);
            assertFalse(first.contains("line 19"), "line 19 belongs to the next page. Screen:\n" + first);
            String status = harness.line(harness.height());
            assertTrue(status.contains("1-18/40"), "status should show the visible range. Status: '" + status + "'");
            assertTrue(status.contains("Q: quit"), "status should show the quit hint. Status: '" + status + "'");

            harness.press(BiosInputHarness.KEY_PAGE_DOWN);
            String second = harness.screen();
            assertTrue(second.contains("line 18"), "page down should overlap one line. Screen:\n" + second);
            assertTrue(second.contains("line 35"), "second page should end at line 35. Screen:\n" + second);
            assertFalse(second.contains("line 36"), "line 36 belongs to the next page. Screen:\n" + second);
            assertTrue(
                harness.line(harness.height())
                    .contains("18-35/40"),
                "status should follow page down. Status: '" + harness.line(harness.height()) + "'");

            harness.press(BiosInputHarness.KEY_HOME);
            assertTrue(
                harness.screen()
                    .contains("line 01"),
                "Home should return to the first page");

            harness.press(BiosInputHarness.KEY_END);
            assertTrue(
                harness.screen()
                    .contains("line 40"),
                "End should show the last line");
            assertTrue(
                harness.line(harness.height())
                    .contains("23-40/40"),
                "status should follow End. Status: '" + harness.line(harness.height()) + "'");

            harness.press(BiosInputHarness.KEY_UP);
            assertTrue(
                harness.screen()
                    .contains("line 22"),
                "Up should scroll back one line");
            assertFalse(
                harness.screen()
                    .contains("line 40"),
                "Up should hide the previous last line");

            harness.press(BiosInputHarness.KEY_DOWN);
            assertTrue(
                harness.screen()
                    .contains("line 40"),
                "Down should scroll forward one line");

            harness.press(BiosInputHarness.KEY_PAGE_UP);
            assertTrue(
                harness.line(harness.height())
                    .contains("6-23/40"),
                "Page Up should scroll back a page with overlap. Status: '" + harness.line(harness.height()) + "'");

            harness.press(BiosInputHarness.KEY_HOME);
            harness.scroll(1);
            String scrolled = harness.screen();
            assertTrue(scrolled.contains("line 02"), "wheel down should scroll one line. Screen:\n" + scrolled);
            assertFalse(scrolled.contains("line 01"), "wheel down should hide the first line. Screen:\n" + scrolled);
            assertTrue(
                harness.line(harness.height())
                    .contains("2-19/40"),
                "status should follow wheel down. Status: '" + harness.line(harness.height()) + "'");

            harness.scroll(-1);
            assertTrue(
                harness.screen()
                    .contains("line 01"),
                "wheel up should return to the first line");
            harness.scroll(-1);
            assertTrue(
                harness.screen()
                    .contains("line 01"),
                "wheel up at the top must stay there");

            quit(harness);
            assertTrue(
                harness.line(1)
                    .endsWith(">"),
                "quitting should return to the shell prompt. Screen:\n" + harness.screen());
            assertFalse(
                harness.line(1)
                    .contains("q"),
                "the quit key's char event must not be typed at the prompt. Screen:\n" + harness.screen());
        } finally {
            harness.close();
        }
    }

    @Test
    void longLinesHardWrapAndIndentationIsPreserved() throws Exception {
        StringBuilder contents = new StringBuilder();
        contents.append("A".repeat(60))
            .append("B\n");
        contents.append("    indented\n");
        for (int i = 1; i <= 20; i++) {
            contents.append(String.format("line %02d\n", i));
        }

        BiosInputHarness harness = bootWithFile("wrap.txt", contents.toString());
        try {
            harness.pump(5);
            harness.run("less wrap.txt");

            int width = harness.width();
            assertEquals("A".repeat(width), harness.line(1), "first wrapped row should fill the width");
            assertEquals(
                "A".repeat(60 - width) + "B",
                harness.line(2),
                "the rest of the long line should continue on the next row");
            assertEquals("    indented", harness.line(3), "leading indentation must be preserved");

            harness.resize(20, harness.height());
            assertEquals("A".repeat(20), harness.line(1), "resizing should rewrap the long line");
            assertEquals("B", harness.line(4), "the wrapped tail should move to the new row");
            assertEquals("    indented", harness.line(5), "indentation should survive a rewrap");
        } finally {
            harness.close();
        }
    }

    @Test
    void resizingClampsTheViewport() throws Exception {
        BiosInputHarness harness = bootWithFile("long.txt", numberedLines(40));
        try {
            harness.pump(5);
            harness.run("less long.txt");
            harness.press(BiosInputHarness.KEY_END);
            assertTrue(
                harness.line(harness.height())
                    .contains("23-40/40"),
                "End should show the last page. Status: '" + harness.line(harness.height()) + "'");

            harness.resize(harness.width(), 12);
            assertTrue(
                harness.line(harness.height())
                    .contains("23-33/40"),
                "a shorter window should show fewer lines. Status: '" + harness.line(harness.height()) + "'");

            harness.resize(harness.width(), 30);
            assertTrue(
                harness.line(harness.height())
                    .contains("12-40/40"),
                "a taller window should clamp the offset to the last page. Status: '" + harness.line(harness.height())
                    + "'");
        } finally {
            harness.close();
        }
    }

    @Test
    void crlfLineEndingsAndTabsAreNormalizedForDisplay() throws Exception {
        StringBuilder contents = new StringBuilder();
        contents.append("first\rsecond\r\n")
            .append("\tindented\r\n");
        for (int i = 1; i <= 20; i++) {
            contents.append(String.format("line %02d\r\n", i));
        }

        BiosInputHarness harness = bootWithFile("crlf.txt", contents.toString());
        try {
            harness.pump(5);
            harness.run("less crlf.txt");

            assertEquals("first", harness.line(1), "CR should normalize to a line break");
            assertEquals("second", harness.line(2), "CRLF should normalize to a line break");
            assertEquals("    indented", harness.line(3), "tabs should expand to four spaces");
        } finally {
            harness.close();
        }
    }

    @Test
    void emptyFileProducesNoOutput() throws Exception {
        BiosInputHarness harness = bootWithFile("empty.txt", "");
        try {
            harness.pump(5);
            harness.run("less empty.txt");

            List<String> rows = harness.screen()
                .lines()
                .toList();
            int commandRow = -1;
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i)
                    .contains("less empty.txt")) {
                    commandRow = i;
                    break;
                }
            }

            assertTrue(commandRow >= 0, "the command should be on screen. Screen:\n" + harness.screen());
            assertTrue(commandRow + 1 < rows.size(), "the prompt should follow the command");
            assertEquals(
                ">",
                rows.get(commandRow + 1),
                "an empty file should print no blank line. Screen:\n" + harness.screen());
        } finally {
            harness.close();
        }
    }

    @Test
    void readsFilesFromTheReadOnlyRomMount() throws Exception {
        BiosInputHarness harness = BiosInputHarness.boot();
        try {
            harness.pump(5);
            harness.run("less /rom/help/changelog");

            String screen = harness.screen();
            assertTrue(screen.contains("Q: quit"), "a ROM file should open in the pager. Screen:\n" + screen);
            assertFalse(
                screen.contains("Could not open"),
                "the read-only ROM mount must be readable. Screen:\n" + screen);

            quit(harness);
            assertTrue(
                harness.line(1)
                    .endsWith(">"),
                "quitting should return to the shell prompt. Screen:\n" + harness.screen());
        } finally {
            harness.close();
        }
    }

    @Test
    void missingFileReportsAnErrorAndReturnsToThePrompt() throws Exception {
        BiosInputHarness harness = BiosInputHarness.boot();
        try {
            harness.pump(5);
            harness.run("less missing.txt");

            String screen = harness.screen();
            assertTrue(
                screen.contains("No such file: missing.txt"),
                "a missing path should produce a useful error. Screen:\n" + screen);
            assertTrue(
                screen.lines()
                    .anyMatch(line -> line.endsWith(">")),
                "the shell should still be at its prompt. Screen:\n" + screen);
        } finally {
            harness.close();
        }
    }
}
