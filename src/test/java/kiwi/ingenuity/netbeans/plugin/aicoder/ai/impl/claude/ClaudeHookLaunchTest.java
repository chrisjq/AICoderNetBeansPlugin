package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.StatusEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.StatusEventTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude.session.ClaudeAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpServerRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.TimeoutEnum;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClaudeHookLaunchTest {

    @TempDir
    Path directory;

    @BeforeEach
    void clearVersionCache() {
        ClaudeAiProcessManager.clearVersionCacheForTest();
    }

    private static final class Manager extends ClaudeAiProcessManager {

        String url = "http://127.0.0.1:1234/";

        Manager() {
            super(event -> {
            });
            executablePath = "claude";
            model = "model";
        }

        @Override
        protected String readClaudeCliVersion(String executable) {
            return "2.1.346 (Claude Code)";
        }

        @Override
        protected String permissionHookUrl() {
            return url;
        }

        @Override
        protected String sessionMcpEndpointUrl() {
            return null;
        }
    }

    @Test
    void freshAndResumedLaunchesContainOneBlockingHook() throws Exception {
        Manager manager = new Manager();
        for (boolean resume : List.of(false, true)) {
            List<String> args = manager.buildLaunchCommand("session", resume, List.of(), directory);
            assertEquals(1, args.stream().filter("--settings"::equals).count());
            assertTrue(args.contains(resume ? "--resume" : "--session-id"));
            Path settingsFile = Path.of(args.get(args.indexOf("--settings") + 1));
            assertTrue(Files.isRegularFile(settingsFile));
            if (Files.getFileStore(settingsFile).supportsFileAttributeView("posix")) {
                assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                             Files.getPosixFilePermissions(settingsFile));
            }
            JsonObject settings = JsonParser.parseString(Files.readString(settingsFile)).getAsJsonObject();
            assertEquals(directory.resolve("memory").toString(), settings.get("autoMemoryDirectory").getAsString());
            JsonObject entry = settings.getAsJsonObject("hooks").getAsJsonArray("PreToolUse").get(0).getAsJsonObject();
            assertEquals("*", entry.get("matcher").getAsString());
            JsonObject hook = entry.getAsJsonArray("hooks").get(0).getAsJsonObject();
            assertEquals("http", hook.get("type").getAsString());
            assertEquals(manager.url, hook.get("url").getAsString());
            assertEquals("block", hook.get("onFailure").getAsString());
            assertTrue(hook.get("timeout").getAsLong() * 1000 > TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis()
                    + TimeoutEnum.MUTATION_LOCK_WAIT_MILLIS);
            List<String> allowed = List.of(args.get(args.indexOf("--allowedTools") + 1).split(","));
            assertFalse(allowed.contains("Edit"));
            assertFalse(allowed.contains("Write"));
            assertFalse(allowed.contains("NotebookEdit"));
            assertTrue(allowed.contains("Read"));
        }
    }

    @Test
    void settingsUseRegisteredIdeSessionId() throws Exception {
        McpServerRegistry.stopAll();
        Integer previousPort = McpServerRegistry.portOverride;
        McpServerRegistry.portOverride = 0;
        ClaudeAiSession owner = null;
        try {
            AiSession aiSession = AiSession.create(null, AiTypeEnum.CLAUDE);
            assertTrue(McpServerRegistry.register(new ClaudeAiMcpRegistrar(aiSession.id(), null))
                    .get(5, TimeUnit.SECONDS));
            owner = new ClaudeAiSession(aiSession, event -> {
                                });
            ClaudeAiProcessManager manager = new ClaudeAiProcessManager(event -> {
            }) {
                {
                    executablePath = "claude";
                    model = "model";
                    sessionId = "different-native-id";
                }
            };
            Field field = ClaudeAiProcessManager.class.getDeclaredField("claudeAiSession");
            field.setAccessible(true);
            field.set(manager, owner);
            List<String> args = manager.buildLaunchCommand("different-native-id", false, List.of(), directory);
            Path settingsFile = Path.of(args.get(args.indexOf("--settings") + 1));
            JsonObject settings = JsonParser.parseString(Files.readString(settingsFile)).getAsJsonObject();
            JsonObject hook = settings.getAsJsonObject("hooks").getAsJsonArray("PreToolUse").get(0)
                    .getAsJsonObject().getAsJsonArray("hooks").get(0).getAsJsonObject();
            assertEquals(McpServerRegistry.getServer().getBaseUrl() + "/claude-hook/" + aiSession.id(),
                         hook.get("url").getAsString());
        }
        finally {
            if (owner != null) {
                owner.dispose();
            }
            McpServerRegistry.stopAll();
            McpServerRegistry.portOverride = previousPort;
        }
    }

    @Test
    void versionGateRejectsOldOrUnrecognisableVersions() {
        assertFalse(ClaudeAiProcessManager.supportsBlockingHooks("2.1.294 (Claude Code)"));
        assertTrue(ClaudeAiProcessManager.supportsBlockingHooks("2.1.295 (Claude Code)"));
        assertTrue(ClaudeAiProcessManager.supportsBlockingHooks("2.2.0"));
        assertFalse(ClaudeAiProcessManager.supportsBlockingHooks("unknown"));
        assertFalse(ClaudeAiProcessManager.supportsBlockingHooks(null));
    }

    @Test
    void oldCliCannotStart() throws Exception {
        assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
        Path executable = directory.resolve("claude");
        Files.writeString(executable, "#!/bin/sh\nprintf '2.1.294 (Claude Code)\\n'\n");
        assumeTrue(executable.toFile().setExecutable(true));
        List<AiProcessEvent> events = new ArrayList<>();
        ClaudeAiProcessManager manager = new ClaudeAiProcessManager(events::add);
        manager.start(executable.toString(), "model");
        assertTrue(events.stream().anyMatch(event -> event instanceof StatusEvent status
                && status.type() == StatusEventTypeEnum.FAILED
                && status.text().contains("2.1.295")));
    }

    @Test
    void versionCacheIsSharedAndChangesWhenExecutableChanges() throws Exception {
        Path executable = directory.resolve("claude-cache");
        Files.writeString(executable, "not executed");
        class Probe extends ClaudeAiProcessManager {

            int calls;

            Probe() {
                super(event -> {
                });
                executablePath = executable.toString();
            }

            @Override
            protected String readClaudeCliVersion(String path) {
                calls++;
                return "2.1.295";
            }
        }
        Probe first = new Probe();
        Probe second = new Probe();
        assertEquals("2.1.295", first.claudeCliVersion());
        assertEquals("2.1.295", second.claudeCliVersion());
        assertEquals(1, first.calls);
        assertEquals(0, second.calls);
        long changed = Files.getLastModifiedTime(executable).toMillis() + 10_000;
        Files.setLastModifiedTime(executable, FileTime.fromMillis(changed));
        assertEquals("2.1.295", second.claudeCliVersion());
        assertEquals(1, second.calls);
    }

    @Test
    void unsupportedVersionIsProbedAgainWithoutExecutableChange() throws Exception {
        Path executable = directory.resolve("claude-old");
        Files.writeString(executable, "not executed");
        class Probe extends ClaudeAiProcessManager {

            int calls;

            Probe() {
                super(event -> {
                });
                executablePath = executable.toString();
            }

            @Override
            protected String readClaudeCliVersion(String path) {
                return ++calls == 1 ? "2.1.294" : "2.1.295";
            }
        }
        Probe probe = new Probe();
        assertEquals("2.1.294", probe.claudeCliVersion());
        assertEquals("2.1.295", probe.claudeCliVersion());
        assertEquals(2, probe.calls);
    }

    @Test
    void failedVersionProbeRetriesAndReportsTheReason() throws Exception {
        assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
        Path executable = directory.resolve("claude-test");
        Files.writeString(executable, "not executed");
        assumeTrue(executable.toFile().setExecutable(true));
        List<AiProcessEvent> events = new ArrayList<>();
        int[] attempts = {0};
        ClaudeAiProcessManager manager = new ClaudeAiProcessManager(events::add) {
            @Override
            protected String readClaudeCliVersion(String path) throws IOException {
                attempts[0]++;
                throw new IOException("probe timed out");
            }
        };
        manager.start(executable.toString(), "model");
        assertEquals(2, attempts[0]);
        assertTrue(events.stream().anyMatch(event -> event instanceof StatusEvent status
                && status.type() == StatusEventTypeEnum.FAILED
                && status.text().contains("probe timed out") && !status.text().contains("update")));
    }

    @Test
    void unusableConfigDirectoryFallsBackToInlineBlockingHook() throws Exception {
        Path notDirectory = directory.resolve("not-directory");
        Files.writeString(notDirectory, "file");
        Manager manager = new Manager();
        List<String> args = manager.buildLaunchCommand("session", false, List.of(), notDirectory);
        JsonObject settings = JsonParser.parseString(args.get(args.indexOf("--settings") + 1)).getAsJsonObject();
        JsonObject hook = settings.getAsJsonObject("hooks").getAsJsonArray("PreToolUse").get(0)
                .getAsJsonObject().getAsJsonArray("hooks").get(0).getAsJsonObject();
        assertEquals("block", hook.get("onFailure").getAsString());
        assertEquals(manager.url, hook.get("url").getAsString());
    }

    @Test
    void absentConfigDirectoryStillIncludesHookAndMissingHookRefusesLaunch() throws Exception {
        Manager manager = new Manager();
        List<String> args = manager.buildLaunchCommand("session", false, List.of(), null);
        JsonObject settings = JsonParser.parseString(args.get(args.indexOf("--settings") + 1)).getAsJsonObject();
        assertFalse(settings.has("autoMemoryDirectory"));
        assertTrue(settings.has("hooks"));
        manager.url = null;
        assertThrows(IOException.class, () -> manager.buildLaunchCommand("session", false, List.of(), null));
    }
}
