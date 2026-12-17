package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.ConfirmEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.locking.LockManager;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExternalToolAdapterTest {

    private static final String SESSION_ID = "external-session";
    private static final List<String> NO_ROOTS = List.of();

    private ExecutorService pool;
    private ExternalToolAdapter adapter;
    private McpHookServer server;
    private FakeSession session;
    /**
     * Holds every slow handler until the test ends, so one cannot finish by accident.
     */
    private final CountDownLatch releaseSlow = new CountDownLatch(1);
    /**
     * How many slow handlers actually started, so a "timed out" answer is known to be a real timeout.
     */
    private final AtomicInteger slowStarts = new AtomicInteger();

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(2);
        adapter = new ExternalToolAdapter(key -> pool, 2_000L, 2_000L);
        server = new McpHookServer(0);
        session = new FakeSession(SESSION_ID);
    }

    /**
     * Every pool a test gets from {@link #freshPool}. Pools that the adapter discards are shut down by the adapter, and
     * shutting one down again is harmless.
     */
    private final List<ExecutorService> createdPools = new ArrayList<>();

    @AfterEach
    void tearDown() {
        releaseSlow.countDown();
        pool.shutdownNow();
        createdPools.forEach(ExecutorService::shutdownNow);
    }

    /**
     * A new pool for each call, as production makes. A pool that the adapter discards stays shut down, so a later call
     * gets a working pool rather than a dead one.
     */
    private ExecutorService freshPool(int threads) {
        ExecutorService fresh = Executors.newFixedThreadPool(threads);
        createdPools.add(fresh);
        return fresh;
    }

    @Test
    void aReadReturnsTheTextTheHandlerSent() {
        ExternalToolSpec tool = readTool(text("query", true));

        String result = run(tool, args("query", "x"), request -> "{\"text\":\"found it\"}");

        assertEquals("found it", result);
    }

    @Test
    void actionAsksBeforeRunningAndReturnsText() {
        ExternalToolSpec tool = actionTool();
        AtomicInteger calls = new AtomicInteger();
        FakeSession allowed = new FakeSession(SESSION_ID, event -> {
                                          if (event instanceof ConfirmEvent confirm) {
                                              assertEquals("demo_change (Demo)", confirm.toolName());
                                              assertFalse(confirm.requireExplicitApproval());
                                              assertTrue(confirm.displayText().contains("Change something"));
                                              assertTrue(confirm.displayText().contains("query: hello"));
                                              assertNull(confirm.filePath());
                                              confirm.response().complete(PermissionDecision.allowed());
                                          }
                                      });
        String result = adapter.call(server, allowed, "Demo", descriptor(tool), tool, args("query", "hello"),
                                     r -> {
                                         calls.incrementAndGet();
                                         return "{\"text\":\"done\"}";
                                     }, NO_ROOTS);
        assertEquals("done", result);
        assertEquals(1, calls.get());
    }

    @Test
    void deniedActionNeverRunsHandler() {
        ExternalToolSpec tool = actionTool();
        AtomicInteger calls = new AtomicInteger();
        FakeSession denied = new FakeSession(SESSION_ID, event -> {
                                         if (event instanceof ConfirmEvent confirm) {
                                             confirm.response().complete(PermissionDecision.denied("not now"));
                                         }
                                     });
        String result = adapter.call(server, denied, "Demo", descriptor(tool), tool, args("query", "x"),
                                     r -> {
                                         calls.incrementAndGet();
                                         return "{\"text\":\"done\"}";
                                     }, NO_ROOTS);
        assertEquals("Error: the user denied demo_change: not now", result);
        assertEquals(0, calls.get());
    }

    @Test
    void actionCannotReturnProposal() {
        ExternalToolSpec tool = actionTool();
        FakeSession allowed = new FakeSession(SESSION_ID, event -> {
                                          if (event instanceof ConfirmEvent confirm) {
                                              confirm.response().complete(PermissionDecision.allowed());
                                          }
                                      });
        assertEquals("Error: demo_change returned an invalid response",
                     adapter.call(server, allowed, "Demo", descriptor(tool), tool, args("query", "x"),
                                  r -> "{\"proposal\":{\"edits\":[]}}", NO_ROOTS));
    }

    @Test
    void actionSuspendsAfterFirstTimeout() {
        ExternalToolSpec tool = actionTool();
        FakeSession allowed = new FakeSession(SESSION_ID, event -> {
                                          if (event instanceof ConfirmEvent confirm) {
                                              confirm.response().complete(PermissionDecision.allowed());
                                          }
                                      });
        ExternalToolAdapter quick = new ExternalToolAdapter(key -> pool, 2_000L, 500L);
        assertEquals("Error: demo_change timed out",
                     quick.call(server, allowed, "Demo", descriptor(tool), tool, args("query", "x"),
                                r -> slowReply(), NO_ROOTS));
        assertEquals(1, slowStarts.get());
        assertEquals("Error: demo_change is suspended after repeated timeouts",
                     quick.call(server, allowed, "Demo", descriptor(tool), tool, args("query", "x"),
                                r -> "{\"text\":\"done\"}", NO_ROOTS));
    }

    private static ExternalToolSpec actionTool() {
        return new ExternalToolSpec("change", "Change something", ExternalToolKind.ACTION, List.of(text("query", true)));
    }

    @Test
    void theHandlerReceivesTheEnvelopeAndNeverTheSessionId() {
        ExternalToolSpec tool = readTool(text("query", true));
        AtomicInteger seen = new AtomicInteger();
        StringBuilder request = new StringBuilder();

        run(tool, args("query", "x"), r -> {
        seen.incrementAndGet();
        request.append(r);
        return "{\"text\":\"ok\"}";
    });

        assertEquals(1, seen.get());
        assertTrue(request.toString().contains("\"aicoderTools\":1"), request.toString());
        assertTrue(request.toString().contains("\"tool\":\"lookup\""), request.toString());
        assertTrue(request.toString().contains("\"ext\":{}"), request.toString());
        assertFalse(request.toString().contains(SESSION_ID), request.toString());
    }

    @Test
    void anUnknownArgumentIsRefusedBeforeTheHandlerRuns() {
        ExternalToolSpec tool = readTool(text("query", true));
        AtomicInteger calls = new AtomicInteger();

        JsonObject input = args("query", "x");
        input.addProperty("bogus", "y");
        String result = run(tool, input, r -> {
                        calls.incrementAndGet();
                        return "{\"text\":\"ok\"}";
                    });

        assertEquals("Error: unknown argument bogus", result);
        assertEquals(0, calls.get());
    }

    @Test
    void aMissingRequiredArgumentIsRefused() {
        ExternalToolSpec tool = readTool(text("query", true));

        String result = run(tool, new JsonObject(), r -> "{\"text\":\"ok\"}");

        assertEquals("Error: query is required", result);
    }

    @Test
    void aFilePathOutsideTheProjectIsRefusedBeforeTheHandlerRuns(@TempDir Path project, @TempDir Path elsewhere)
            throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        Path outside = elsewhere.resolve("secret.txt");
        Files.writeString(outside, "outside");
        ExternalToolSpec tool = readTool(filePath("file"));
        AtomicInteger calls = new AtomicInteger();

        String result = run(tool, args("file", outside.toString()), r -> {
                        calls.incrementAndGet();
                        return "{\"text\":\"ok\"}";
                    });

        assertTrue(result.startsWith("Access denied"), result);
        assertEquals(0, calls.get());
    }

    @Test
    void aFileInsideTheProjectReachesTheHandlerAsItsRealPath(@TempDir Path project) throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        Path inside = project.resolve("inside.txt");
        Files.writeString(inside, "inside");
        ExternalToolSpec tool = readTool(filePath("file"));
        StringBuilder request = new StringBuilder();

        String result = run(tool, args("file", inside.toString()), r -> {
                        request.append(r);
                        return "{\"text\":\"read\"}";
                    });

        assertEquals("read", result);
        assertTrue(request.toString().contains(inside.toRealPath().toString()), request.toString());
    }

    @Test
    void aHandlerThatTimesOutThreeTimesIsSuspendedUntilReset() {
        pool.shutdownNow();
        pool = Executors.newFixedThreadPool(2);
        adapter = new ExternalToolAdapter(key -> pool, 750L, 750L);
        ExternalToolSpec tool = readTool(text("query", true));

        for (int i = 0; i < 3; i++) {
            assertEquals("Error: demo_lookup timed out", run(tool, args("query", "x"), r -> slowReply()));
        }
        assertEquals(3, slowStarts.get(), "each of the three handlers started before its timeout");
        assertEquals("Error: demo_lookup is suspended after repeated timeouts",
                     run(tool, args("query", "x"), r -> "{\"text\":\"ok\"}"));

        adapter.resetSuspension(ExternalToolAdapter.wireName(descriptor(tool), tool));
        String afterReset = run(tool, args("query", "x"), r -> "{\"text\":\"ok\"}");
        assertFalse(afterReset.contains("suspended"), afterReset);
    }

    @Test
    void aWriteProposalNamingAFileThatWasNotAnArgumentIsRefused(@TempDir Path project) throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        Path target = project.resolve("target.txt");
        Path other = project.resolve("other.txt");
        Files.writeString(target, "a");
        Files.writeString(other, "a");
        ExternalToolSpec tool = writeTool(filePath("target"));

        JsonObject edit = new JsonObject();
        edit.addProperty("filePath", other.toString());
        edit.addProperty("oldString", "a");
        edit.addProperty("newString", "b");
        JsonArray edits = new JsonArray();
        edits.add(edit);
        JsonObject proposal = new JsonObject();
        proposal.add("edits", edits);
        JsonObject reply = new JsonObject();
        reply.add("proposal", proposal);

        String result = run(tool, args("target", target.toString()), r -> reply.toString());

        assertEquals("Error: the proposal names a file that is not an argument of this call", result);
        assertEquals("a", Files.readString(other));
    }

    @Test
    void aReplyThatIsNotJsonIsReportedAsInvalid() {
        ExternalToolSpec tool = readTool(text("query", true));

        assertEquals("Error: demo_lookup returned an invalid response",
                     run(tool, args("query", "x"), r -> "not json"));
    }

    @Test
    void aReplyWithADuplicateKeyIsReportedAsInvalid() {
        ExternalToolSpec tool = readTool(text("query", true));

        assertEquals("Error: demo_lookup returned an invalid response",
                     run(tool, args("query", "x"), r -> "{\"text\":\"a\",\"text\":\"b\"}"));
    }

    @Test
    void responseIgnoresUnknownTopLevelFieldsButRejectsAmbiguousVariants() {
        ExternalToolSpec tool = readTool(text("query", true));
        assertEquals("ok", run(tool, args("query", "x"), r -> "{\"text\":\"ok\",\"future\":1}"));
        assertEquals("Error: nope", run(tool, args("query", "x"), r -> "{\"error\":\"nope\",\"future\":1}"));
        assertEquals("Error: demo_lookup returned an invalid response",
                     run(tool, args("query", "x"), r -> "{\"text\":\"ok\",\"proposal\":{},\"future\":1}"));
    }

    @Test
    void proposalAndEditIgnoreUnknownFields(@TempDir Path project) throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        Path target = project.resolve("target.txt");
        Path other = project.resolve("other.txt");
        Files.writeString(target, "a");
        Files.writeString(other, "a");
        ExternalToolSpec tool = writeTool(filePath("target"));
        JsonObject edit = new JsonObject();
        edit.addProperty("filePath", other.toString());
        edit.addProperty("oldString", "a");
        edit.addProperty("newString", "b");
        edit.addProperty("future", true);
        JsonArray edits = new JsonArray();
        edits.add(edit);
        JsonObject proposal = new JsonObject();
        proposal.add("edits", edits);
        proposal.addProperty("future", true);
        JsonObject reply = new JsonObject();
        reply.add("proposal", proposal);
        reply.addProperty("future", true);
        assertEquals("Error: the proposal names a file that is not an argument of this call",
                     run(tool, args("target", target.toString()), r -> reply.toString()));
    }

    @Test
    void oversizedResultFallsBackWhenSpoolingHasNoSession() {
        String text = "x".repeat(ExternalToolAdapter.MAX_RESULT_BYTES + 1);
        assertEquals("Error: the result is too large (over 256 KB); ask for less",
                     ExternalToolAdapter.readResult(text, null));
    }

    @Test
    void aHandlerErrorIsShownAsAnErrorMessage() {
        ExternalToolSpec tool = readTool(text("query", true));

        assertEquals("Error: no index",
                     run(tool, args("query", "x"), r -> "{\"error\":\"no index\"}"));
    }

    @Test
    void aRestrictedSessionSendsItsOwnRootsToTheHandler(@TempDir Path project) throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        ExternalToolSpec tool = readTool(text("query", true));
        StringBuilder request = new StringBuilder();

        String result = adapter.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"), r -> {
                                 request.append(r);
                                 return "{\"text\":\"ok\"}";
                             });

        assertEquals("ok", result);
        assertTrue(request.toString().contains(project.toRealPath().toString()), request.toString());
    }

    @Test
    void aCallThatFindsItsPluginsThreadsBusyIsRefusedAtOnceAndNotBlamedOnTheTool() throws Exception {
        ExecutorService single = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                                                        new SynchronousQueue<>(), new ThreadPoolExecutor.AbortPolicy());
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            ExternalToolAdapter busy = new ExternalToolAdapter(key -> single, 5_000L, 5_000L);
            ExternalToolSpec tool = readTool(text("query", true));
            // The first call takes the plugin's only thread and holds it until released.
            Thread first = new Thread(() -> busy.call(server, session, "Demo", descriptor(tool), tool,
                                                      args("query", "x"), r -> {
                                                  started.countDown();
                                                  awaitUninterruptibly(release);
                                                  return "{\"text\":\"late\"}";
                                              }, NO_ROOTS));
            first.start();
            assertTrue(started.await(5, TimeUnit.SECONDS), "the first call started");

            long began = System.nanoTime();
            String result = busy.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                      r -> "{\"text\":\"ok\"}", NO_ROOTS);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began);

            assertEquals("Error: demo_lookup is busy; try again later", result);
            assertTrue(elapsedMillis < 2_000L, "refused at once, not after the timeout: " + elapsedMillis + " ms");
            release.countDown();
            first.join(5_000L);
        }
        finally {
            release.countDown();
            single.shutdownNow();
        }
    }

    @Test
    void aHungPluginDoesNotBlockAnotherPlugin() {
        ExecutorService hung = Executors.newSingleThreadExecutor();
        ExecutorService other = Executors.newSingleThreadExecutor();
        CountDownLatch release = new CountDownLatch(1);
        try {
            ExternalToolAdapter isolated = new ExternalToolAdapter(key -> key.equals("a") ? hung : other, 200L, 200L);
            ExternalToolSpec tool = readTool(text("query", true));
            isolated.call(server, session, "A", descriptorWithId("a", tool), tool, args("query", "x"), r -> {
                      awaitUninterruptibly(release);
                      return "{\"text\":\"late\"}";
                  }, NO_ROOTS);

            String result = isolated.call(server, session, "B", descriptorWithId("b", tool), tool,
                                          args("query", "x"), r -> "{\"text\":\"found it\"}", NO_ROOTS);

            assertEquals("found it", result);
        }
        finally {
            release.countDown();
            hung.shutdownNow();
            other.shutdownNow();
        }
    }

    @Test
    void oneWriteTimeoutSuspendsTheToolAndResetClearsIt() {
        ExternalToolAdapter quick = new ExternalToolAdapter(key -> pool, 750L, 750L);
        ExternalToolSpec tool = writeTool(text("query", true));

        assertEquals("Error: demo_rewrite timed out",
                     quick.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                r -> slowReply(), NO_ROOTS));
        assertEquals("Error: demo_rewrite is suspended after repeated timeouts",
                     quick.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                r -> "{\"text\":\"ok\"}", NO_ROOTS));

        quick.resetSuspension(ExternalToolAdapter.wireName(descriptor(tool), tool));
        String afterReset = quick.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                       r -> "{\"text\":\"ok\"}", NO_ROOTS);
        assertFalse(afterReset.contains("suspended"), afterReset);
    }

    @Test
    void anArgumentsObjectOverTheTotalLimitIsRefused() {
        ExternalToolSpec tool = readTool(new ExternalParamSpec("items", ExternalParamType.STRING_ARRAY, true,
                                                               "Items"));
        JsonArray items = new JsonArray();
        String chunk = "x".repeat(64 * 1024);
        for (int i = 0; i < 5; i++) {
            items.add(chunk);
        }
        JsonObject input = new JsonObject();
        input.add("items", items);
        AtomicInteger calls = new AtomicInteger();

        String result = run(tool, input, r -> {
                        calls.incrementAndGet();
                        return "{\"text\":\"ok\"}";
                    });

        assertEquals("Error: the arguments are larger than 256 KB", result);
        assertEquals(0, calls.get());
    }

    @Test
    void resetAllSuspensionsClearsEverySuspendedToolAtOnce() {
        ExternalToolAdapter quick = new ExternalToolAdapter(key -> freshPool(2), 750L, 750L);
        ExternalToolSpec write = writeTool(text("query", true));
        ExternalToolSpec read = readTool(text("query", true));
        ExternalToolDescriptor both = descriptorWithTools(write, read);
        AtomicInteger runs = new AtomicInteger();
        Function<String, String> counting = r -> {
            runs.incrementAndGet();
            return "{\"text\":\"ok\"}";
        };

        // A write is suspended by its first timeout; a read needs three.
        assertEquals("Error: demo_rewrite timed out",
                     quick.call(server, session, "Demo", both, write, args("query", "x"), r -> slowReply(), NO_ROOTS));
        for (int i = 0; i < 3; i++) {
            assertEquals("Error: demo_lookup timed out",
                         quick.call(server, session, "Demo", both, read, args("query", "x"), r -> slowReply(), NO_ROOTS));
        }
        assertEquals("Error: demo_rewrite is suspended after repeated timeouts",
                     quick.call(server, session, "Demo", both, write, args("query", "x"), counting, NO_ROOTS));
        assertEquals("Error: demo_lookup is suspended after repeated timeouts",
                     quick.call(server, session, "Demo", both, read, args("query", "x"), counting, NO_ROOTS));
        assertEquals(0, runs.get(), "neither suspended tool ran");

        quick.resetAllSuspensions();

        quick.call(server, session, "Demo", both, write, args("query", "x"), counting, NO_ROOTS);
        quick.call(server, session, "Demo", both, read, args("query", "x"), counting, NO_ROOTS);
        assertEquals(2, runs.get(), "both tools run again after one reset");
    }

    @Test
    void aHandlerThatIgnoresInterruptsKeepsItsThreadAndSuspendsThePluginUntilReset() {
        CountDownLatch release = new CountDownLatch(1);
        try {
            ExternalToolAdapter stuckAdapter = new ExternalToolAdapter(key -> freshPool(2), 750L, 750L);
            ExternalToolSpec tool = readTool(text("query", true));
            Function<String, String> ignoresInterrupts = r -> {
                awaitUninterruptibly(release);
                return "{\"text\":\"late\"}";
            };

            // Two handlers time out and ignore the interrupt, so both threads of the plugin stay busy.
            assertEquals("Error: demo_lookup timed out", stuckAdapter.call(server, session, "Demo", descriptor(tool),
                                                                           tool, args("query", "x"), ignoresInterrupts,
                                                                           NO_ROOTS));
            assertEquals("Error: demo_lookup timed out", stuckAdapter.call(server, session, "Demo", descriptor(tool),
                                                                           tool, args("query", "x"), ignoresInterrupts,
                                                                           NO_ROOTS));
            // Two timeouts is short of the three-strikes rule, so it is the stuck threads that suspend the plugin.
            assertEquals("Error: demo_lookup is suspended after repeated timeouts",
                         stuckAdapter.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                           r -> "{\"text\":\"ok\"}", NO_ROOTS));

            stuckAdapter.resetAllSuspensions();

            assertEquals("ok", stuckAdapter.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                                 r -> "{\"text\":\"ok\"}", NO_ROOTS));
        }
        finally {
            release.countDown();
        }
    }

    @Test
    void theDefaultPluginPoolRefusesAThirdConcurrentTaskAtOnce() {
        ExecutorService plugin = ExternalToolAdapter.newPluginPool("demo");
        CountDownLatch release = new CountDownLatch(1);
        try {
            plugin.submit(() -> awaitUninterruptibly(release));
            plugin.submit(() -> awaitUninterruptibly(release));
            assertThrows(RejectedExecutionException.class, () -> plugin.submit(() -> {
                 }));
        }
        finally {
            release.countDown();
            plugin.shutdownNow();
        }
    }

    @Test
    void anIdlePluginPoolReleasesItsThreadsOnItsOwn() throws Exception {
        ExecutorService plugin = ExternalToolAdapter.newPluginPool("demo", 50L);
        try {
            plugin.submit(() -> {
            }).get(5, TimeUnit.SECONDS);
            ThreadPoolExecutor executor = (ThreadPoolExecutor) plugin;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (executor.getPoolSize() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(10L);
            }
            assertEquals(0, executor.getPoolSize(), "idle threads timed out");
        }
        finally {
            plugin.shutdownNow();
        }
    }

    @Test
    void aRetainedPoolKeepsWorkingAndADroppedPoolIsShutDownAndRecreatedOnNextUse() {
        AtomicInteger created = new AtomicInteger();
        Map<String, ExecutorService> made = new HashMap<>();
        ExternalToolAdapter pooled = new ExternalToolAdapter(key -> {
            created.incrementAndGet();
            ExecutorService fresh = freshPool(1);
            made.put(key, fresh);
            return fresh;
        }, 2_000L, 2_000L);
        ExternalToolSpec tool = readTool(text("query", true));
        ExternalToolDescriptor plugA = descriptorWithId("a", tool);
        ExternalToolDescriptor plugB = descriptorWithId("b", tool);
        assertEquals("ok", pooled.call(server, session, "A", plugA, tool, args("query", "x"),
                                       r -> "{\"text\":\"ok\"}", NO_ROOTS));
        assertEquals("ok", pooled.call(server, session, "B", plugB, tool, args("query", "x"),
                                       r -> "{\"text\":\"ok\"}", NO_ROOTS));
        ExecutorService droppedBefore = made.get("b");

        pooled.retainPools(Set.of("a"));

        assertTrue(droppedBefore.isShutdown(), "the dropped plugin's pool is shut down");
        assertFalse(made.get("a").isShutdown(), "the retained plugin's pool is kept");
        assertEquals("ok", pooled.call(server, session, "A", plugA, tool, args("query", "x"),
                                       r -> "{\"text\":\"ok\"}", NO_ROOTS));
        assertEquals("ok", pooled.call(server, session, "B", plugB, tool, args("query", "x"),
                                       r -> "{\"text\":\"ok\"}", NO_ROOTS));
        assertEquals(3, created.get(), "a dropped plugin gets a fresh pool on its next call");
        assertNotSame(droppedBefore, made.get("b"));
    }

    @Test
    void aFileArgumentIsReadLockedDuringTheHandlerAndANoPathCallHoldsNoLock(@TempDir Path project) throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        Path file = project.resolve("locked.txt");
        Files.writeString(file, "x");
        String realPath = file.toRealPath().toString();

        // Positive control: the file the call names is read-locked while the handler runs.
        ExternalToolSpec withPath = readTool(filePath("file"));
        AtomicBoolean locked = new AtomicBoolean();
        String read = run(withPath, args("file", file.toString()), r -> {
                      locked.set(LockManager.getInstance().isPathBlockedByReadersOnly(
                              LockManager.getInstance().normalisePaths(List.of(realPath)).iterator().next()));
                      return "{\"text\":\"read\"}";
                  });
        assertEquals("read", read);
        assertTrue(locked.get(), "positive control: the named file is read-locked during the handler");

        // Negative control: with no path arguments, this session holds no lock of any kind during the handler.
        ExternalToolSpec noPath = readTool(text("query", true));
        AtomicBoolean heldAnyLock = new AtomicBoolean();
        String result = run(noPath, args("query", "x"), r -> {
                        heldAnyLock.set(LockManager.getInstance().getAllActiveLocks().stream()
                                .anyMatch(lock -> SESSION_ID.equals(lock.getSessionId())));
                        return "{\"text\":\"no lock needed\"}";
                    });
        assertEquals("no lock needed", result);
        assertFalse(heldAnyLock.get(), "a call with no path arguments holds no lock during the handler");
    }

    @Test
    void aHandlerThatIsCancelledIsReportedAsCancelledNotAsATimeout() {
        ExternalToolSpec tool = readTool(text("query", true));

        assertEquals("Error: demo_lookup was cancelled",
                     run(tool, args("query", "x"), r -> {
                     throw new CancellationException("stopped");
                 }));
        assertEquals("ok", run(tool, args("query", "x"), r -> "{\"text\":\"ok\"}"),
                     "a cancellation does not suspend the tool");
    }

    @Test
    void aPluginWhosePoolIsShutDownIsReportedAsUnavailable() {
        ExecutorService gone = Executors.newFixedThreadPool(1);
        gone.shutdownNow();
        ExternalToolAdapter closed = new ExternalToolAdapter(key -> gone, 750L, 750L);
        ExternalToolSpec tool = readTool(text("query", true));

        assertEquals("Error: demo_lookup is unavailable; try again",
                     closed.call(server, session, "Demo", descriptor(tool), tool, args("query", "x"),
                                 r -> "{\"text\":\"ok\"}", NO_ROOTS));
    }

    @Test
    void aWriteProposalIsShownUnderTheWireNameAndTheModuleNotAsAPlainWrite(@TempDir Path project) throws Exception {
        server.registerSession(SESSION_ID, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        Path target = project.resolve("target.txt");
        Files.writeString(target, "a");
        ExternalToolSpec tool = writeTool(filePath("target"));
        List<String> shown = new ArrayList<>();
        List<String> operations = new ArrayList<>();
        FakeSession withListener = new FakeSession(SESSION_ID, event -> {
                                               if (event instanceof PermissionEvent permission) {
                                                   shown.add(permission.label());
                                                   operations.add(permission.toolName());
                                                   permission.response().complete(PermissionDecision.denied("not now"));
                                               }
                                           });

        JsonObject edit = new JsonObject();
        edit.addProperty("filePath", target.toString());
        edit.addProperty("oldString", "a");
        edit.addProperty("newString", "b");
        JsonArray edits = new JsonArray();
        edits.add(edit);
        JsonObject proposal = new JsonObject();
        proposal.add("edits", edits);
        JsonObject reply = new JsonObject();
        reply.add("proposal", proposal);

        adapter.call(server, withListener, "Demo", descriptor(tool), tool, args("target", target.toString()),
                     r -> reply.toString(), NO_ROOTS);

        assertEquals(List.of("demo_rewrite (Demo)"), shown);
        assertEquals(List.of("Edit"), operations);
    }

    private static ExternalToolDescriptor descriptorWithTools(ExternalToolSpec... tools) {
        return new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, "demo", "Demo", "A demo module",
                                          List.of(tools));
    }

    private static ExternalToolDescriptor descriptorWithId(String id, ExternalToolSpec tool) {
        return new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, id, "Demo", "A demo module",
                                          List.of(tool));
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (latch.getCount() > 0) {
            try {
                latch.await();
            }
            catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private String run(ExternalToolSpec tool, JsonObject arguments, Function<String, String> handler) {
        return adapter.call(server, session, "Demo", descriptor(tool), tool, arguments, handler, NO_ROOTS);
    }

    private static JsonObject args(String key, String value) {
        JsonObject o = new JsonObject();
        o.addProperty(key, value);
        return o;
    }

    private static ExternalToolDescriptor descriptor(ExternalToolSpec tool) {
        return new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, "demo", "Demo", "A demo module",
                                          List.of(tool));
    }

    private static ExternalToolSpec readTool(ExternalParamSpec... params) {
        return new ExternalToolSpec("lookup", "Look things up", ExternalToolKind.READ, List.of(params));
    }

    private static ExternalToolSpec writeTool(ExternalParamSpec... params) {
        return new ExternalToolSpec("rewrite", "Rewrite a file", ExternalToolKind.WRITE, List.of(params));
    }

    private static ExternalParamSpec text(String name, boolean required) {
        return new ExternalParamSpec(name, ExternalParamType.STRING, required, "A value");
    }

    private static ExternalParamSpec filePath(String name) {
        return new ExternalParamSpec(name, ExternalParamType.FILE_PATH, true, "A file");
    }

    /**
     * A handler that starts, then waits until the test ends or it is interrupted by the timeout. Counted, so a test can
     * prove it started before it relies on the timeout.
     */
    private String slowReply() {
        slowStarts.incrementAndGet();
        try {
            releaseSlow.await(30, TimeUnit.SECONDS);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "{\"text\":\"late\"}";
    }

    private static final class FakeSession extends AbstractAiSession {

        private final String id;
        private final AiProcessEventListener listener;

        FakeSession(String id) {
            this(id, null);
        }

        FakeSession(String id, AiProcessEventListener listener) {
            super(AiSession.create(null, AiTypeEnum.CLAUDE));
            this.id = id;
            this.listener = listener;
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public AiProcessEventListener getAiProcessEventListener() {
            return listener;
        }

        @Override
        public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
            return Map.of();
        }
    }
}
