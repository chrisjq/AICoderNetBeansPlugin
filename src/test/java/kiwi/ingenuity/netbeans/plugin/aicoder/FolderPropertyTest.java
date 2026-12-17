package kiwi.ingenuity.netbeans.plugin.aicoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class FolderPropertyTest {

    private static final String KEY = "aicoder.test.folder.property";
    @TempDir
    Path temp;

    @AfterEach
    void clear() {
        System.clearProperty(KEY);
    }

    @Test
    void resolvesValuesAgainstHomeAndFallsBackForFiles() throws Exception {
        Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        Path fallback = temp.resolve("default");
        assertEquals(fallback, FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, "  ");
        assertEquals(fallback, FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, temp.resolve("absolute").toString());
        assertEquals(temp.resolve("absolute"), FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, "~");
        assertEquals(home, FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, "~/x");
        assertEquals(home.resolve("x"), FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, "~\\x");
        assertEquals(home.resolve("x"), FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, "x/y");
        assertEquals(home.resolve("x/y"), FolderProperty.resolve(KEY, fallback));
        Path file = Files.createFile(temp.resolve("file"));
        System.setProperty(KEY, file.toString());
        List<LogRecord> warnings = warningsWhile(() -> assertEquals(fallback, FolderProperty.resolve(KEY, fallback)));
        assertTrue(!warnings.isEmpty(), "a file is rejected with a warning");
    }

    @Test
    void surroundingWhitespaceIsStrippedBeforeTheValueIsRead() {
        Path fallback = temp.resolve("default");
        System.setProperty(KEY, " " + temp.resolve("absolute") + "\t");
        assertEquals(temp.resolve("absolute"), FolderProperty.resolve(KEY, fallback));
        System.setProperty(KEY, "  ~/x ");
        assertEquals(home().resolve("x"), FolderProperty.resolve(KEY, fallback));
    }

    @Test
    void aTildePrefixThatIsNotHomeIsRejectedWithAWarning() {
        Path fallback = temp.resolve("default");
        for (String value : List.of("~user/x", "~userx", "~~")) {
            System.setProperty(KEY, value);
            List<LogRecord> warnings = warningsWhile(() -> assertEquals(fallback, FolderProperty.resolve(KEY, fallback)));
            assertTrue(!warnings.isEmpty(), "a warning for " + value);
        }
    }

    /**
     * Runs on Windows only: {@code C:foo} has a drive root but is not absolute, and the parser that decides this only
     * sees a root on Windows. On other platforms the same text is an ordinary relative path.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aDriveRelativeWindowsPathFallsBackWithAWarning() {
        Path fallback = temp.resolve("default");
        System.setProperty(KEY, "C:foo");
        List<LogRecord> warnings = warningsWhile(() -> assertEquals(fallback, FolderProperty.resolve(KEY, fallback)));
        assertTrue(!warnings.isEmpty(), "a drive-relative path is rejected with a warning");
    }

    private static Path home() {
        return Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
    }

    /**
     * Runs the action and returns the warning-or-worse records that the FolderProperty logger emits meanwhile.
     */
    private static List<LogRecord> warningsWhile(Runnable action) {
        Logger logger = Logger.getLogger(FolderProperty.class.getName());
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
        try {
            action.run();
        }
        finally {
            logger.removeHandler(handler);
        }
        return records.stream().filter(r -> r.getLevel().intValue() >= Level.WARNING.intValue()).toList();
    }
}
