package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.prefs.Preferences;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClaudeLegacyHookCleanupTest {

    @TempDir
    Path directory;

    @Test
    void removesOnlyExactEntriesAndSavesOriginal() throws Exception {
        Path file = directory.resolve("settings.json");
        String original = """
            {"other":42,"hooks":{"PreToolUse":[
              {"matcher":"*","hooks":[{"type":"http","url":"http://127.0.0.1:1234/"}]},
              {"matcher":"*","hooks":[{"type":"http","url":"http://127.0.0.1:9999/","timeout":4}]},
              {"matcher":"Edit","hooks":[{"type":"http","url":"http://127.0.0.1:9999/"}]},
              {"matcher":"*","hooks":[{"type":"http","url":"http://localhost:1234/"}]}
            ]}}
            """;
        Files.writeString(file, original);
        assertTrue(ClaudeLegacyHookCleanup.removeLegacyHooks(file));
        assertEquals(original, Files.readString(directory.resolve("settings.json.aicoder-bak")));
        var result = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertEquals(42, result.get("other").getAsInt());
        JsonArray entries = result.getAsJsonObject("hooks").getAsJsonArray("PreToolUse");
        assertEquals(3, entries.size());
        assertFalse(ClaudeLegacyHookCleanup.removeLegacyHooks(file));
    }

    @Test
    void malformedOrDuplicateSettingsAreNeverChanged() throws Exception {
        Path file = directory.resolve("settings.json");
        for (String original : new String[]{"{\"hooks\":{},}", "{\"hooks\":{},\"hooks\":{}}"}) {
            Files.writeString(file, original);
            assertThrows(Exception.class, () -> ClaudeLegacyHookCleanup.removeLegacyHooks(file));
            assertEquals(original, Files.readString(file));
            assertFalse(Files.exists(directory.resolve("settings.json.aicoder-bak")));
        }
    }

    @Test
    void failedCleanupWarnsOnceButRetriesOnLaterStarts() throws Exception {
        Path file = directory.resolve("settings.json");
        String invalid = "{\"hooks\":{},\"hooks\":{}}";
        String valid = "{\"hooks\":{\"PreToolUse\":[{\"matcher\":\"*\",\"hooks\":[{\"type\":\"http\",\"url\":\"http://127.0.0.1:42/\"}]}]}}";
        Preferences prefs = Preferences.userRoot().node("aicoder-cleanup-test-" + UUID.randomUUID());
        List<String> notices = new ArrayList<>();
        List<LogRecord> logs = new ArrayList<>();
        Logger logger = Logger.getLogger(ClaudeLegacyHookCleanup.class.getName());
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logs.add(record);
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
            Files.writeString(file, invalid);
            ClaudeLegacyHookCleanup.runOnce(file, prefs, notices::add);
            ClaudeLegacyHookCleanup.runOnce(file, prefs, notices::add);
            assertEquals(1, notices.size());
            assertEquals(1, logs.size());
            assertEquals(Level.INFO, logs.get(0).getLevel());
            assertTrue(prefs.getBoolean("legacyClaudeHookWarned", false));
            assertFalse(prefs.getBoolean("legacyClaudeHookRemoved", false));
            assertEquals(invalid, Files.readString(file));

            Files.writeString(file, valid);
            ClaudeLegacyHookCleanup.runOnce(file, prefs, notices::add);
            assertTrue(prefs.getBoolean("legacyClaudeHookRemoved", false));
            assertEquals(2, notices.size());
            assertEquals(0, JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                         .getAsJsonObject("hooks").getAsJsonArray("PreToolUse").size());
        }
        finally {
            logger.removeHandler(handler);
            prefs.removeNode();
        }
    }

    @Test
    void cleanupPreservesOriginalPosixPermissions() throws Exception {
        Path file = directory.resolve("settings.json");
        assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"));
        Files.writeString(file, "{\"hooks\":{\"PreToolUse\":[{\"matcher\":\"*\",\"hooks\":[{\"type\":\"http\",\"url\":\"http://127.0.0.1:42/\"}]}]}}");
        Set<PosixFilePermission> permissions = Set.of(PosixFilePermission.OWNER_READ,
                                                      PosixFilePermission.OWNER_WRITE, PosixFilePermission.GROUP_READ);
        Files.setPosixFilePermissions(file, permissions);
        assertTrue(ClaudeLegacyHookCleanup.removeLegacyHooks(file));
        assertEquals(permissions, Files.getPosixFilePermissions(file));
    }

    @Test
    void existingBackupsArePreservedAndIdenticalBackupCanBeReused() throws Exception {
        String input = "{\"hooks\":{\"PreToolUse\":[{\"matcher\":\"*\",\"hooks\":[{\"type\":\"http\",\"url\":\"http://127.0.0.1:42/\"}]}]}}";
        Path file = directory.resolve("settings.json");
        Path backup = directory.resolve("settings.json.aicoder-bak");
        Files.writeString(file, input);
        Files.writeString(backup, input);
        assertTrue(ClaudeLegacyHookCleanup.removeLegacyHooks(file));
        assertEquals(input, Files.readString(backup));

        Files.writeString(file, input.replace(":42/", ":43/"));
        assertTrue(ClaudeLegacyHookCleanup.removeLegacyHooks(file));
        assertEquals(input, Files.readString(backup));
        try (var entries = Files.list(directory)) {
            assertTrue(entries.anyMatch(path -> path.getFileName().toString().startsWith("settings.json.aicoder-bak.")));
        }
    }

    @Test
    void ipv6HookIsRemovedWithoutReplacingSettingsSymlink() throws Exception {
        assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
        Path target = directory.resolve("real.json");
        Path link = directory.resolve("settings.json");
        String input = "{\"hooks\":{\"PreToolUse\":[{\"matcher\":\"*\",\"hooks\":[{\"type\":\"http\",\"url\":\"http://[::1]:42/\"}]}]}}";
        Files.writeString(target, input);
        Files.createSymbolicLink(link, target);
        assertTrue(ClaudeLegacyHookCleanup.removeLegacyHooks(link));
        assertTrue(Files.isSymbolicLink(link));
        assertEquals(input, Files.readString(directory.resolve("settings.json.aicoder-bak")));
        assertEquals(0, JsonParser.parseString(Files.readString(target)).getAsJsonObject()
                     .getAsJsonObject("hooks").getAsJsonArray("PreToolUse").size());
    }

    @Test
    void invalidJsonIsNeverChanged() throws Exception {
        Path file = directory.resolve("settings.json");
        String original = "{bad";
        Files.writeString(file, original);
        assertThrows(Exception.class, () -> ClaudeLegacyHookCleanup.removeLegacyHooks(file));
        assertEquals(original, Files.readString(file));
        assertFalse(Files.exists(directory.resolve("settings.json.aicoder-bak")));
    }

    @Test
    void registrarDoesNotTouchSettings() throws Exception {
        String previous = System.getProperty("user.home");
        try {
            System.setProperty("user.home", directory.toString());
            ClaudeAiMcpRegistrar registrar = new ClaudeAiMcpRegistrar("test", null);
            assertTrue(registrar.registerHooks("http://127.0.0.1:1234"));
            registrar.unregisterHooks();
            Path settings = directory.resolve(".claude/settings.json");
            assertFalse(Files.exists(settings));
            Files.createDirectories(settings.getParent());
            Files.writeString(settings, "{\"test\":true}");
            assertTrue(registrar.registerHooks("http://127.0.0.1:1234"));
            registrar.unregisterHooks();
            assertEquals("{\"test\":true}", Files.readString(settings));
        }
        finally {
            System.setProperty("user.home", previous);
        }
    }

}
