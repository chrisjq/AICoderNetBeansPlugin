package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.codex;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.StatusEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.StatusEventTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.TurnCompleteEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.codex.events.CodexReasoningEffortEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.codex.settings.CodexSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.InterruptTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpServerRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.utils.StatusMessageUtil;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class CodexAiProcessManagerTest {

    @TempDir
    Path tempDir;

    private final List<TrackedCodexAiProcessManager> managers = new ArrayList<>();

    /**
     * Bind the MCP hook server on an ephemeral port instead of the configured one, as every other test that starts a
     * manager does. Without this the registration in {@code start()} tries to bind the real port, which a running
     * NetBeans with this plugin installed already holds — the bind fails and start() reports it with a StatusEvent
     * INFO. The effort-validation tests below count INFO events, so that stray one made them fail on any developer
     * machine with the IDE open while passing everywhere the IDE was not running.
     */
    @BeforeEach
    void useEphemeralMcpPort() {
        McpServerRegistry.stopAll();
        McpServerRegistry.portOverride = 0;
    }

    @AfterEach
    void releaseMcpPort() throws InterruptedException {
        try {
            for (TrackedCodexAiProcessManager manager : managers) {
                if (manager instanceof HeldHandshakeManager held) {
                    held.release.countDown();
                    if (held.exitCallbackGate != null) {
                        held.exitCallbackGate.countDown();
                    }
                }
                manager.stop();
            }
            for (TrackedCodexAiProcessManager manager : managers) {
                manager.awaitStopped();
            }
        }
        finally {
            McpServerRegistry.stopAll();
            McpServerRegistry.portOverride = null;
        }
    }

    private static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    private static AiSession newSession(String id, CodexSessionSettings settings) {
        return new AiSession(id, "Test", null, AiTypeEnum.CODEX, null, settings, Instant.now(), Instant.now());
    }

    private static void awaitTrue(BooleanSupplier cond, String desc) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!cond.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                fail("timeout waiting for " + desc);
            }
            Thread.sleep(20);
        }
    }

    private static File tempFileIn(Path dir, String prefix, String suffix) throws IOException {
        return Files.createFile(dir.resolve(prefix + Long.toHexString(System.nanoTime()) + suffix)).toFile();
    }

    /**
     * A minimal real {@code sh} process speaking just enough of the handshake to satisfy {@code spawnAndHandshake}:
     * replies to {@code initialize} (id 1) then {@code thread/start} (id 2), then exits with {@code exitCode} —
     * simulating a crash immediately after a successful handshake. Ids are deterministic because each spawn gets a
     * fresh {@code CodexJsonRpcClient} whose id counter always starts at 1.
     */
    private File fakeCodexThatExitsAfterHandshake(int exitCode) throws IOException {
        File script = tempFileIn(tempDir, "fake-codex-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "exit " + exitCode + "\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);
        return script;
    }

    // ---- interrupt(Mail): turn/steer, not turn/interrupt — steers a running turn
    // instead of cancelling it, mirroring GithubCopilotProcessManager's approach
    // (not Claude's, which interrupts). Wire shape confirmed live: `codex app-server
    // generate-json-schema` against codex-cli 0.148.0 (no persisted Slice 5 schemas
    // remained on disk to reuse) — TurnSteerParams requires threadId + expectedTurnId
    // + input; TurnSteerResponse is just {turnId}, so a refusal (e.g.
    // ActiveTurnNotSteerable) can only arrive as a genuine JSON-RPC error, never a
    // "successful" body. ----
    /**
     * Handshake identical to {@link #fakeCodexThatExitsAfterHandshake} plus the reasoning-effort {@code model/list}
     * probe (id 3, answered empty), then answers {@code turn/start} (id 4) so a turn is genuinely in flight, records
     * the request in {@code markerFile} when {@code turn/steer} or {@code turn/interrupt} (id 5) arrives — proving the
     * request was sent, not just that no exception was thrown — then answers it with {@code steerResponseLine} and
     * sleeps so the connection stays up for the rest of the test instead of triggering a crash/EXITED event.
     */
    private File fakeCodexHandshakeTurnThenSteer(File markerFile, String steerResponseLine) throws IOException {
        Files.deleteIfExists(markerFile.toPath());
        File script = tempFileIn(markerFile.getParentFile().toPath(), "fake-codex-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "read -r _req3\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"data\":[]}}\\n'\n"
                + "read -r _req4\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"turn\":{\"id\":\"fake-turn-id\",\"items\":[],\"status\":\"inProgress\"}}}\\n'\n"
                + "read -r _req5 || exit 0\n"
                + "printf '%s\\n' \"$_req5\" > '" + markerFile.getAbsolutePath() + "'\n"
                + "printf '" + steerResponseLine + "\\n'\n"
                + "exec sleep 5\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);
        return script;
    }

    /**
     * Handshake identical to {@link #fakeCodexThatExitsAfterHandshake} plus the reasoning-effort {@code model/list}
     * probe (id 3, answered empty), but sleeps afterward instead of exiting — a real, connected, idle
     * (never-processing) session with no turn started, for testing the Mail-while-idle no-op path.
     */
    private File fakeCodexHandshakeThenSleep() throws IOException {
        File script = tempFileIn(tempDir, "fake-codex-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "read -r _req3\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"data\":[]}}\\n'\n"
                + "sleep 5\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);
        return script;
    }

    private static boolean noStoppedOrFailedEvent(List<AiProcessEvent> events) {
        return events.stream().noneMatch(e -> e instanceof StatusEvent se
                && (se.type() == StatusEventTypeEnum.STOPPED || se.type() == StatusEventTypeEnum.FAILED));
    }

    // ---- buildInitializeParams: shape confirmed by live probe against codex-cli 0.147.0 ----
    @Test
    void buildInitializeParamsHasClientInfoAndCapabilities() {
        JsonObject params = CodexAiProcessManager.buildInitializeParams("aicoder-netbeans", "AI Coder for NetBeans", "1.2");

        assertTrue(params.has("clientInfo"));
        JsonObject clientInfo = params.getAsJsonObject("clientInfo");
        assertEquals("aicoder-netbeans", clientInfo.get("name").getAsString());
        assertEquals("AI Coder for NetBeans", clientInfo.get("title").getAsString());
        assertEquals("1.2", clientInfo.get("version").getAsString());

        assertTrue(params.has("capabilities"), "capabilities object must be present even when empty");
    }

    // ---- buildThreadStartParams: cwd + the sandbox/approval combo that routes
    // approvals to the plugin, + the model (honored directly per live probe, unlike
    // OpenCode which needs a post-hoc config-option call) ----
    @Test
    void buildThreadStartParamsCarriesCwdSandboxApprovalPolicyAndModel() {
        JsonObject params = CodexAiProcessManager.buildThreadStartParams("/home/user/project", "gpt-5.6-luna");
        assertEquals("/home/user/project", params.get("cwd").getAsString());
        assertEquals("workspace-write", params.get("sandbox").getAsString());
        assertEquals("untrusted", params.get("approvalPolicy").getAsString());
        assertEquals("gpt-5.6-luna", params.get("model").getAsString());
    }

    @Test
    void buildThreadStartParamsOmitsModelWhenBlank() {
        JsonObject params = CodexAiProcessManager.buildThreadStartParams("/tmp", null);
        assertFalse(params.has("model"), "a null model must let Codex use its own default, not send an empty string");
        JsonObject params2 = CodexAiProcessManager.buildThreadStartParams("/tmp", "  ");
        assertFalse(params2.has("model"));
    }

    @Test
    void buildThreadStartParamsOmitsModelWhenAuto() {
        assertFalse(CodexAiProcessManager.buildThreadStartParams("/tmp", "auto").has("model"),
                    "auto must leave the model out, so Codex chooses its own rather than the global model");
        assertFalse(CodexAiProcessManager.buildThreadStartParams("/tmp", "Auto").has("model"));
    }

    @Test
    void buildThreadResumeParamsOmitsModelWhenAuto() {
        assertFalse(CodexAiProcessManager.buildThreadResumeParams("th_abc", "/tmp", "auto").has("model"));
    }

    // ---- buildThreadResumeParams: same routing combo, keyed by the stored thread id ----
    @Test
    void buildThreadResumeParamsCarriesThreadIdCwdSandboxApprovalPolicyAndModel() {
        JsonObject params = CodexAiProcessManager.buildThreadResumeParams("th_abc", "/home/user/project", "gpt-5.5");
        assertEquals("th_abc", params.get("threadId").getAsString());
        assertEquals("/home/user/project", params.get("cwd").getAsString());
        assertEquals("workspace-write", params.get("sandbox").getAsString());
        assertEquals("untrusted", params.get("approvalPolicy").getAsString());
        assertEquals("gpt-5.5", params.get("model").getAsString());
    }

    // ---- buildTurnStartParams ----
    @Test
    void buildTurnStartParamsCarriesThreadIdAndTextInput() {
        JsonObject params = CodexAiProcessManager.buildTurnStartParams("th_123", "hello codex", null);
        assertEquals("th_123", params.get("threadId").getAsString());
        JsonArray input = params.getAsJsonArray("input");
        assertEquals(1, input.size());
        JsonObject textInput = input.get(0).getAsJsonObject();
        assertEquals("text", textInput.get("type").getAsString());
        assertEquals("hello codex", textInput.get("text").getAsString());
    }

    // ---- buildTurnStartParams + effort ----
    @Test
    void buildTurnStartParamsOmitsEffortWhenNull() {
        JsonObject params = CodexAiProcessManager.buildTurnStartParams("th_123", "hello codex", null);
        assertFalse(params.has("effort"), "unset effort must stay out of turn/start");
    }

    @Test
    void buildTurnStartParamsOmitsEffortWhenBlank() {
        JsonObject params = CodexAiProcessManager.buildTurnStartParams("th_123", "hello codex", "  ");
        assertFalse(params.has("effort"), "blank effort must be treated as unset");
    }

    @Test
    void buildTurnStartParamsCarriesEffortWhenSet() {
        JsonObject params = CodexAiProcessManager.buildTurnStartParams("th_123", "hello codex", "high");
        assertEquals("high", params.get("effort").getAsString());
    }

    // ---- buildTurnInterruptParams: TurnInterruptParams requires BOTH ids (schema-confirmed) ----
    @Test
    void buildTurnInterruptParamsCarriesThreadIdAndTurnId() {
        JsonObject params = CodexAiProcessManager.buildTurnInterruptParams("th_123", "tu_456");
        assertEquals("th_123", params.get("threadId").getAsString());
        assertEquals("tu_456", params.get("turnId").getAsString());
    }

    // ---- extractThreadId: must read the nested camelCase thread.id, not a flat thread_id ----
    @Test
    void extractThreadIdReadsNestedThreadDotId() {
        // Real (trimmed) shape of a thread/start response, captured live against
        // codex-cli 0.147.0 — thread id is nested and camelCase, NOT a top-level
        // thread_id as codex exec's unrelated --json JSONL format uses.
        JsonObject result = json(
                "{\"thread\":{\"id\":\"01a01885-5fba-7932-a9bc-da38712890b6\",\"sessionId\":\"01a01885-5fba-7932-a9bc-da38712890b6\"},"
                + "\"model\":\"gpt-5.6-terra\"}");

        assertEquals("01a01885-5fba-7932-a9bc-da38712890b6", CodexAiProcessManager.extractThreadId(result));
    }

    @Test
    void extractThreadIdReturnsNullWhenThreadMissing() {
        JsonObject result = new JsonObject();
        result.addProperty("model", "gpt-5.6-terra");
        assertNull(CodexAiProcessManager.extractThreadId(result));
    }

    @Test
    void extractThreadIdReturnsNullWhenThreadIsNotAnObject() {
        JsonObject result = new JsonObject();
        result.add("thread", new JsonArray());
        assertNull(CodexAiProcessManager.extractThreadId(result));
    }

    @Test
    void extractThreadIdReturnsNullWhenIdFieldMissing() {
        JsonObject result = new JsonObject();
        JsonObject thread = new JsonObject();
        thread.addProperty("sessionId", "01a01885-5fba-7932-a9bc-da38712890b6");
        result.add("thread", thread);
        assertNull(CodexAiProcessManager.extractThreadId(result));
    }

    @Test
    void extractThreadIdReturnsNullOnNullResult() {
        assertNull(CodexAiProcessManager.extractThreadId(null));
    }

    @Test
    void extractThreadIdReturnsNullWhenIdIsJsonNull() {
        JsonObject result = new JsonObject();
        JsonObject thread = new JsonObject();
        thread.add("id", JsonNull.INSTANCE);
        result.add("thread", thread);
        assertNull(CodexAiProcessManager.extractThreadId(result));
    }

    // ---- extractTurnId: same nested shape, needed for turn/interrupt ----
    @Test
    void extractTurnIdReadsNestedTurnDotId() {
        JsonObject result = json("{\"threadId\":\"th_1\",\"turn\":{\"id\":\"tu_1\",\"items\":[],\"status\":\"inProgress\"}}");
        assertEquals("tu_1", CodexAiProcessManager.extractTurnId(result));
    }

    @Test
    void extractTurnIdReturnsNullWhenTurnMissing() {
        assertNull(CodexAiProcessManager.extractTurnId(new JsonObject()));
    }

    @Test
    void extractTurnIdReturnsNullOnNullResult() {
        assertNull(CodexAiProcessManager.extractTurnId(null));
    }

    // ---- extractReasoningEffort (read-back from thread/start and thread/resume) ----
    @Test
    void extractReasoningEffortReadsTopLevelFromThreadStart() {
        JsonObject result = json(
                "{\"thread\":{\"id\":\"th_1\"},\"model\":\"gpt-5.6-terra\",\"reasoningEffort\":\"high\"}");
        assertEquals("high", CodexAiProcessManager.extractReasoningEffort(result));
    }

    @Test
    void extractReasoningEffortFallsBackToThread() {
        JsonObject result = json("{\"thread\":{\"id\":\"th_1\",\"reasoningEffort\":\"medium\"}}");
        assertEquals("medium", CodexAiProcessManager.extractReasoningEffort(result));
    }

    @Test
    void extractReasoningEffortReturnsNullWhenAbsentOrBlank() {
        assertNull(CodexAiProcessManager.extractReasoningEffort(json("{\"thread\":{\"id\":\"th_1\"}}")));
        assertNull(CodexAiProcessManager.extractReasoningEffort(json("{\"reasoningEffort\":\"  \"}")));
        assertNull(CodexAiProcessManager.extractReasoningEffort(null));
    }

    // ---- model/list parsing ----
    @Test
    void findModelObjectMatchesByIdThenDeprecatedModelKey() {
        JsonObject result = json(
                "{\"data\":[{\"id\":\"gpt-5.6-terra\",\"b\":1},{\"model\":\"mini\"}]}");
        assertEquals("gpt-5.6-terra",
                     CodexAiProcessManager.findModelObject(result, "gpt-5.6-terra").get("id").getAsString());
        assertNotNull(CodexAiProcessManager.findModelObject(result, "mini"));
        assertNull(CodexAiProcessManager.findModelObject(result, "nope"));
        assertNull(CodexAiProcessManager.findModelObject(json("{\"data\":\"oops\"}"), "mini"));
        assertNull(CodexAiProcessManager.findModelObject(null, "mini"));
    }

    @Test
    void findModelObjectSkipsNonStringIdAndModelValues() {
        JsonObject result = json(
                "{\"data\":[{\"id\":{\"unexpected\":\"object\"}},"
                + "{\"id\":\"gpt-5.6-terra\"},"
                + "{\"id\":\"another\",\"model\":{\"unexpected\":\"object\"}}]}");
        assertNotNull(CodexAiProcessManager.findModelObject(result, "gpt-5.6-terra"),
                      "an object-valued id must be skipped rather than throwing, and must not shadow a later valid entry");
        assertNull(CodexAiProcessManager.findModelObject(result, "ghost"),
                   "an object-valued deprecated model key must be skipped rather than throwing");
        assertNull(CodexAiProcessManager.findModelObject(result, "no-such-model"));
    }

    @Test
    void extractSupportedReasoningEffortsReadsAndDedupes() {
        JsonObject m = json("{\"supportedReasoningEfforts\":["
                + "{\"reasoningEffort\":\"high\",\"description\":\"thorough\"},"
                + "{\"reasoningEffort\":\"high\"},{\"reasoningEffort\":\"low\"}]}");
        assertEquals(List.of("high", "low"), CodexAiProcessManager.extractSupportedReasoningEfforts(m));
        assertTrue(CodexAiProcessManager.extractSupportedReasoningEfforts(json("{}")).isEmpty());
        assertTrue(CodexAiProcessManager.extractSupportedReasoningEfforts(json("{\"supportedReasoningEfforts\":\"oops\"}")).isEmpty());
    }

    @Test
    void extractDefaultReasoningEffortReadsModelDefault() {
        assertEquals("high",
                     CodexAiProcessManager.extractDefaultReasoningEffort(json("{\"defaultReasoningEffort\":\"high\"}")));
        assertNull(CodexAiProcessManager.extractDefaultReasoningEffort(json("{}")));
        assertNull(CodexAiProcessManager.extractDefaultReasoningEffort(null));
    }

    // ---- start(): must refuse cleanly, never NPE, and never spawn a process itself ----
    @Test
    void startFailsWhenExecutableMissing() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));

        manager.start("/definitely/not/a/real/codex/binary", "gpt-5.6-terra");

        assertFalse(manager.isRunning());
        assertEquals(1, events.size());
        StatusEvent status = (StatusEvent) events.get(0);
        assertEquals(StatusEventTypeEnum.FAILED, status.type());
    }

    @Test
    void startFailsWhenNoSessionConfigured() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        // Deliberately no setCurrentSession() call.

        manager.start("/usr/bin/codex", "gpt-5.6-terra");

        assertFalse(manager.isRunning());
        assertEquals(1, events.size());
        assertEquals(StatusEventTypeEnum.FAILED, ((StatusEvent) events.get(0)).type());
    }

    // ---- sendPrompt: must return promptly, never block the calling (EDT) thread,
    // even though the handshake itself takes seconds — same guard OpenCode has. ----
    @Test
    void sendPromptReturnsPromptlyBeforeHandshakeCompletes() throws Exception {
        CountDownLatch handshakeStarted = new CountDownLatch(1);
        CountDownLatch handshakeGate = new CountDownLatch(1);

        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(e -> {
        }) {
            @Override
            public synchronized void start(String executablePath, String model) {
                running = true;
            }

            @Override
            protected void spawnAndHandshake(File workDir) throws Exception {
                handshakeStarted.countDown();
                handshakeGate.await(5, TimeUnit.SECONDS);
                throw new IOException("test-abort — intentional");
            }
        };
        manager.start("fake", "fake");

        long t0 = System.nanoTime();
        manager.sendPrompt("hello", new File(System.getProperty("java.io.tmpdir")), List.of());
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        assertTrue(handshakeStarted.await(2, TimeUnit.SECONDS), "handshake thread did not start within 2 s");
        assertTrue(elapsedMs < 500, "sendPrompt blocked for " + elapsedMs + " ms — would freeze the EDT");
        assertTrue(manager.isProcessing(), "processing must be true while the handshake is in flight");

        handshakeGate.countDown();
    }

    @Test
    void sendPromptWhenNotRunningIsRefusedWithInfoThenTurnCompleteOnceEach() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        // running is false — never started.
        assertDoesNotThrow(() -> manager.sendPrompt("hello", new File(System.getProperty("java.io.tmpdir")), List.of()));
        assertEquals(2, events.size(), "a refusal is exactly INFO then TurnComplete: " + events);
        assertTrue(events.get(0) instanceof StatusEvent info && info.type() == StatusEventTypeEnum.INFO
                && !info.text().isBlank(), "first the INFO carrying the reason: " + events.get(0));
        assertTrue(events.get(1) instanceof TurnCompleteEvent, "then the TurnCompleteEvent closing the UI's turn");
        assertFalse(manager.isProcessing());
    }

    // ---- stop(): safe to call repeatedly / when never started ----
    @Test
    void stopIsSafeWhenNeverStarted() {
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(e -> {
        });
        assertDoesNotThrow(manager::stop);
        assertFalse(manager.isRunning());
        assertNull(manager.threadId());
    }

    // ---- interrupt(): only acts while a turn is in flight, and only for Cancel ----
    @Test
    void interruptIsNoOpWhenNotProcessing() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.interrupt(InterruptTypeEnum.Cancel);
        assertTrue(events.isEmpty(), "interrupt with nothing in flight must not fire any event");
    }

    @Test
    void interruptMailIsNoOpWhenIdle() throws Exception {
        File script = fakeCodexHandshakeThenSleep();
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");

        // Drive the handshake directly (same package, protected method) rather than
        // via sendPrompt/sendTurn, so threadId/client get populated but processing
        // stays false and no turn is ever started.
        manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));
        awaitTrue(() -> manager.threadId() != null, "handshake completed");
        assertFalse(manager.isProcessing());
        events.clear();

        assertDoesNotThrow(() -> manager.interrupt(InterruptTypeEnum.Mail));
        assertTrue(noStoppedOrFailedEvent(events), "Mail while idle must not fire STOPPED or FAILED");
        assertFalse(manager.isProcessing());

        manager.stop();
    }

    @Test
    void interruptMailWhileProcessingAttemptsSteer() throws Exception {
        File marker = tempFileIn(tempDir, "codex-steer-marker-", "");
        File script = fakeCodexHandshakeTurnThenSteer(marker,
                                                      "{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{\"turnId\":\"fake-turn-id\"}}");
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");

        manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
        awaitTrue(() -> manager.currentTurnId() != null, "turn/start response processed, turn in flight");
        assertTrue(manager.isProcessing());
        events.clear();

        manager.interrupt(InterruptTypeEnum.Mail);

        awaitTrue(marker::exists, "turn/steer actually reached the app-server");
        // Give the response a moment to round-trip before asserting on post-state.
        Thread.sleep(100);
        assertTrue(noStoppedOrFailedEvent(events), "a successful steer must not cancel or fail the turn");
        assertTrue(manager.isProcessing(), "the turn must still be running — Mail steers, it does not interrupt");

        manager.stop();
    }

    @Test
    void interruptMailRefusedSteerDoesNotThrowOrCancelTheTurn() throws Exception {
        File marker = tempFileIn(tempDir, "codex-steer-marker-", "");
        // ActiveTurnNotSteerable (or any other refusal) surfaces as a plain JSON-RPC
        // error — TurnSteerResponse has no error field of its own to carry it, and
        // CodexJsonRpcClient does not parse `error.data` at all, so every refusal
        // reason is handled identically here.
        File script = fakeCodexHandshakeTurnThenSteer(marker,
                                                      "{\"jsonrpc\":\"2.0\",\"id\":5,\"error\":{\"code\":-32000,\"message\":\"active turn not steerable\"}}");
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");

        manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
        awaitTrue(() -> manager.currentTurnId() != null, "turn/start response processed, turn in flight");
        events.clear();

        assertDoesNotThrow(() -> manager.interrupt(InterruptTypeEnum.Mail));

        awaitTrue(marker::exists, "turn/steer was attempted despite the eventual refusal");
        Thread.sleep(100);
        assertTrue(noStoppedOrFailedEvent(events),
                   "a refused steer must not cancel or fail the turn — the message is left for the normal inbox flush");
        assertTrue(manager.isProcessing(), "a refused steer must leave the turn running, never escalate to Cancel");

        manager.stop();
    }

    @Test
    void interruptCancelWhileProcessingIsUnchangedByTheMailSteerAddition() throws Exception {
        File marker = tempFileIn(tempDir, "codex-interrupt-marker-", "");
        File script = fakeCodexHandshakeTurnThenSteer(
                marker, "{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{}}");
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");

        manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
        awaitTrue(() -> manager.currentTurnId() != null, "turn/start response processed, turn in flight");

        manager.interrupt(InterruptTypeEnum.Cancel);

        awaitTrue(() -> events.stream().anyMatch(e -> e instanceof StatusEvent se && se.type() == StatusEventTypeEnum.STOPPED),
                  "Cancel must still fire STOPPED exactly as before this change");
        assertFalse(manager.isProcessing(), "Cancel must still clear processing immediately, unlike Mail");
        awaitTrue(() -> {
            try {
                return Files.readString(marker.toPath()).contains("turn/interrupt");
            }
            catch (IOException ex) {
                return false;
            }
        }, "the fake process to finish capturing turn/interrupt");

        manager.stop();
    }

    // ---- resumeSession(): stores the request; the guard against the wrong id
    // format lives in CodexAiImplementation, not here (Codex thread ids have no
    // "ses_"-style prefix to check, unlike OpenCode) ----
    @Test
    void resumeSessionIgnoresBlankIds() {
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(e -> {
        });
        manager.resumeSession(null);
        manager.resumeSession("");
        manager.resumeSession("  ");
        assertNull(manager.pendingResumeThreadId);
    }

    @Test
    void resumeSessionStoresNonBlankId() {
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(e -> {
        });
        manager.resumeSession("th_stored");
        assertEquals("th_stored", manager.pendingResumeThreadId);
    }

    // ---- applyInitialEffortOption: clears an unsupported stored effort and fires
    // exactly one INFO event naming the model ----
    @Test
    void applyInitialEffortOptionClearsUnsupportedStoredEffortWithSingleInfoNamingTheModel() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setEffort("low");
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", settings));

        manager.applyInitialEffortOption("gpt-5.6-terra", List.of("high", "medium"));

        assertNull(settings.effort(), "unsupported stored effort must be cleared up front");
        List<StatusEvent> infos = events.stream()
                .filter(e -> e instanceof StatusEvent se && se.type() == StatusEventTypeEnum.INFO)
                .map(e -> (StatusEvent) e)
                .toList();
        assertEquals(1, infos.size(), "exactly one INFO event must be fired");
        assertTrue(infos.get(0).text().contains("gpt-5.6-terra"), "INFO event must name the model");
    }

    @Test
    void applyInitialEffortOptionClearsWhenNoCapabilityInfoProvided() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setEffort("low");
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", settings));

        manager.applyInitialEffortOption("gpt-5.6-terra", List.of());

        assertNull(settings.effort(), "no capability info means a stored effort cannot be honoured");
        assertEquals(1, events.stream()
                     .filter(e -> e instanceof StatusEvent se && se.type() == StatusEventTypeEnum.INFO).count());
    }

    @Test
    void applyInitialEffortOptionKeepsSupportedStoredEffortAndFiresNothing() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setEffort("high");
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", settings));

        manager.applyInitialEffortOption("gpt-5.6-terra", List.of("high", "low"));

        assertEquals("high", settings.effort(), "supported effort must be kept");
        assertTrue(events.isEmpty(), "no event when the stored effort is supported");
    }

    @Test
    void applyInitialEffortOptionNoOpWhenEffortUnset() {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));

        manager.applyInitialEffortOption("gpt-5.6-terra", List.of("high"));

        assertTrue(events.isEmpty(), "unset effort must never fire a validation event");
    }

    // ---- model/list probe during thread establishment: fires a
    // CodexReasoningEffortEvent carrying the capability data and caches it ----
    @Test
    void handshakeProbesModelListAndFiresReasoningEffortEvent() throws Exception {
        File script = tempFileIn(tempDir, "fake-codex-reasoning-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\",\"reasoningEffort\":\"medium\"}}\\n'\n"
                + "read -r _req3\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"data\":[{\"id\":\"fake-model\",\"supportedReasoningEfforts\":[{\"reasoningEffort\":\"high\"},{\"reasoningEffort\":\"low\"}],\"defaultReasoningEffort\":\"high\"}]}}\\n'\n"
                + "sleep 5\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);

        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        try {
            manager.start(script.getAbsolutePath(), "fake-model");
            manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));

            awaitTrue(() -> events.stream().anyMatch(e -> e instanceof CodexReasoningEffortEvent),
                      "reasoning-effort event after handshake");
            CodexReasoningEffortEvent ev = (CodexReasoningEffortEvent) events.stream()
                    .filter(e -> e instanceof CodexReasoningEffortEvent)
                    .findFirst().orElseThrow();
            assertEquals("fake-model", ev.model());
            assertEquals(List.of("high", "low"), ev.supportedEfforts());
            assertEquals("high", ev.defaultEffort());
            assertEquals("medium", ev.currentEffort(), "effort echoed by thread/start must reach the event");

            assertEquals(List.of("high", "low"), CodexReasoningEffortCatalog.supportedEffortsFor("fake-model"));
            assertTrue(events.stream().noneMatch(e -> e instanceof StatusEvent se
                    && se.type() == StatusEventTypeEnum.INFO), "unset stored effort must not fire validation INFO");
        }
        finally {
            CodexReasoningEffortCatalog.clear();
            manager.stop();
        }
    }

    // ---- regression guard: the clear in applyInitialEffortOption must be
    // observed by the onSessionEstablished callback (host.updateSessionSettings)
    // or the cleared value is lost on restart and the INFO repeats every session ----
    @Test
    void clearedEffortIsPersistedStateTheSessionEstablishedCallbackObserves() throws Exception {
        File script = tempFileIn(tempDir, "fake-codex-clear-persist-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "read -r _req3\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"data\":[]}}\\n'\n"
                + "sleep 5\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);

        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setEffort("high");
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", settings));
        List<String> persistedEffort = new ArrayList<>();
        manager.setOnSessionEstablished(() -> persistedEffort.add(settings.effort()));
        try {
            manager.start(script.getAbsolutePath(), "fake-model");
            manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));

            awaitTrue(() -> !persistedEffort.isEmpty(),
                      "session-established callback ran after the handshake");
            assertNull(persistedEffort.get(0),
                       "the session-established callback (host.updateSessionSettings) must observe the "
                       + "CLEARED effort — otherwise the clear is lost on restart and the INFO repeats "
                       + "every session");
            assertNull(settings.effort(), "stored effort must be cleared in the live settings");
        }
        finally {
            CodexReasoningEffortCatalog.clear();
            manager.stop();
        }
    }

    // ---- regression guard (Boss review 2026-09-19, codex optional): the
    // validation INFO fires exactly once across repeat handshakes — the clear is
    // applied synchronously, so a second handshake sees the effort already null.
    // A dedup flag, or a cleared-value loss, would change the count. ----
    @Test
    void repeatHandshakeFiresValidationInfoExactlyOnce() throws Exception {
        File script = tempFileIn(tempDir, "fake-codex-two-handshake-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "read -r _req3\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"data\":[]}}\\n'\n"
                + "sleep 5\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);

        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setEffort("high");
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", settings));
        try {
            manager.start(script.getAbsolutePath(), "fake-model");
            manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));
            manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));

            awaitTrue(() -> events.stream().filter(e -> e instanceof CodexReasoningEffortEvent).count() == 2,
                      "both handshakes' reasoning-effort probes");
            assertEquals(1, events.stream()
                         .filter(e -> e instanceof StatusEvent se && se.type() == StatusEventTypeEnum.INFO).count(),
                         "exactly one INFO across two back-to-back handshakes — the clear is read-and-done "
                         + "synchronously, so the second handshake sees effort already null");
            assertNull(settings.effort(), "the stored effort stays cleared across both handshakes");
        }
        finally {
            CodexReasoningEffortCatalog.clear();
            manager.stop();
        }
    }

    // ---- stored effort must reach the real turn/start request ----
    @Test
    void storedEffortFlowsIntoTheActualTurnStartRequest() throws Exception {
        File marker = tempFileIn(tempDir, "codex-effort-delivery-", ".txt");
        File script = tempFileIn(tempDir, "fake-codex-effort-delivery-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "read -r _req3\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"data\":[{\"id\":\"fake-model\",\"supportedReasoningEfforts\":[{\"reasoningEffort\":\"high\"},{\"reasoningEffort\":\"low\"}],\"defaultReasoningEffort\":\"high\"}]}}\\n'\n"
                + "read -r _req4\n"
                + "printf '%s\\n' \"$_req4\" >> '" + marker.getAbsolutePath() + "'\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"turn\":{\"id\":\"fake-turn-id\",\"items\":[],\"status\":\"inProgress\"}}}\\n'\n"
                + "sleep 5\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);

        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setEffort("high");
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", settings));
        try {
            manager.start(script.getAbsolutePath(), "fake-model");
            manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());

            awaitTrue(() -> manager.currentTurnId() != null, "turn/start response processed, turn in flight");
            awaitTrue(() -> marker.length() > 0, "real turn/start request captured");
            String request = Files.readString(marker.toPath(), StandardCharsets.UTF_8);
            assertTrue(request.contains("\"effort\":\"high\""),
                       "the session's stored effort must reach the actual turn/start params, got: " + request);
        }
        finally {
            CodexReasoningEffortCatalog.clear();
            manager.stop();
        }
    }

    @Test
    @Timeout(30)
    void spawnWithoutRegisteredRegistrarEmitsOneNoticeForNewAndResumedThreads() throws Exception {
        String notice = StatusMessageUtil.formatMcpToolsUnavailable("Codex");
        File script = fakeCodexHandshakeThenSleep();

        for (String resumeId : Arrays.asList(null, "th_previous")) {
            List<AiProcessEvent> events = new CopyOnWriteArrayList<>();
            TestableCodexAiProcessManager manager = new TestableCodexAiProcessManager(events::add);
            manager.setCurrentSession(newSession("notice-" + (resumeId == null ? "new" : "resume"),
                                                 new CodexSessionSettings()));
            manager.start(script.getAbsolutePath(), "fake-model");
            CodexAiMcpRegistrar savedRegistrar = manager.suspendRegistrarForTest();
            manager.pendingResumeThreadId = resumeId;
            try {
                manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));
                assertEquals(1, events.stream()
                             .filter(e -> e instanceof StatusEvent se && notice.equals(se.text()))
                             .count(), "one unavailable notice for " + (resumeId == null ? "thread/start" : "thread/resume"));
            }
            finally {
                manager.restoreRegistrarForTest(savedRegistrar);
                manager.stop();
            }
        }
    }

    @Test
    @Timeout(30)
    void spawnWithRegisteredRegistrarDoesNotEmitUnavailableNotice() throws Exception {
        List<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        TestableCodexAiProcessManager manager = new TestableCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("notice-live-endpoint", new CodexSessionSettings()));
        manager.start(fakeCodexHandshakeThenSleep().getAbsolutePath(), "fake-model");
        try {
            manager.spawnAndHandshake(new File(System.getProperty("java.io.tmpdir")));
            String notice = StatusMessageUtil.formatMcpToolsUnavailable("Codex");
            assertEquals(0, events.stream()
                         .filter(e -> e instanceof StatusEvent se && notice.equals(se.text()))
                         .count(), events.toString());
        }
        finally {
            manager.stop();
        }
    }

    // ---- isMcpActive: false until start() successfully registers a CodexAiMcpRegistrar ----
    @Test
    void isMcpActiveIsFalseBeforeStart() {
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(e -> {
        });
        assertFalse(manager.isMcpActive());
    }

    @Test
    void sessionMcpUrlUsesRoutingIdForCodex() throws Exception {
        CodexSessionSettings settings = new CodexSessionSettings();
        settings.setMcpRoutingId("route-1234");
        assertTrue(McpServerRegistry.register(new CodexAiMcpRegistrar("codex-url-test")).get(5, TimeUnit.SECONDS));
        try {
            String endpoint = McpServerRegistry.endpointUrlFor(AiTypeEnum.CODEX, settings.ensureMcpRoutingId());
            assertNotNull(endpoint);
            assertTrue(endpoint.endsWith("/mcp/codex/route-1234"), endpoint);
            assertTrue(CodexAiProcessManager.buildMcpConfigArgs(endpoint).stream()
                    .anyMatch(arg -> arg.contains(endpoint)), "Codex launch args must carry the session URL");
        }
        finally {
            McpServerRegistry.stopAll();
        }
    }

    // ---- buildMcpConfigArgs: per-invocation -c overrides, never written to config.toml
    // — no header-based credentials, since McpHookServer authenticates tools/call from
    // JSON-RPC arguments, not HTTP headers (confirmed by reading it) ----
    @Test
    void buildMcpConfigArgsReturnsEmptyForNullOrBlankUrl() {
        assertTrue(CodexAiProcessManager.buildMcpConfigArgs(null).isEmpty());
        assertTrue(CodexAiProcessManager.buildMcpConfigArgs("").isEmpty());
        assertTrue(CodexAiProcessManager.buildMcpConfigArgs("   ").isEmpty());
    }

    @Test
    void buildMcpConfigArgsCarriesUrlApprovalModeAndToolTimeout() {
        List<String> args = CodexAiProcessManager.buildMcpConfigArgs("http://127.0.0.1:1234/mcp/codex");

        assertEquals(6, args.size(), "three -c flag/value pairs");
        assertEquals("-c", args.get(0));
        assertEquals("mcp_servers." + CodexAiProcessManager.MCP_SERVER_NAME + ".url=\"http://127.0.0.1:1234/mcp/codex\"",
                     args.get(1));
        assertEquals("-c", args.get(2));
        // "approve", not "auto": with "auto" a live run prompted for every tool call,
        // including read-only ones, because these tools carry no annotations for it to
        // decide from. Valid values are auto/prompt/writes/approve.
        assertEquals("mcp_servers." + CodexAiProcessManager.MCP_SERVER_NAME + ".default_tools_approval_mode=\"approve\"",
                     args.get(3));
        assertEquals("-c", args.get(4));
        assertEquals("mcp_servers." + CodexAiProcessManager.MCP_SERVER_NAME + ".tool_timeout_sec="
                + TimeUnit.MILLISECONDS.toSeconds(CodexTimeoutEnum.MCP_TOOL_TIMEOUT_MILLIS.millis()), args.get(5));
    }

    // ---- extractModel: thread/start echoes the applied model back as a top-level
    // result.model (live-probe confirmed) — used to detect a silent model mismatch ----
    @Test
    void extractModelReadsTopLevelModel() {
        JsonObject result = json("{\"thread\":{\"id\":\"th_1\"},\"model\":\"gpt-5.6-luna\"}");
        assertEquals("gpt-5.6-luna", CodexAiProcessManager.extractModel(result));
    }

    @Test
    void extractModelReturnsNullWhenMissingOrNullResult() {
        assertNull(CodexAiProcessManager.extractModel(new JsonObject()));
        assertNull(CodexAiProcessManager.extractModel(null));
        JsonObject result = new JsonObject();
        result.add("model", JsonNull.INSTANCE);
        assertNull(CodexAiProcessManager.extractModel(result));
    }

    // ---- Crash handling: a Codex death must be visible (EXITED) and must not
    // leave the session permanently "busy" for the next prompt ----
    @Test
    void processCrashAfterHandshakeReportsExitedAndClearsConnectionState() throws Exception {
        File script = fakeCodexThatExitsAfterHandshake(7);
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));

        manager.start(script.getAbsolutePath(), "fake-model");
        // stop() in finally: when an assertion below fails, skipping it leaves this manager's client and its
        // codex-notify/codex-dispatch threads alive, which then fails CodexJsonRpcClientTest's JVM-wide
        // thread check as well and hides which test actually broke.
        try {
            crashAfterHandshakeAssertions(manager, events);
        }
        finally {
            manager.stop();
        }
    }

    private static void crashAfterHandshakeAssertions(CodexAiProcessManager manager,
                                                      CopyOnWriteArrayList<AiProcessEvent> events) throws Exception {
        assertTrue(manager.isRunning());

        manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());

        awaitTrue(() -> events.stream().anyMatch(e -> e instanceof StatusEvent se && se.type() == StatusEventTypeEnum.EXITED),
                  "EXITED status event after the fake process exits nonzero");
        StatusEvent exited = (StatusEvent) events.stream()
                .filter(e -> e instanceof StatusEvent se && se.type() == StatusEventTypeEnum.EXITED)
                .findFirst().orElseThrow();
        assertTrue(exited.text().contains("Codex"), "EXITED message should name Codex: " + exited.text());
        assertTrue(exited.text().contains("7"), "EXITED message should carry the exit code: " + exited.text());

        // Connection state must not be left dangling so a second sendPrompt would
        // take the dead sendTurn path instead of re-handshaking, and processing
        // must not be stuck true forever.
        awaitTrue(() -> manager.client() == null, "client cleared after crash");
        assertNull(manager.appServerHandler(), "appServerHandler cleared after crash");
        assertNull(manager.threadId(), "threadId cleared after crash");
        assertFalse(manager.isProcessing(), "processing must not stay stuck true after a crash");
    }

    /**
     * Codex dying in the instant between answering {@code thread/start} and the handshake publishing its connection.
     * The exit callback runs first — reports EXITED and clears state while the connection is not yet published — so the
     * handshake must not then publish a connection to the dead process: that leaked its executor threads, sent the
     * queued prompt down a dead pipe (a second closing status, FAILED after EXITED) and made every later prompt reuse
     * the dead connection instead of re-handshaking. The handshake is held at the publish point so the exit wins every
     * time, not just under load.
     */
    @Test
    void processExitBeforeHandshakePublishes_deadConnectionIsClosedNotPublished() throws Exception {
        File script = fakeCodexThatExitsAfterHandshake(7);
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        HeldHandshakeManager manager = new HeldHandshakeManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");
        try {
            manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
            manager.awaitHeld();
            awaitTrue(() -> statusCount(events, StatusEventTypeEnum.EXITED) == 1,
                      "EXITED from the exit callback while the handshake is held");

            manager.releaseAndJoinHeld();

            assertNull(manager.client(), "a connection to the dead process must not be published");
            assertNull(manager.appServerHandler());
            assertNull(manager.threadId());
            assertFalse(manager.isProcessing(), "the turn must not stay processing");
            assertTrue(manager.clients.get(0).isClosed(),
                       "the unpublished connection must be closed, or its executor threads leak");
            assertEquals(1, statusCount(events, StatusEventTypeEnum.EXITED));
            assertEquals(0, statusCount(events, StatusEventTypeEnum.FAILED),
                         "EXITED already closed the turn; a FAILED as well would be a second closing status: " + events);
        }
        finally {
            manager.release.countDown();
            manager.stop();
        }
    }

    /**
     * Stop pressed while the first prompt's handshake is still running, the process staying alive. STOPPED closes the
     * turn, so the handshake must not then send the prompt as a turn anyway — it used to, starting work the user had
     * just stopped. The live connection is still published: the session stays usable for the next prompt.
     */
    @Test
    void stopDuringHandshake_keepsTheConnection_butNeverSendsTheStoppedPrompt() throws Exception {
        File script = fakeCodexHandshakeThenSleep();
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        HeldHandshakeManager manager = new HeldHandshakeManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");
        try {
            manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
            manager.awaitHeld();

            manager.interrupt(InterruptTypeEnum.Cancel);
            manager.releaseAndJoinHeld();

            assertEquals(1, statusCount(events, StatusEventTypeEnum.STOPPED));
            assertEquals(0, statusCount(events, StatusEventTypeEnum.FAILED), "STOPPED already closed the turn: " + events);
            // The fake never answers turn/start, so a prompt sent as a turn would leave this true.
            assertFalse(manager.isProcessing(), "the stopped prompt must not have been sent as a turn");
            assertNotNull(manager.client(), "the live connection is kept for the next prompt");
        }
        finally {
            manager.release.countDown();
            manager.stop();
        }
    }

    /**
     * The session was stopped and restarted, and a new prompt is in flight, while the first prompt's handshake was
     * still running. When that stale handshake finally fails it must report nothing — its turn ended with the stop —
     * and must not clear the new turn's processing flag, which would let a third prompt in while the second is still
     * running.
     */
    @Test
    void staleHandshakeAfterRestart_reportsNothing_andLeavesTheNewTurnProcessing() throws Exception {
        File script = fakeCodexHandshakeThenSleep();
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        HeldHandshakeManager manager = new HeldHandshakeManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");
        try {
            File workDir = new File(System.getProperty("java.io.tmpdir"));
            manager.sendPrompt("first", workDir, List.of());
            manager.awaitHeld();

            manager.stop();
            manager.start(script.getAbsolutePath(), "fake-model");
            manager.sendPrompt("second", workDir, List.of());
            awaitTrue(() -> manager.threads.size() == 2, "the second prompt's handshake");
            manager.threads.get(1).join(10_000);
            assertTrue(manager.isProcessing(), "the second prompt is in flight");

            manager.releaseAndJoinHeld();

            assertEquals(0, statusCount(events, StatusEventTypeEnum.FAILED),
                         "the first turn ended with the stop; a FAILED now would close the second turn: " + events);
            assertTrue(manager.isProcessing(), "the stale handshake must not clear the second turn's processing");
            assertTrue(manager.clients.get(0).isClosed(), "the stale connection must be closed");
            assertSame(manager.clients.get(1), manager.client(), "the second prompt's connection stays published");
        }
        finally {
            manager.release.countDown();
            manager.stop();
        }
    }

    /**
     * Codex's output ends after it answers {@code thread/start}, before the handshake publishes, while the process
     * itself stays alive — so there is no exit to report anything. The handshake must not publish a connection nothing
     * can ever be read from: a turn sent on it never gets a response, leaving the session processing forever with no
     * closing status. It must close the connection, kill and detach from the process, and report exactly one FAILED.
     */
    @Test
    void outputEndsBeforeHandshakePublishes_processAlive_failsOnceAndPublishesNothing() throws Exception {
        File script = fakeCodexThatClosesOutputAfterHandshake();
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        HeldHandshakeManager manager = new HeldHandshakeManager(events::add);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");
        try {
            manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
            manager.awaitHeld();
            awaitTrue(() -> manager.clients.get(0).isStreamEnded(), "end of Codex's output while the handshake is held");

            manager.releaseAndJoinHeld();

            assertNull(manager.client(), "a connection nothing can be read from must not be published");
            assertFalse(manager.isProcessing(), "the turn must not stay processing");
            assertTrue(manager.clients.get(0).isClosed(), "the unpublished connection must be closed");
            assertNull(manager.process(), "detached from the killed process, so its exit is stale and adds no EXITED");
            assertEquals(1, statusCount(events, StatusEventTypeEnum.FAILED), "exactly one closing status: " + events);
            assertEquals(0, statusCount(events, StatusEventTypeEnum.EXITED), events.toString());
        }
        finally {
            manager.release.countDown();
            manager.stop();
        }
    }

    /**
     * Answers the handshake like {@link #fakeCodexThatExitsAfterHandshake}, then closes its stdout but keeps running —
     * Codex's output ends with no process exit to report it.
     */
    private File fakeCodexThatClosesOutputAfterHandshake() throws IOException {
        File script = tempFileIn(tempDir, "fake-codex-", ".sh");
        String body = "#!/bin/sh\n"
                + "read -r _req1\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"userAgent\":\"fake\",\"codexHome\":\"/tmp\"}}\\n'\n"
                + "read -r _notif\n"
                + "read -r _req2\n"
                + "printf '{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"thread\":{\"id\":\"fake-thread-id\"},\"model\":\"fake-model\"}}\\n'\n"
                + "exec 1>&-\n"
                // Long enough to outlast the test: an early exit would clean up after a wrongly published
                // connection and let the test pass without the fix.
                + "sleep 60\n";
        Files.writeString(script.toPath(), body, StandardCharsets.UTF_8);
        script.setExecutable(true);
        return script;
    }

    /**
     * Codex crashes right after answering, and the handshake reaches its publish point after the process is dead and
     * its output ended but before the process's exit callback has run. That is a crash, not a hang: it must be reported
     * once as EXITED, with the exit code, not as a FAILED "stopped responding" that hides the exit and leaves its later
     * callback stale. The exit callback is held back so this ordering happens every run.
     */
    @Test
    void crashSeenByTheHandshakeBeforeItsExitCallback_isReportedOnceAsExited() throws Exception {
        File script = fakeCodexThatExitsAfterHandshake(7);
        CopyOnWriteArrayList<AiProcessEvent> events = new CopyOnWriteArrayList<>();
        HeldHandshakeManager manager = new HeldHandshakeManager(events::add);
        manager.exitCallbackGate = new CountDownLatch(1);
        manager.setCurrentSession(newSession("s1", new CodexSessionSettings()));
        manager.start(script.getAbsolutePath(), "fake-model");
        try {
            manager.sendPrompt("hi", new File(System.getProperty("java.io.tmpdir")), List.of());
            manager.awaitHeld();
            awaitTrue(() -> manager.clients.get(0).isStreamEnded()
                    && manager.process() != null && !manager.process().isAlive(),
                      "the process to have died, its exit not yet handled");

            manager.releaseAndJoinHeld();

            assertEquals(1, statusCount(events, StatusEventTypeEnum.EXITED), "the crash is reported: " + events);
            assertTrue(events.stream().anyMatch(e -> e instanceof StatusEvent se
                    && se.type() == StatusEventTypeEnum.EXITED && se.text().contains("7")),
                       "with its exit code: " + events);
            assertEquals(0, statusCount(events, StatusEventTypeEnum.FAILED), "and only once: " + events);
            assertNull(manager.client(), "no connection to the dead process is published");
            assertTrue(manager.clients.get(0).isClosed(), "and its connection is closed");
            assertFalse(manager.isProcessing());
        }
        finally {
            manager.exitCallbackGate.countDown();
            manager.release.countDown();
            manager.stop();
        }
    }

    /**
     * Holds the FIRST handshake at the publish point until released, so a test can make an exit, a Stop or a restart
     * happen in exactly that window; later handshakes run straight through.
     */
    private final class HeldHandshakeManager extends TrackedCodexAiProcessManager {

        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final List<CodexJsonRpcClient> clients = new CopyOnWriteArrayList<>();
        final List<Thread> threads = new CopyOnWriteArrayList<>();

        HeldHandshakeManager(AiProcessEventListener l) {
            super(l);
        }

        @Override
        void beforeHandshakePublish(CodexJsonRpcClient c) {
            clients.add(c);
            threads.add(Thread.currentThread());
            if (threads.size() == 1) {
                held.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        /**
         * When set, the process's own onExit callback waits for it, so a test can have the handshake see a crash before
         * that callback has handled it. Calls made from a handshake thread are never held.
         */
        volatile CountDownLatch exitCallbackGate;

        @Override
        void handleProcessExit(Process dead) {
            CountDownLatch gate = exitCallbackGate;
            if (gate != null && !threads.contains(Thread.currentThread())) {
                try {
                    gate.await(10, TimeUnit.SECONDS);
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            super.handleProcessExit(dead);
        }

        Process process() {
            synchronized (this) {
                return currentProcess;
            }
        }

        void awaitHeld() throws InterruptedException {
            assertTrue(held.await(10, TimeUnit.SECONDS), "the handshake must reach the publish point");
        }

        void releaseAndJoinHeld() throws InterruptedException {
            release.countDown();
            threads.get(0).join(10_000);
            assertFalse(threads.get(0).isAlive(), "the held handshake thread must finish");
        }
    }

    /**
     * Closing the JSON-RPC pipe can release the fake shell's next read and let it write a marker before it exits.
     * Retain process handles before stop clears them, and join handshake workers before JUnit removes the temp dir.
     */
    private class TrackedCodexAiProcessManager extends CodexAiProcessManager {

        private final List<Process> processes = new CopyOnWriteArrayList<>();
        private final List<Thread> handshakes = new CopyOnWriteArrayList<>();
        private final Thread testThread = Thread.currentThread();

        TrackedCodexAiProcessManager(AiProcessEventListener listener) {
            super(listener);
            managers.add(this);
        }

        private void rememberProcess() {
            synchronized (this) {
                if (currentProcess != null && !processes.contains(currentProcess)) {
                    processes.add(currentProcess);
                }
            }
        }

        @Override
        protected void spawnAndHandshake(File workDir) throws Exception {
            if (Thread.currentThread() != testThread) {
                handshakes.add(Thread.currentThread());
            }
            try {
                super.spawnAndHandshake(workDir);
            }
            finally {
                rememberProcess();
            }
        }

        @Override
        public void stop() {
            rememberProcess();
            super.stop();
        }

        @Override
        void handleProcessExit(Process dead) {
            if (!processes.contains(dead)) {
                processes.add(dead);
            }
            super.handleProcessExit(dead);
        }

        void awaitStopped() throws InterruptedException {
            for (Thread handshake : handshakes) {
                handshake.join(10_000);
                assertFalse(handshake.isAlive(), "the handshake must finish before temp-dir cleanup");
            }
            for (Process process : processes) {
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    assertTrue(process.waitFor(5, TimeUnit.SECONDS),
                               "the fake Codex process must exit before temp-dir cleanup");
                }
            }
        }
    }

    private static long statusCount(List<AiProcessEvent> events, StatusEventTypeEnum type) {
        return events.stream().filter(e -> e instanceof StatusEvent se && se.type() == type).count();
    }

    @Test
    void onHandlerDisconnectedClearsProcessingAndConnectionState() throws Exception {
        TestableCodexAiProcessManager manager = new TestableCodexAiProcessManager(e -> {
        });
        manager.forceState(true, false, null);

        manager.onHandlerDisconnected();

        assertFalse(manager.isProcessing());
        assertNull(manager.client());
        assertNull(manager.appServerHandler());
        assertNull(manager.threadId());
        assertNull(manager.currentTurnId());
    }

    @Test
    void handleProcessExitIgnoresStaleExitFromSupersededProcess() throws Exception {
        List<AiProcessEvent> events = new ArrayList<>();
        CodexAiProcessManager manager = new TrackedCodexAiProcessManager(events::add);

        Process real = new ProcessBuilder("sh", "-c", "exit 3").start();
        real.waitFor(5, TimeUnit.SECONDS);
        // currentProcess deliberately left at its default (null) — not `real` — so
        // handleProcessExit's staleness guard (currentProcess != dead) must reject it.
        manager.handleProcessExit(real);

        assertTrue(events.isEmpty(), "a stale/superseded process exit must not fire any event");
    }

    @Test
    void handleProcessExitSuppressedWhenCancelledByUser() throws Exception {
        List<AiProcessEvent> events = new ArrayList<>();
        TestableCodexAiProcessManager manager = new TestableCodexAiProcessManager(events::add);
        Process real = new ProcessBuilder("sh", "-c", "exit 9").start();
        real.waitFor(5, TimeUnit.SECONDS);
        manager.forceState(false, true, real);

        manager.handleProcessExit(real);

        assertTrue(events.isEmpty(), "a user-initiated stop must not report EXITED for the same death");
    }

    /**
     * {@code processing}/{@code cancelledByUser}/{@code currentProcess} are {@code protected} on the base class in a
     * different package — a subclass (even a test-only one) can set them from its own code, a plain top-level test
     * class cannot. Exists purely to simulate "a turn was in flight" / "the user pressed stop" without driving a real
     * handshake for tests that only care about {@code handleProcessExit}/{@code onHandlerDisconnected}'s own logic.
     */
    private final class TestableCodexAiProcessManager extends TrackedCodexAiProcessManager {

        TestableCodexAiProcessManager(AiProcessEventListener l) {
            super(l);
        }

        void forceState(boolean processingVal, boolean cancelledVal, Process proc) {
            processing = processingVal;
            cancelledByUser = cancelledVal;
            currentProcess = proc;
        }

    }
}
