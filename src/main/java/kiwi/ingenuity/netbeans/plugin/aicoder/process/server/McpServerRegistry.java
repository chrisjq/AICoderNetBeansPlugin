package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.TimeoutEnum;

/**
 * Manages the lifecycle of the single shared {@link McpHookServer}. A dedicated daemon supervisor thread owns ALL
 * registration logic; callers only fire events. The single thread gives a total order over every mutation, so there are
 * no locks in the registry beyond the event queue and one lazy-spawn guard.
 * <p>
 * {@link #register} enqueues a REGISTER and returns a future the caller waits on; {@link #deregister} is fully
 * fire-and-forget. The supervisor dedupes, tracks per-type first/last-of-type (derived from its own registration map),
 * installs and tears down hooks/endpoints, and reconciles the server against desired state: registrations non-empty →
 * server up, empty → server down. Its queue poll timeout doubles as a health tick that resurrects a dead/unresponsive
 * server, so MCP no longer stays down until an IDE restart.
 */
public final class McpServerRegistry {

    private static final Logger LOG = Logger.getLogger(McpServerRegistry.class.getName());

    /**
     * Event queue drained by the supervisor. Tiny, rare events — 128 is ample.
     */
    private static final BlockingQueue<McpRegistryEvent> QUEUE = new ArrayBlockingQueue<>(128);

    /**
     * Desired state, touched ONLY by the supervisor thread (single-writer, so no concurrency needed): sessionId → its
     * registrar. Non-empty → server up. Per-type counts are derived from this map in event order.
     */
    private static final Map<String, AiMcpRegistrar> registrations = new HashMap<>();

    /**
     * The running server, published by the supervisor; null when down.
     */
    private static volatile McpHookServer sharedServer = null;

    /**
     * Every session's file/project access scope, owned HERE rather than by {@link McpHookServer} so a health-tick
     * replacement (see {@link #reconcile}) can never wipe it. One instance for the life of the plugin; each fresh
     * {@link McpHookServer} the supervisor creates is handed this same registry — a server swap used to start every
     * session's scope from empty, since the registry lived on the server instance itself).
     */
    private static final SessionFileScopeRegistry FILE_SCOPE = new SessionFileScopeRegistry();

    private static final Object SUPERVISOR_LOCK = new Object();
    private static Thread supervisor = null;          // guarded by SUPERVISOR_LOCK
    private static volatile boolean shutdown = false; // supervisor stop signal

    /**
     * Consecutive failed health probes for the current server, supervisor-thread-only like {@code registrations}. Reset
     * to zero on a successful probe and whenever the server is (re)created — see {@link #reconcile}.
     */
    private static int consecutiveHealthFailures = 0;

    /**
     * Health probes must fail this many times IN A ROW before a live-looking server is replaced. Guards against a
     * single slow accept (a CPU-saturated machine, not a dead server) triggering a swap that wipes every session's file
     * scope — see {@link #isResponsive} and {@link #reconcile}.
     */
    private static final int HEALTH_PROBE_FAILURE_THRESHOLD = 3;

    /**
     * Test seam: when non-null, overrides the configured hook-server port. Tests set this to 0 to bind an ephemeral
     * port. Never set in production. Public so tests outside this package (e.g. tool-level tests that need a real
     * registered server for isFileAllowed()) can use it too.
     */
    public static volatile Integer portOverride = null;

    /**
     * Test seam: supervisor queue-poll / health-tick interval, in milliseconds. Shorten in tests to assert health-tick
     * behaviour quickly. Production keeps the 60-second default.
     */
    static volatile long pollIntervalMillis = TimeoutEnum.MCP_REGISTRY_POLL_INTERVAL_MILLIS.millis();

    /**
     * Test seam: when non-null, overrides {@link #isResponsive}'s result instead of probing a real socket, so tests can
     * force N consecutive "unresponsive" ticks deterministically. Never set in production.
     */
    static volatile Boolean isResponsiveOverride = null;

    /**
     * Test/diagnostic seam: the single {@link SessionFileScopeRegistry} shared by every {@link McpHookServer} this
     * registry creates. Package-private — production code reaches scope through the server instance
     * ({@code McpHookServer.isFileAllowed} etc.), never through this directly.
     */
    static SessionFileScopeRegistry fileScope() {
        return FILE_SCOPE;
    }

    // ---- Public API (thin — callers only fire events) ----
    /**
     * Enqueue a REGISTER and return immediately. The returned future completes with {@code true} once the supervisor
     * has the server running and this type's hooks/endpoint installed, or {@code false} on any failure. Callers (the
     * process managers) wait on it with their own timeout and keep their existing FAILED-StatusEvent + abort behaviour
     * on false/timeout.
     */
    public static CompletableFuture<Boolean> register(AiMcpRegistrar registrar) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        synchronized (SUPERVISOR_LOCK) {
            if (supervisor != null && supervisor.isAlive()) {
                if (shutdown) {
                    // A stopAll is retiring the current supervisor; do not hand it
                    // new work. The caller aborts; a later register (after the old
                    // thread dies) spawns a fresh supervisor.
                    future.complete(false);
                    return future;
                }
            }
            else {
                shutdown = false;
                spawnSupervisor();
            }
            // Spawn + enqueue are atomic under the lock, so a REGISTER can never
            // land in a queue whose supervisor has already exited.
            if (!enqueue(McpRegistryEvent.register(registrar, future))) {
                future.complete(false);
            }
        }
        return future;
    }

    /**
     * Enqueue a DEREGISTER and return immediately (fire-and-forget). No-op if no supervisor is running (nothing is
     * registered).
     */
    public static void deregister(AiMcpRegistrar registrar) {
        synchronized (SUPERVISOR_LOCK) {
            if (supervisor != null && supervisor.isAlive() && !shutdown) {
                enqueue(McpRegistryEvent.deregister(registrar.getSessionId(), registrar.getAiType()));
            }
        }
    }

    /**
     * Force everything down (Installer's shutdown path — both normal IDE exit and plugin disable/uninstall). Signals
     * shutdown, enqueues STOP_ALL, interrupts and joins the supervisor, then drains the queue completing any pending
     * REGISTER futures with false so no caller ever hangs. The supervisor's exit path undoes each still-registered
     * type's CLI hooks/endpoint before stopping the server (see {@code teardownRemainingTypes()}), so the join waits
     * {@link TimeoutEnum#MCP_SHUTDOWN_TEARDOWN_WAIT_MILLIS} — long enough for that bounded teardown, never unbounded.
     * Never nulls the supervisor reference while its thread is still alive; a later {@link #register} lazily spawns a
     * fresh one with clean state.
     */
    public static void stopAll() {
        synchronized (SUPERVISOR_LOCK) {
            Thread t = supervisor;
            if (t != null && t.isAlive()) {
                shutdown = true;
                enqueue(McpRegistryEvent.stopAll());
                t.interrupt();
                try {
                    t.join(TimeoutEnum.MCP_SHUTDOWN_TEARDOWN_WAIT_MILLIS.millis());
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            // Complete any events the supervisor did not drain, so callers waiting
            // on a REGISTER future never hang.
            drainQueueCompletingFutures();
            if (t == null || !t.isAlive()) {
                supervisor = null;
                // Defensive teardown for the no-supervisor / already-exited case.
                // Safe only when no supervisor thread is touching this state.
                stopServerQuietly();
                registrations.clear();
                consecutiveHealthFailures = 0;
            }
            // else: a zombie is still alive after the join timeout — leave the
            // reference and shared state to it; it will exit on the shutdown flag
            // and clean up in its finally block. ensureSupervisor won't spawn a
            // second thread while this one is alive.
        }
    }

    /**
     * Returns the shared server, or null if no sessions are currently registered (or the supervisor has not yet brought
     * it up).
     */
    public static McpHookServer getServer() {
        return sharedServer;
    }

    /**
     * Returns the hook endpoint for the running server, or null when unavailable.
     */
    public static String hookUrl() {
        McpHookServer server = sharedServer;
        return server == null || server.isStopped() ? null : server.getBaseUrl() + "/";
    }

    /**
     * Returns the Claude hook endpoint for a particular IDE session.
     */
    public static String hookUrl(String sessionId) {
        String base = hookUrl();
        if (base == null || sessionId == null || !sessionId.matches("[A-Za-z0-9-]{1,128}")) {
            return null;
        }
        return base + "claude-hook/" + sessionId;
    }

    /**
     * The MCP endpoint URL for an AI type, or null when the shared server is not running. Single source of truth for
     * the {@code {base}/mcp/{key}} route — callers must not build this string themselves, because a future route change
     * would silently break only those callers.
     *
     * <p>
     * Safe to call from any thread: reads the volatile {@code sharedServer} once into a local, so the reference cannot
     * flip mid-method.
     */
    public static String endpointUrlFor(AiTypeEnum type) {
        McpHookServer s = sharedServer;
        if (s == null || s.isStopped() || type == null) {
            return null;
        }
        return s.getBaseUrl() + "/mcp/" + type.key();
    }

    /**
     * The session-addressed MCP endpoint URL, {@code {base}/mcp/{key}/{routingId}}, or null when the shared server is
     * not running or the type or routing id is missing. The server answers {@code tools/list} for this URL from that
     * session's own tool set.
     */
    public static String endpointUrlFor(AiTypeEnum type, String routingId) {
        if (!AiSessionSettings.isValidMcpRoutingId(routingId)) {
            return null;
        }
        String typeUrl = endpointUrlFor(type);
        return typeUrl == null ? null : typeUrl + "/" + routingId;
    }

    // ---- Enqueue helper (never a silent drop) ----
    private static boolean enqueue(McpRegistryEvent event) {
        if (!QUEUE.offer(event)) {
            LOG.log(Level.WARNING, "MCP registry queue full; dropping {0} event", event.type());
            return false;
        }
        return true;
    }

    private static void drainQueueCompletingFutures() {
        McpRegistryEvent e;
        while ((e = QUEUE.poll()) != null) {
            if (e.type() == McpRegistryEventTypeEnum.REGISTER && e.result() != null) {
                e.result().complete(false);
            }
        }
    }

    // ---- Supervisor thread ----
    /**
     * Must be called under SUPERVISOR_LOCK, only when no supervisor is alive.
     */
    private static void spawnSupervisor() {
        Thread t = new Thread(McpServerRegistry::supervisorLoop, "mcp-registry-supervisor");
        t.setDaemon(true);
        supervisor = t;
        t.start();
    }

    private static void supervisorLoop() {
        try {
            while (!shutdown) {
                McpRegistryEvent event;
                try {
                    event = QUEUE.poll(pollIntervalMillis, TimeUnit.MILLISECONDS);
                }
                catch (InterruptedException e) {
                    // interrupt() is a shutdown signal; the loop condition handles it.
                    continue;
                }
                if (shutdown) {
                    break;
                }
                if (event == null) {
                    reconcile(true); // health tick
                    continue;
                }
                handleEvent(event);
            }
        }
        finally {
            // Shutdown cleanup so a freshly spawned supervisor starts clean. Clear the
            // stopAll interrupt before the teardown: it waits on bounded CLI
            // subprocesses whose waitFor a pending interrupt would abort instantly.
            Thread.interrupted();
            teardownRemainingTypes();
            stopServerQuietly();
            registrations.clear();
            consecutiveHealthFailures = 0;
        }
    }

    /**
     * Runs each still-registered type's registrar cleanup once as the supervisor exits. Closing tabs' DEREGISTER events
     * may still be queued when shutdown discards them, so cleanup cannot rely on those events being processed. Claude
     * receives its permission hook per process through launch settings; registrar hook methods are no-ops. Legacy
     * global endpoint cleanup is retained by the registrars. Types whose last session already deregistered are no
     * longer in {@code registrations} and are not touched again. Registrar CLI calls have their own time bounds.
     * Supervisor thread only.
     */
    private static void teardownRemainingTypes() {
        Map<AiTypeEnum, AiMcpRegistrar> firstOfType = new EnumMap<>(AiTypeEnum.class);
        for (AiMcpRegistrar registrar : registrations.values()) {
            firstOfType.putIfAbsent(registrar.getAiType(), registrar);
        }
        for (AiMcpRegistrar registrar : firstOfType.values()) {
            try {
                registrar.removeMcpEndpoint();
                registrar.unregisterHooks();
            }
            catch (Exception e) {
                LOG.log(Level.WARNING,
                        "Hook/endpoint teardown failed for AI type " + registrar.getAiType() + " during shutdown", e);
            }
        }
    }

    /**
     * Handle one event. Wrapped in catch(Throwable) so a poisoned event can never kill the supervisor: the in-flight
     * REGISTER future is completed false, the error logged SEVERE, and the loop continues.
     */
    private static void handleEvent(McpRegistryEvent event) {
        try {
            switch (event.type()) {
                case REGISTER ->
                    handleRegister(event);
                case DEREGISTER ->
                    handleDeregister(event);
                case STOP_ALL ->
                    shutdown = true; // loop exits, finally cleans up
            }
        }
        catch (Throwable t) {
            LOG.log(Level.SEVERE, "MCP supervisor failed handling " + event.type() + " event", t);
            if (event.type() == McpRegistryEventTypeEnum.REGISTER && event.result() != null) {
                event.result().complete(false);
            }
        }
    }

    private static void handleRegister(McpRegistryEvent event) {
        String key = event.key();
        AiTypeEnum type = event.aiType();
        CompletableFuture<Boolean> future = event.result();

        if (registrations.containsKey(key)) {
            LOG.log(Level.WARNING, "Session {0} already registered; ignoring duplicate", key);
            future.complete(true);
            return;
        }

        registrations.put(key, event.registrar());
        reconcile(false); // bring the server up
        McpHookServer server = sharedServer;
        if (server == null || server.isStopped()) {
            registrations.remove(key);
            reconcile(false); // stop if now unused
            future.complete(false);
            return;
        }

        // Run the first session's registrar setup and legacy global endpoint cleanup on the supervisor thread.
        // registerHooks is a no-op: Claude receives its permission hook per process through launch settings.
        // Any legacy cleanup subprocess has its own time bound.
        if (typeCount(type) == 1) {
            boolean ok;
            try {
                ok = event.registrar().registerHooks(server.getBaseUrl());
                if (ok) {
                    event.registrar().removeMcpEndpoint();
                }
            }
            catch (Exception e) {
                LOG.log(Level.WARNING, "Hook/endpoint registration failed for AI type " + type, e);
                ok = false;
            }
            if (!ok) {
                registrations.remove(key); // undo this event's bookkeeping
                reconcile(false);          // stop if now unused
                future.complete(false);
                return;
            }
        }
        future.complete(true);
    }

    private static void handleDeregister(McpRegistryEvent event) {
        String key = event.key();
        AiTypeEnum type = event.aiType();
        AiMcpRegistrar registrar = registrations.remove(key);

        McpHookServer server = sharedServer;
        if (server != null) {
            server.unregisterSession(key);
        }
        // Last session of this AI type tears down its endpoint + hooks. Use the
        // registrar stored at REGISTER time.
        if (registrar != null && typeCount(type) == 0) {
            try {
                registrar.removeMcpEndpoint();
                registrar.unregisterHooks();
            }
            catch (Exception e) {
                LOG.log(Level.WARNING, "Hook/endpoint teardown failed for AI type " + type, e);
            }
        }
        reconcile(false); // stop the server once no sessions remain
    }

    /**
     * Count of currently-registered sessions of the given AI type (supervisor thread only).
     */
    private static long typeCount(AiTypeEnum type) {
        return registrations.values().stream().filter(r -> r.getAiType() == type).count();
    }

    /**
     * Enforces the one invariant: registrations non-empty → a running server; empty → no server. On a health tick, also
     * replaces a server that no longer accepts connections. Any startup failure is logged and retried on the next tick
     * (self-heal). Runs only on the supervisor thread and never throws.
     */
    private static void reconcile(boolean healthTick) {
        McpHookServer s = sharedServer;
        boolean needServer = !registrations.isEmpty();
        if (!needServer) {
            if (s != null) {
                stopServerQuietly();
            }
            return;
        }
        // A null reference or a server that has already stopped itself (see McpHookServer#stop) is definitely dead —
        // replace it immediately, with no probe and no consecutive-failure count to wait out. Only the responsiveness
        // probe below is subject to the 3-strikes rule, because it is the one signal a busy machine can fake.
        boolean definitelyDead = s == null || s.isStopped();
        boolean unresponsive = !definitelyDead && healthTick && !isResponsive(s);
        if (unresponsive) {
            consecutiveHealthFailures++;
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "MCP health probe failed ({0}/{1} consecutive)",
                        new Object[]{consecutiveHealthFailures, HEALTH_PROBE_FAILURE_THRESHOLD});
            }
        }
        else if (healthTick) {
            consecutiveHealthFailures = 0;
        }
        boolean replace = definitelyDead || (unresponsive && consecutiveHealthFailures >= HEALTH_PROBE_FAILURE_THRESHOLD);
        if (!replace) {
            return;
        }
        String replacementReason = s == null ? "missing" : (s.isStopped() ? "stopped" : "unresponsive");
        if (s != null) {
            stopServerQuietly();
        }
        consecutiveHealthFailures = 0;
        try {
            int port = portOverride != null ? portOverride : PluginSettings.getHookServerPort();
            McpHookServer fresh = createServerWithRetry(port);
            fresh.start();
            // The fresh instance's hookLocks/activeSessions start empty even though every still-registered session's
            // file scope survives (fileScope is the one shared instance handed to every server this method creates —
            // see FILE_SCOPE's javadoc). Without this, the next gated Edit/Write for any of these sessions finds no
            // hook lock and receives an explicit denial.
            for (String sessionId : registrations.keySet()) {
                fresh.rehydrateSession(sessionId);
            }
            sharedServer = fresh;
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "Replaced MCP hook server (reason={0}, consecutiveFailures={1})",
                        new Object[]{replacementReason, consecutiveHealthFailures});
            }
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "MCP supervisor could not start hook server; will retry on next tick", e);
            sharedServer = null;
        }
    }

    private static void stopServerQuietly() {
        McpHookServer s = sharedServer;
        if (s != null) {
            try {
                s.stop();
            }
            catch (Exception e) {
                LOG.log(Level.FINE, "McpHookServer.stop threw", e);
            }
            sharedServer = null;
        }
    }

    /**
     * Cheap liveness probe: can we open a TCP connection to the server's port? Used only on health ticks to catch a
     * referenced-but-dead listener.
     */
    private static boolean isResponsive(McpHookServer server) {
        Boolean override = isResponsiveOverride;
        if (override != null) {
            return override;
        }
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getPort()),
                         (int) TimeoutEnum.MCP_HEALTH_PROBE_TIMEOUT_MILLIS.millis());
            return true;
        }
        catch (Exception e) {
            return false;
        }
    }

    /**
     * Create the hook server, retrying briefly on bind failure. After a previous server is stopped the OS may not
     * release the socket instantly; a short bounded retry rides out that window so a restart on the same port succeeds.
     */
    private static McpHookServer createServerWithRetry(int port) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                McpHookServer s = new McpHookServer(port, FILE_SCOPE);
                s.init();
                return s;
            }
            catch (IOException e) {
                last = e;
                LOG.log(Level.FINE, "MCP server bind attempt {0} on port {1} failed: {2}",
                        new Object[]{attempt + 1, port, e.getMessage()});
                try {
                    Thread.sleep(150);
                }
                catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    private McpServerRegistry() {
    }
}
