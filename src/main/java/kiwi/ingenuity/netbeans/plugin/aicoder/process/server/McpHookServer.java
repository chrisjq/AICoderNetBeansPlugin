package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.StringConst;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.McpSteeringPolicy;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.mail.AiSessionInboxBroker;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpArgumentException;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpInstructionOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.SessionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.locking.LockManager;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.TimeoutEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.HiddenToolTextFilter;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolAccess;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolResult;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.FileUtils;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.RefactoringProvider;
import org.openide.util.Exceptions;

public class McpHookServer {

    private static final Logger LOG = Logger.getLogger(McpHookServer.class.getName());
    private static final Set<String> WARNED_AI_TYPES = ConcurrentHashMap.newKeySet();
    private static final int MAX_BODY_BYTES = 10 * 1024 * 1024;
    private static final Set<String> PLUGIN_MCP_TOOL_NAMES = Set.of(McpToolEnum.allMcpNames().split(","));

    private static boolean isPluginToolName(String toolName, AbstractAiSession session) {
        if (toolName == null) {
            return false;
        }
        if (PLUGIN_MCP_TOOL_NAMES.contains(toolName)) {
            return true;
        }
        if (session == null) {
            return false;
        }
        // Hook tool names carry the MCP server prefix, as the built-in names above do. Only that form is accepted.
        for (String wire : ExternalToolCatalog.wireNamesFor(session)) {
            if (toolName.equals(McpToolEnum.mcpQualifiedName(wire))) {
                return true;
            }
        }
        return false;
    }
    // Claude's catch-all PreToolUse matcher sees every Claude Code harness tool, unlike
    // other backends. Steer only this confirmed native set: allowing unfamiliar names
    // keeps harness infrastructure and third-party MCP servers working without inventing
    // a new policy for them. Edit/Write are intentionally absent: nativeWrite handles
    // them and always routes them to the existing diff review gate. NotebookEdit and MultiEdit are refused
    // separately because it writes files without a diff review.
    private static final Set<String> STEERED_CLAUDE_NATIVE_TOOLS = Set.of(
            "Read", "Bash", "Grep", "Glob", "WebFetch");

    // ---- HTTP connection management (com.sun.net.httpserver) ----
    // These map to the JDK server's built-in HTTP/1.1 keep-alive and idle-
    // connection handling. They are applied as system properties before the
    // server is created (see applyConnectionSettings()). Values equal the JDK
    // defaults EXCEPT IDLE_INTERVAL_SECONDS, which is raised to 5 minutes.
    // Adjust any value here to tune connection behaviour in one place.
    // NOTE: the JDK reads these once, when com.sun.net.httpserver's ServerConfig
    // first initialises (the first HttpServer created in this JVM), so they only
    // take effect if set before any other such server has been created.
    private static final int IDLE_INTERVAL_SECONDS = (int) (TimeoutEnum.MCP_HTTP_IDLE_INTERVAL_MILLIS.millis() / 1000);   // JDK default 30 — idle keep-alive window
    private static final int MAX_IDLE_CONNECTIONS = 200;       // JDK default 200 — cached idle connections
    private static final int MAX_CONNECTIONS = -1;             // JDK default -1 — total connection cap (unlimited)
    private static final int MAX_REQ_TIME_SECONDS = -1;        // JDK default -1 — max time to read a request (off)
    private static final int MAX_RSP_TIME_SECONDS = -1;        // JDK default -1 — max time to write a response (off)

    /**
     * Gate predicate: while a conversation has not loaded the full instruction guide, every tool except GetInstructions
     * is blocked. An unknown tool (null) is also blocked so the AI is steered to GetInstructions first.
     */
    static boolean isToolGated(boolean instructionsLoaded, McpToolEnum tool) {
        if (instructionsLoaded) {
            return false;
        }
        return tool != McpToolEnum.GET_INSTRUCTIONS;
    }

    /**
     * Applies the HTTP connection-management settings above as JDK system properties. Must run before the first
     * HttpServer is created in the JVM, since com.sun.net.httpserver reads them once at ServerConfig init.
     */
    private static void applyConnectionSettings() {
        System.setProperty("sun.net.httpserver.idleInterval", Integer.toString(IDLE_INTERVAL_SECONDS));
        System.setProperty("sun.net.httpserver.maxIdleConnections", Integer.toString(MAX_IDLE_CONNECTIONS));
        System.setProperty("jdk.httpserver.maxConnections", Integer.toString(MAX_CONNECTIONS));
        System.setProperty("sun.net.httpserver.maxReqTime", Integer.toString(MAX_REQ_TIME_SECONDS));
        System.setProperty("sun.net.httpserver.maxRspTime", Integer.toString(MAX_RSP_TIME_SECONDS));
    }

    public static String fileAccessDeniedMessage(McpHookServer server, String sessionId, String filePath) {
        if (sessionId == null || sessionId.isBlank()) {
            return "Access denied: file access scope is unavailable because this tool call has no "
                    + McpToolPropertyEnum.SESSION_ID.key() + ". Retry with a valid session identity.";
        }
        if (server == null) {
            return "Access denied: file access scope is unavailable because the MCP server is not running. "
                    + "Retry after MCP session setup completes.";
        }
        // A path the filesystem cannot represent is refused for a completely different reason than one that is simply
        // out of scope, and saying "outside the allowed project scope" for it is misleading: a caller reads that as a
        // permissions problem and retries with a different prefix, when the real fault is a stray character in the
        // string it sent. The scope check denies both — correctly, and fail-closed — so only the explanation needs to
        // tell them apart.
        if (SessionFileScopeRegistry.isMalformedPath(filePath)) {
            return "Malformed path: the supplied path contains characters the filesystem cannot represent, so it "
                    + "cannot refer to any file. Check the path for stray control characters and resend it.";
        }
        return server.fileScope.fileAccessDeniedMessage(sessionId, filePath);
    }

    /**
     * Static, null-tolerant form of {@link #isFileAccessible(String, String)} — see {@link #isProjectFileAllowed} for
     * why a static overload exists (the {@code server == null || sessionId == null || ...} guard repeated at each call
     * site collapses into one call). This is the rule for the fourteen plain-scope tools
     * (Delete/Copy/Move/Close/NavigateToLine, Reformat, the refactor tools, and organise-imports/fix-imports): a
     * session may operate on its own config directory with any of them, the same as it may operate on a project file.
     */
    public static boolean isFileAccessible(McpHookServer server, String sessionId, String filePath) {
        return server != null && sessionId != null && server.isFileAccessible(sessionId, filePath);
    }

    /**
     * May this session access {@code filePath} under the plain project-scope rule ONLY — {@link #isFileAllowed}, with
     * no config-dir exemption. This is deliberately narrower than {@link #isFileAccessible}: it exists for the write
     * tools (ApplyEdit, WriteFile, SaveFile), which check {@link
     * #isOwnSessionConfigFile} explicitly first — that branch bypasses review entirely, so once it has been ruled out,
     * the remaining gate must NOT grant the config-dir exemption a second time.
     * <p>
     * Static and tolerant of a null {@code server} (unlike the instance methods above, which assume a live server) so
     * that the {@code server == null || sessionId == null || !server.isFileAllowed(...)} guard repeated verbatim at
     * each call site collapses into one call: {@code if (!McpHookServer.isProjectFileAllowed(server, sessionId, fp))}.
     */
    public static boolean isProjectFileAllowed(McpHookServer server, String sessionId, String filePath) {
        return server != null && sessionId != null
                && !isWriteVetoed(server, filePath)
                && server.isFileAllowed(sessionId, filePath);
    }

    /**
     * True when a write of {@code path} is refused because it lies in the session-persistence tree
     * ({@link #isSessionPersistenceWriteDenied}).
     * <p>
     * A null {@code server} is not itself a persistence denial. {@link #isProjectFileAllowed} and
     * {@link #isFileWritable} already fail closed on a null server before they consult this; a native-write caller that
     * cannot see a server leaves the write to its own review rather than denying every path.
     */
    public static boolean isWriteVetoed(McpHookServer server, String path) {
        return server != null && server.isSessionPersistenceWriteDenied(path);
    }

    /**
     * May this session WRITE {@code filePath} under the plain-scope rule — {@link #isFileAccessible}, minus anything
     * {@link SessionFileScopeRegistry#isSessionPersistenceWriteDenied} refuses. The write counterpart of
     * {@link #isFileAccessible}, for the mutating members of that tool group (Delete, Move, and Copy's destination):
     * those three share the config-dir exemption with the read tools, so they cannot use {@link #isProjectFileAllowed},
     * but they must not inherit the read exemption granted to {@code sessions.json} and the template files at the
     * persistence base's root.
     * <p>
     * Copy's SOURCE deliberately keeps using {@link #isFileAccessible}: reading a file out is a read, and denying it
     * there would take away an access the read tools still grant. Move's source does not — moving a file away deletes
     * it from where it was.
     */
    public static boolean isFileWritable(McpHookServer server, String sessionId, String filePath) {
        return isFileAccessible(server, sessionId, filePath)
                && !isWriteVetoed(server, filePath);
    }

    private HttpServer httpServer;
    private int port;
    private ExecutorService executor;
    private final Set<String> activeSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, ReentrantLock> hookLocks = new ConcurrentHashMap<>();
    // All file/project access-scope state and policy: see SessionFileScopeRegistry's
    // class javadoc for the two directory trees it distinguishes.
    private final SessionFileScopeRegistry fileScope;
    private boolean started = false;
    private volatile boolean stopped = false;
    private String name = "";
    // Captured at init() so getBaseUrl()/getPort() stay valid after stop() nulls httpServer.
    private volatile String baseUrl = null;

    /**
     * Standalone constructor: this instance owns a fresh, private {@link SessionFileScopeRegistry}. Used only by tests
     * that construct a server directly and don't need to share scope with anything else — production always goes
     * through {@link #McpHookServer(int, SessionFileScopeRegistry)} via {@link McpServerRegistry}, so a health-tick
     * replacement never starts a session's scope from empty.
     */
    public McpHookServer(int port) {
        this(port, new SessionFileScopeRegistry());
    }

    /**
     * @param fileScope the scope registry this server delegates every access check to. {@link McpServerRegistry} passes
     * its own single, long-lived instance so a server replacement (see {@code reconcile}) carries every session's scope
     * forward instead of starting empty.
     */
    public McpHookServer(int port, SessionFileScopeRegistry fileScope) {
        this.port = port;
        this.fileScope = fileScope != null ? fileScope : new SessionFileScopeRegistry();
    }

    public void init() throws IOException {
        applyConnectionSettings();
        try {
            httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), getPort()), 0);
            this.port = httpServer.getAddress().getPort();
            this.name = "hook-server-" + getPort();
            InetAddress boundAddr = httpServer.getAddress().getAddress();
            String host = boundAddr.getHostAddress();
            if (boundAddr instanceof Inet6Address) {
                host = "[" + host + "]";
            }
            this.baseUrl = "http://" + host + ":" + getPort();

            executor = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, StringConst.PLUGIN_ID + "-mcp-server-" + getPort());
                t.setDaemon(true);
                return t;
            });

            httpServer.setExecutor(executor);
            httpServer.createContext("/", this::handle);
            httpServer.createContext("/mcp", this::handleMcp);
            LOG.log(Level.INFO, "Inited {0}", this.name);
        }
        catch (IOException e) {
            if (httpServer != null) {
                try {
                    httpServer.stop(0);
                }
                catch (Exception ex1) {
                }

                httpServer = null;
            }

            if (executor != null) {
                executor.shutdown();
                executor = null;
            }

            throw e;
        }
    }

    /**
     * Start accepting connections. Called only by the {@link McpServerRegistry} supervisor after a successful
     * {@link #init()}. Idempotent.
     */
    public void start() {
        if (started) {
            return;
        }
        if (httpServer == null) {
            throw new IllegalStateException("start() called before init()");
        }
        httpServer.start();
        started = true;
        LOG.log(Level.INFO, "MCP hook server listening on port {0}", getPort());
    }

    // ---- Public API ----
    /**
     * Register a session's file-scope data. The shared /mcp endpoint handles all sessions by validating
     * sessionId+secretKey from tool arguments.
     *
     * @param aiTypeKey AI type key from {@code AiTypeEnum.key()}, e.g. {@code "claude"}
     */
    public void registerSession(String sessionId, AiTypeEnum aiType,
                                List<File> projectDirs, boolean restrictToProjectFiles) {
        if (sessionId == null) {
            return;
        }
        // Pure bookkeeping: the supervisor (McpServerRegistry) owns starting the
        // HTTP listener via start(), so by the time a session registers here the
        // server is already accepting connections.
        fileScope.registerScope(sessionId, aiType, projectDirs, restrictToProjectFiles);
        LockManager.getInstance().releaseOrphanedLocks(Set.copyOf(activeSessions));
        if (activeSessions.add(sessionId)) {
            hookLocks.put(sessionId, new ReentrantLock(true));
        }
    }

    /**
     * Refreshes a registered session's file-access scope (project dirs + restrict flag). If the session is not
     * currently tracked (hook-server restart, or a lost/startup-race registration), re-registers it rather than
     * no-oping — a silently untracked session would bypass the diff panel indefinitely. Only open sessions call this
     * (handleSubmit + the open-projects listener), and componentClosed removes that listener and calls
     * unregisterSession, so this cannot resurrect a closed session.
     */
    public void updateSessionScope(String sessionId, AiTypeEnum aiType,
                                   List<File> projectDirs, boolean restrictToProjectFiles) {
        if (sessionId == null) {
            return;
        }
        fileScope.updateScope(sessionId, aiType, projectDirs, restrictToProjectFiles);
        if (activeSessions.add(sessionId)) {
            hookLocks.put(sessionId, new ReentrantLock(true));
        }
    }

    /**
     * Re-establishes this session's per-instance bookkeeping ({@code hookLocks}/{@code activeSessions}) after a
     * health-tick server swap ({@link McpServerRegistry#reconcile}) replaces the shared server with a fresh instance.
     * The fresh instance's {@code fileScope} already carries this session's file-access scope forward — it is the SAME
     * shared {@link SessionFileScopeRegistry} instance, see the {@link #McpHookServer(int,
     * SessionFileScopeRegistry)} javadoc — but {@code hookLocks}/{@code activeSessions} are per-instance fields that
     * start empty on the fresh server. Without this, the next gated Edit/Write for a session that survived the swap
     * finds no hook lock and receives an explicit denial: the session cannot edit until it is reopened or an unrelated
     * open-projects change happens to re-drive {@link #updateSessionScope}.
     * <p>
     * Deliberately does NOT call {@link #registerSession}/{@link #updateSessionScope}: those also write to
     * {@code fileScope}, which is already correct here and must not be touched — {@link McpServerRegistry}'s
     * {@code registrations} map (a session id keyed by its {@link AiMcpRegistrar}) carries no project-dirs/restrict
     * data to pass them anyway. This restores only the bookkeeping the swap actually lost.
     */
    void rehydrateSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        if (activeSessions.add(sessionId)) {
            hookLocks.put(sessionId, new ReentrantLock(true));
        }
    }

    public void unregisterSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        LockManager.getInstance().releaseAllLocks(sessionId);
        activeSessions.remove(sessionId);
        hookLocks.remove(sessionId);
        // Keep the last scope snapshot during teardown so in-flight calls see the
        // same policy they started with. Unknown sessions still fail closed because
        // they never had a restrict entry.
        // Lifecycle is owned by McpServerRegistry. Self-stopping here would create
        // a second owner and allow reuse of a dead HttpServer.
    }

    public boolean isFileAllowed(String sessionId, String filePath) {
        return fileScope.isFileAllowed(sessionId, filePath);
    }

    /**
     * True when {@code filePath} is ANY session's serialized-conversation history/context file — see
     * {@link SessionFileScopeRegistry}'s class javadoc for the full rationale (a directory tree distinct from {@link
     * #isOwnSessionConfigFile}'s, vetoed for every session rather than exempted for the caller's own). The native
     * Claude Edit/Write hook does not call {@link #isFileAllowed} (it inlines the equivalent checks), so it re-checks
     * this directly instead of inheriting it — see the hook dispatch below.
     */
    private boolean isSessionPersistenceDirFile(String filePath) {
        return fileScope.isSessionPersistenceDirFile(filePath);
    }

    /**
     * True when {@code filePath} may not be written anywhere under the serialized-conversation tree — see
     * {@link SessionFileScopeRegistry#isSessionPersistenceWriteDenied} for why this is wider than
     * {@link #isSessionPersistenceDirFile} and where the read/write split falls.
     */
    boolean isSessionPersistenceWriteDenied(String filePath) {
        return fileScope.isSessionPersistenceWriteDenied(filePath);
    }

    boolean isUnrestrictedFileAccess(String sessionId) {
        return fileScope.isUnrestrictedFileAccess(sessionId);
    }

    public String fileAccessDeniedMessage(String sessionId, String filePath) {
        return fileAccessDeniedMessage(this, sessionId, filePath);
    }

    /**
     * True if {@code filePath} resolves to a location inside one of the session's registered project roots. Independent
     * of the restrict-to-project flag, so a caller can ask "is this a project file?" directly. Fails closed when the
     * session has no registered roots.
     */
    boolean isWithinProjectDirs(String sessionId, String filePath) {
        return fileScope.isWithinProjectDirs(sessionId, filePath);
    }

    /**
     * The project roots registered for the session, as real paths. Empty when the session has no registered scope.
     */
    public List<String> projectRoots(String sessionId) {
        return fileScope.projectRoots(sessionId);
    }

    /**
     * True when the session is restricted to its project files. False when the session has no registered scope.
     */
    public boolean restrictsToProjectFiles(String sessionId) {
        return fileScope.restrictsToProjectFiles(sessionId);
    }

    boolean isUnderAnyOpenProject(String filePath) {
        return fileScope.isUnderAnyOpenProject(filePath);
    }

    /**
     * True if {@code filePath} is inside this session's own per-session config directory
     * ({@code ~/.ai-coder/{type}/{sessionId}/}), where the AI keeps its memory and logs. These live outside every open
     * project, so no diff panel can be built for them; they pass straight through to the built-in tool. Scoped to the
     * requesting session, so one session can never write into another session's memory.
     */
    public boolean isOwnSessionConfigFile(String sessionId, String filePath) {
        return fileScope.isOwnSessionConfigFile(sessionId, filePath);
    }

    /**
     * May this session access {@code filePath} at all — for a plain read/query/action gate, not a write that needs the
     * diff-panel routing decision below. True when either {@link #isFileAllowed} (in project scope) or
     * {@link #isOwnSessionConfigFile} (this session's own memory/logs/tool_results, exempt from restrict-to-project)
     * holds.
     * <p>
     * This is the single source of truth for that OR — it was previously written out at each read-style call site, and
     * one of them (GetFileContentTool) was found with only the first half, so a session could write its own log via a
     * tool that already used both checks and then be refused reading it back through one that had only {@link
     * #isFileAllowed}. Confirmed by the user to be the correct rule for every plain-scope tool —
     * Delete/Copy/Move/Close/NavigateToLine/Reformat, the refactor tools, and organise-imports/fix-imports included: a
     * session's own config directory follows the same rule as a project file for the session that owns it, for all of
     * these.
     * <p>
     * Do NOT use this for the write tools (ApplyEdit, WriteFile, SaveFile) or the native Claude Edit/Write hook: those
     * need the two predicates evaluated as a routing decision, not flattened into one boolean. Own-config-dir writes
     * bypass the diff panel and fire no notification because that data belongs to the session itself and is
     * auto-accepted by design — not because a panel could not be built for it — so collapsing the two checks would let
     * an ordinary project file take the no-review/no-notification branch too.
     */
    public boolean isFileAccessible(String sessionId, String filePath) {
        return fileScope.isFileAccessible(sessionId, filePath);
    }

    /**
     * Resolves this session's own per-session config directory ({@code ~/.ai-coder/{type}/{sessionId}/}), or null when
     * the session type is unknown. The build/test providers park complete build logs there so the session can read them
     * back via {@link #isOwnSessionConfigFile} even under restrict-to-project.
     */
    public Path sessionConfigDirOrNull(String sessionId) {
        return fileScope.sessionConfigDirOrNull(sessionId);
    }

    public int getPort() {
        return port;
    }

    /**
     * The server's base URL (e.g. {@code http://127.0.0.1:PORT}). Captured at {@link #init()} so it remains valid after
     * {@link #stop()} nulls the underlying httpServer. Null only if init() never ran.
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * True once {@link #stop()} has been called; a stopped server cannot serve.
     */
    public boolean isStopped() {
        return stopped;
    }

    public synchronized void stop() {
        // Mark stopped first, unconditionally, so it is always observable even if
        // shutdown throws — this lets the supervisor detect and replace a dead
        // server instead of handing one back (which would leave MCP down until
        // NetBeans restarts). Null-guard everything so a double stop() or a
        // stop() after a failed init() cannot NPE.
        stopped = true;
        started = false;
        if (httpServer != null) {
            try {
                httpServer.stop(0);
            }
            catch (Exception e) {
                LOG.log(Level.FINE, "httpServer.stop threw", e);
            }
            httpServer = null;
        }
        if (executor != null) {
            try {
                executor.shutdown();
            }
            catch (Exception e) {
                LOG.log(Level.FINE, "executor.shutdown threw", e);
            }
            executor = null;
        }
    }

    // ---- Hook request dispatch (/) ----
    private void handle(HttpExchange ex) throws IOException {
        McpHookServerUtil.addCors(ex);
        String method = ex.getRequestMethod();
        if ("OPTIONS".equalsIgnoreCase(method)) {
            ex.sendResponseHeaders(204, -1);
            return;
        }
        if (!"POST".equalsIgnoreCase(method)) {
            ex.sendResponseHeaders(405, -1);
            return;
        }
        String body;
        try (InputStream in = ex.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                McpHookServerUtil.sendJson(ex, 413, "{\"error\":\"request too large\"}");
                return;
            }
            body = new String(bytes, StandardCharsets.UTF_8);
        }
        if (PluginSettings.isDebugJson()) {
            LOG.log(Level.INFO, "Hook POST body: {0}", McpHookServerUtil.redactAllSecrets(body));
        }
        JsonObject req;
        try {
            req = McpHookServerUtil.GSON.fromJson(body, JsonObject.class);
        }
        catch (JsonSyntaxException e) {
            LOG.log(Level.WARNING, "Hook: bad JSON: {0}", McpHookServerUtil.redactAllSecrets(body));
            McpHookServerUtil.sendJson(ex, 400, "{\"error\":\"bad json\"}");
            return;
        }
        try {
            handleRequest(ex, req);
        }
        catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Hook request processing failed", e);
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(
                                       "The IDE could not process this tool request. Retry using the IDE's MCP tools."));
        }
    }

    private void handleRequest(HttpExchange ex, JsonObject req) throws IOException {
        // Claude's hook vocabulary, not ours. ClaudeHookKeyEnum exists so these
        // cannot be mistaken for McpToolPropertyEnum's camelCase equivalents —
        // Claude sends session_id and file_path, our tools take sessionId and
        // filePath, and aligning either to the other breaks something silently.
        String hookEventName = McpHookServerUtil.str(req, ClaudeHookKeyEnum.HOOK_EVENT_NAME.key());
        if (hookEventName != null && !"PreToolUse".equals(hookEventName)) {
            // PostToolUse, Notification, Stop, etc. — not yet implemented, no-op
            LOG.log(Level.WARNING, "Hook Event Not Implemented: {0}", hookEventName);
            McpHookServerUtil.sendJson(ex, 200, "{}");
            return;
        }

        String requestPath = ex.getRequestURI().getPath();
        boolean claudeRoute = requestPath != null && requestPath.startsWith("/claude-hook/");
        String sessionId = claudeRoute ? requestPath.substring("/claude-hook/".length())
                           : McpHookServerUtil.str(req, ClaudeHookKeyEnum.SESSION_ID.key());
        String toolName = McpHookServerUtil.str(req, ClaudeHookKeyEnum.TOOL_NAME.key());
        JsonObject input = McpHookServerUtil.obj(req, ClaudeHookKeyEnum.TOOL_INPUT.key());

        AbstractAiSession session = SessionRegistry.get(sessionId);
        if (claudeRoute && (session == null || session.getType() != AiTypeEnum.CLAUDE
                || !activeSessions.contains(sessionId))) {
            boolean fileWrite = "Edit".equals(toolName) || "Write".equals(toolName)
                    || "NotebookEdit".equals(toolName) || "MultiEdit".equals(toolName);
            McpHookServerUtil.sendJson(ex, 200, fileWrite
                                                ? McpHookServerUtil.hookDeny("The Claude session is no longer available; the file change was blocked.")
                                                : McpHookServerUtil.hookNoDecision());
            return;
        }
        if (session == null) {
            // This hook must not grant or defer tools belonging to a CLI that the IDE does not own.
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookNoDecision());
            return;
        }

        if ("/".equals(requestPath) && session.getType() == AiTypeEnum.CLAUDE) {
            LOG.fine("legacy root hook ignored");
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookNoDecision());
            return;
        }

        if (isPluginToolName(toolName, session)) {
            // The catch-all matcher also sees calls to our MCP server. Those calls already
            // enforce their own session and tool policy, so avoid a redundant hook round trip.

            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookAllow());
            return;
        }
        boolean nativeWrite = "Edit".equals(toolName) || "Write".equals(toolName);

        if ("NotebookEdit".equals(toolName) || "MultiEdit".equals(toolName)) {
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(
                                       toolName + " writes files without the IDE diff panel. Use Edit/Write so the user can review the change."));
            return;
        }

        if (!nativeWrite) {
            // The catch-all Claude matcher also observes harness and other-server MCP
            // calls. Only confirmed native tools are steered; every other name keeps
            // the pre-matcher allow behaviour.
            boolean steered = steeringIsActive(session) && isSteeredClaudeNativeTool(toolName);
            if (!steered) {
                McpHookServerUtil.logToolUse(session.getSessionName(), toolName, input);
            }
            McpHookServerUtil.sendJson(ex, 200, steered
                                                ? McpHookServerUtil.hookDeny(McpSteeringPolicy.steeringFeedbackFor(
                                               steeringCategoryForSteeredClaudeTool(toolName), session))
                                                : McpHookServerUtil.hookAllow());
            return;
        }

        String filePath = McpHookServerUtil.str(input, ClaudeHookKeyEnum.FILE_PATH.key());
        // Edit/Write without a path cannot be previewed — fail closed.
        if (filePath == null || filePath.isBlank()) {
            // Names Claude's key, not ours: the caller here is Claude's Edit/Write
            // hook, so telling it "missing filePath" would name a field it never
            // sends. This is why the two vocabularies have separate enums.
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(
                                       "Access denied: missing " + ClaudeHookKeyEnum.FILE_PATH.key()));
            return;
        }
        String oldString = McpHookServerUtil.str(input, ClaudeHookKeyEnum.OLD_STRING.key());
        String newString = McpHookServerUtil.str(input, ClaudeHookKeyEnum.NEW_STRING.key());
        String writeContent = McpHookServerUtil.str(input, ClaudeHookKeyEnum.CONTENT.key());
        // Edit's replace_all. Read here rather than dropped: it is part of the caller's contract, and ignoring it
        // applied ONE replacement while answering "File updated and saved" — a partial edit reported as complete,
        // with nothing to alert the caller. Threaded to both the preview and the apply, which must agree exactly.
        boolean replaceAll = input.has(ClaudeHookKeyEnum.REPLACE_ALL.key())
                && input.get(ClaudeHookKeyEnum.REPLACE_ALL.key()).getAsJsonPrimitive().isBoolean()
                && input.get(ClaudeHookKeyEnum.REPLACE_ALL.key()).getAsBoolean();

        // 0. ANY session's serialized-conversation directory (history.json, context.json,
        //    and their siblings) is never accessible to any tool, including this native
        //    hook and regardless of which session is asking — see
        //    isSessionPersistenceDirFile for why. Checked first because it does NOT call
        //    isFileAllowed (whose own veto this bypasses otherwise) and must not fall
        //    through to either case below.
        //    Uses the WRITE predicate, not the read one: this hook only ever fires for
        //    Edit and Write (see the matcher registered by ClaudeAiMcpRegistrar), so the
        //    base-level read exemption for sessions.json must not apply here. Without
        //    this, an unrestricted session reached sessions.json through case 2 below
        //    and was answered hookAllow — a write with no diff panel at all.
        if (isWriteVetoed(this, filePath)) {
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(fileAccessDeniedMessage(sessionId, filePath)));
            return;
        }

        // Two cases are decided here, before falling through to the diff panel below —
        // not because a diff panel could not be rendered for these paths (it could: the
        // panel builds its diff from originalContent/proposedContent strings, not from a
        // FileObject anchored to a project), but because these are deliberate policy
        // decisions about which writes get reviewed at all.
        //
        // 1. The session's OWN per-session config dir (memory, logs) always passes
        //    straight through to the built-in tool with no diff, no PermissionEvent, and
        //    no notification. This is a product decision: a session's own working data is
        //    auto-accepted rather than reviewed. Scoped to this session's dir, so one
        //    session can never write into another session's memory.
        if (isOwnSessionConfigFile(sessionId, filePath)) {
            McpHookServerUtil.logToolUse(session.getSessionName(), toolName, input);
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookAllow());
            return;
        }
        // 2. A file outside every open project is not offered a diff review either;
        //    instead the restrict flag decides its fate directly: restrict ON -> deny
        //    (session is scoped to its projects); restrict OFF -> let the built-in tool
        //    write it directly. Files inside a project fall through to the diff panel below.
        if (!isWithinProjectDirs(sessionId, filePath) && !isUnderAnyOpenProject(filePath)) {
            boolean allowed = isUnrestrictedFileAccess(sessionId);
            if (allowed) {
                McpHookServerUtil.logToolUse(session.getSessionName(), toolName, input);
            }
            McpHookServerUtil.sendJson(ex, 200, isUnrestrictedFileAccess(sessionId)
                                                ? McpHookServerUtil.hookAllow()
                                                : McpHookServerUtil.hookDeny(fileAccessDeniedMessage(sessionId, filePath)));
            return;
        }

        // All silent write decisions returned above. The remaining in-project Edit/Write
        // must always reach the existing diff review gate; pi's extension excludes these
        // already-gated tools from its live steering probe.
        if (PluginSettings.isDebugJson()) {
            LOG.log(Level.INFO, "Permission hook: {0} on {1} (session {2})",
                    new Object[]{toolName, filePath, sessionId});
        }

        var procListener = session.getAiProcessEventListener();
        if (procListener == null) {
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(
                                       "The IDE diff review is unavailable for this session. Retry after reopening the session."));
            return;
        }

        ReentrantLock sessionHookLock = hookLocks.get(sessionId);
        if (sessionHookLock == null) {
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(
                                       "The IDE review state is unavailable for this session. Retry after reopening the session."));
            return;
        }

        // Do not hold either a file lock or this session's hook lock while the user is
        // reviewing a diff. The short actual write below takes the shared per-file gate.
        //
        // Flushed before the snapshot, not merely before the eventual write: a LATER flush —
        // GetFileContent's own, for instance, racing in while the diff panel is open — would
        // otherwise bump the mtime between this capture and the under-lock recheck, making the
        // plugin's own read look like someone else's edit. Only "Write" needs this: "Edit"
        // (applyEdit) already verifies oldString matches the file's exact current content, under
        // the lock, which is a stronger check than a snapshot.
        if ("Write".equals(toolName)) {
            RefactoringProvider.FlushResult preFlush
                    = RefactoringProvider.flushUnsavedEditorChanges(FileUtils.resolveByPath(filePath));
            if (preFlush.error() != null) {
                McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.hookDeny(preFlush.error()));
                return;
            }
        }
        FileUtils.FileSnapshot approvedWriteSnapshot = "Write".equals(toolName)
                                                       ? FileUtils.FileSnapshot.capture(filePath) : null;
        CompletableFuture<PermissionDecision> future = new CompletableFuture<>();
        procListener.onAiProcessEvent(
                new PermissionEvent(toolName, filePath, oldString, newString, writeContent, replaceAll, future));

        PermissionDecision decision;
        try {
            decision = future.get(TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException e) {
            LOG.log(Level.WARNING, "Permission request timed out for: {0}", filePath);
            // Distinct from a genuine rejection: the user simply never acted on the
            // diff panel in time. Say so and mark it retryable — a real rejection ends
            // with "do not retry this change", which would be wrong advice here.
            decision = PermissionDecision.denied(
                    "Timed out waiting for the user to review this change in the diff panel — "
                    + "the user did not respond in time. You may retry.");
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            decision = PermissionDecision.denied(null);
        }
        catch (Exception e) {
            Exceptions.printStackTrace(e);
            decision = PermissionDecision.denied(null);
        }
        if (decision != null && decision.allow()) {
            sessionHookLock.lock();
            String applyResult;
            try {
                applyResult = McpToolInvoker.withFileMutation(sessionId, Set.of(filePath),
                                                              () -> "Write".equals(toolName)
                                                                    ? writeFileContentAfterRecheck(filePath, writeContent, approvedWriteSnapshot)
                                                                    : RefactoringProvider.applyEdit(filePath, oldString, newString, replaceAll));
            }
            finally {
                sessionHookLock.unlock();
            }
            McpHookServerUtil.logToolUse(session.getSessionName(), toolName, input);
            String allowedResponse = McpHookServerUtil.hookDeny(
                    McpHookServerUtil.APPLIED_BY_PLUGIN_PREFIX + ": " + applyResult);
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "Hook response (applied): {0}", allowedResponse);
            }
            McpHookServerUtil.sendJson(ex, 200, allowedResponse);
        }
        else {
            String deniedResponse = McpHookServerUtil.hookDeny(
                    decision != null
                    ? decision.effectiveDenyMessage("User rejected - do not retry this change")
                    : "User rejected - do not retry this change");
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "Hook response (denied): {0}", deniedResponse);
            }
            McpHookServerUtil.sendJson(ex, 200, deniedResponse);
        }
    }

    /**
     * Native hook counterpart of {@code WriteFileTool}'s own recheck: {@code approved}, captured right after the
     * pre-diff flush, must still match once the lock is actually held, or the write is refused rather than silently
     * overwriting a change made while the diff panel was open.
     */
    private static String writeFileContentAfterRecheck(String filePath, String content, FileUtils.FileSnapshot approved) {
        if (approved != null && !approved.matches(filePath)) {
            return "Refused: " + filePath + " changed while the diff was open; re-read and retry.";
        }
        return RefactoringProvider.writeFileContent(filePath, content);
    }

    private static boolean steeringIsActive(AbstractAiSession session) {
        return session.getSettings().effectiveMcpSteering()
                && session.getType().mcpSteeringSupport().supported();
    }

    static boolean isSteeredClaudeNativeTool(String toolName) {
        return toolName != null && STEERED_CLAUDE_NATIVE_TOOLS.contains(toolName);
    }

    private static McpSteeringPolicy.Category steeringCategoryForSteeredClaudeTool(String toolName) {
        // Callers guard with isSteeredClaudeNativeTool(), so unfamiliar harness and
        // third-party MCP tools never reach this switch and remain allowed.
        return switch (toolName) {
            case "Read", "Grep" ->
                McpSteeringPolicy.Category.READ;
            case "Glob" ->
                McpSteeringPolicy.Category.PATH;
            case "WebFetch" ->
                McpSteeringPolicy.Category.URL;
            case "Bash" ->
                McpSteeringPolicy.Category.SHELL;
            default ->
                throw new IllegalArgumentException("Not a steered Claude native tool: " + toolName);
        };
    }

    // ---- MCP Streamable HTTP endpoint (/mcp/{aiType} and /mcp/{aiType}/{routingId}) ----
    private void handleMcp(HttpExchange ex) throws IOException {
        try {
            McpHookServerUtil.addCors(ex);
            String method = ex.getRequestMethod();
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "MCP {0} {1}", new Object[]{method, ex.getRequestURI()});
            }

            if ("OPTIONS".equalsIgnoreCase(method)) {
                ex.sendResponseHeaders(204, -1);
                return;
            }
            if ("GET".equalsIgnoreCase(method)) {
                // Per the MCP Streamable-HTTP spec, a client MAY open a GET/SSE
                // stream for SERVER-initiated requests/notifications, and the server
                // MUST return either text/event-stream or 405 if it offers no such
                // stream. This server is request/response only (it never pushes
                // server-initiated messages), so it returns 405 — the definitive
                // "no SSE stream" signal. The previous "200 then immediately close"
                // advertised a stream and then killed it, so the client treated it
                // as broken and reconnected in a loop ("MCP server is connecting").
                // 405 stops that loop without holding a worker thread per connection.
                ex.sendResponseHeaders(405, -1);
                return;
            }
            if (!"POST".equalsIgnoreCase(method)) {
                ex.sendResponseHeaders(405, -1);
                return;
            }

            String body;
            try (InputStream in = ex.getRequestBody()) {
                byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
                if (bytes.length > MAX_BODY_BYTES) {
                    McpHookServerUtil.sendJson(ex, 413, "{\"error\":\"request too large\"}");
                    return;
                }
                body = new String(bytes, StandardCharsets.UTF_8);
            }
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "MCP body: {0}", McpHookServerUtil.redactSecrets(body));
            }

            JsonObject req;
            try {
                req = McpHookServerUtil.GSON.fromJson(body, JsonObject.class);
            }
            catch (JsonSyntaxException e) {
                McpHookServerUtil.sendJson(ex, 400, "{\"error\":\"bad json\"}");
                return;
            }
            if (req == null) {
                McpHookServerUtil.sendJson(ex, 400, "{\"error\":\"bad json\"}");
                return;
            }

            // The MCP JSON-RPC envelope we serve — a different vocabulary from
            // Claude's hook payload handled above, hence a different enum.
            String idKey = McpProtocolKeyEnum.ID.key();
            String methodKey = McpProtocolKeyEnum.METHOD.key();
            if (!req.has(idKey) || req.get(idKey).isJsonNull()) {
                ex.sendResponseHeaders(202, -1);
                return;
            }

            JsonElement id = req.get(idKey);
            JsonElement methodEl = req.has(methodKey) ? req.get(methodKey) : null;
            String rpcMethod = (methodEl != null && !methodEl.isJsonNull() && methodEl.isJsonPrimitive())
                               ? methodEl.getAsString() : "";

            McpEndpointRoute route = McpEndpointRoute.parse(ex.getRequestURI().getPath());
            AiTypeEnum aiType = route.typeKey() != null ? AiTypeEnum.fromKey(route.typeKey()) : null;
            if (aiType == null && route.typeKey() != null && WARNED_AI_TYPES.add(route.typeKey())) {
                LOG.log(Level.WARNING, "Unknown MCP endpoint AI type {0}; treating it as absent", route.typeKey());
            }
            // A session-addressed URL answers from that session's own tool set. An address that names no open session
            // is refused rather than served the per-type list: failing open would hand every tool to a stale client.
            AbstractAiSession routedSession = null;
            String endpointRefusal = null;
            if (route.kind() == McpEndpointRoute.Kind.INVALID) {
                endpointRefusal = UNKNOWN_ENDPOINT_MESSAGE;
            }
            else if (route.kind() == McpEndpointRoute.Kind.SESSION) {
                routedSession = sessionForRoute(route, aiType);
                if (routedSession == null) {
                    endpointRefusal = UNKNOWN_ENDPOINT_MESSAGE;
                }
            }

            JsonObject params = McpHookServerUtil.obj(req, McpProtocolKeyEnum.PARAMS.key());

            switch (rpcMethod) {
                case "initialize" -> {
                    if (endpointRefusal != null) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32600, endpointRefusal));
                        return;
                    }
                    Set<McpToolEnum> stubHidden = routedSession != null ? hiddenToolsOf(routedSession) : Set.of();
                    // The list-style lines name only the visible tools; the filter then removes any remaining
                    // sentence that names a hidden one.
                    String instructions = HiddenToolTextFilter.omitSentencesReferencing(
                            McpHookServerUtil.getInitializeStub(
                                    aiType != null ? aiType.getMcpOptions() : Set.of(), stubHidden),
                            stubHidden);
                    JsonObject result = new JsonObject();
                    String clientProto = McpHookServerUtil.str(params, McpProtocolKeyEnum.PROTOCOL_VERSION.key());
                    result.addProperty(McpProtocolKeyEnum.PROTOCOL_VERSION.key(),
                                       clientProto != null && !clientProto.isBlank() ? clientProto : "2024-11-05");
                    JsonObject caps = new JsonObject();
                    caps.add(McpProtocolKeyEnum.TOOLS.key(), new JsonObject());
                    result.add(McpProtocolKeyEnum.CAPABILITIES.key(), caps);
                    JsonObject info = new JsonObject();
                    info.addProperty(McpProtocolKeyEnum.NAME.key(), StringConst.PLUGIN_ID);
                    info.addProperty(McpProtocolKeyEnum.VERSION.key(), "1.0");
                    result.add(McpProtocolKeyEnum.SERVER_INFO.key(), info);
                    result.addProperty(McpProtocolKeyEnum.INSTRUCTIONS.key(), instructions);
                    McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpOk(id, result));
                }
                case "tools/list" -> {
                    if (endpointRefusal != null) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32600, endpointRefusal));
                        return;
                    }
                    Map<McpToolEnum, McpToolInterface> handlers;
                    Set<McpToolEnum> hiddenTools = Set.of();
                    if (routedSession != null) {
                        Map<McpToolEnum, McpToolInterface> allHandlers = routedSession.getMcpToolHandlers();
                        handlers = McpToolAccess.effectiveTools(routedSession.getSettings(), allHandlers);
                        hiddenTools = HiddenToolTextFilter.hiddenFrom(allHandlers, handlers);
                    }
                    else {
                        handlers = aiType != null ? McpInstructionRegistry.getHandlers(aiType) : Map.of();
                    }
                    Set<McpInstructionOptionEnum> toolOptions
                            = aiType != null ? aiType.getMcpOptions() : Set.of();
                    JsonObject result = new JsonObject();
                    JsonArray tools = new JsonArray();
                    for (McpToolInterface h : handlers.values()) {
                        JsonObject schema = h.schema(toolOptions);
                        tools.add(hiddenTools.isEmpty()
                                  ? schema
                                  : HiddenToolTextFilter.omitHiddenReferencesInDescriptions(schema, hiddenTools));
                    }
                    if (routedSession != null) {
                        for (ExternalToolCatalog.ExternalToolEntry entry : ExternalToolCatalog.toolsFor(routedSession)) {
                            tools.add(ExternalToolCatalog.schemaObject(entry, toolOptions));
                        }
                    }
                    result.add(McpProtocolKeyEnum.TOOLS.key(), tools);
                    McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpOk(id, result));
                }
                case "tools/call" -> {
                    // The envelope key is MCP's; what is inside it are OUR tool
                    // properties. Two vocabularies, one line apart.
                    JsonObject argsObj = McpHookServerUtil.obj(params, McpProtocolKeyEnum.ARGUMENTS.key());
                    String sessionId = McpHookServerUtil.str(argsObj, McpToolPropertyEnum.SESSION_ID.key());
                    String secretKey = McpHookServerUtil.str(argsObj, McpToolPropertyEnum.SECRET_KEY.key());

                    // Both failures used to read "Authentication failed", which
                    // tells the model nothing it can act on — it cannot see which
                    // of the two values we objected to, or that its own identity
                    // block is the fix. Named separately so a model that dropped
                    // or corrupted a credential can repair the call itself
                    // instead of retrying the same broken arguments.
                    if (sessionId == null || secretKey == null) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32600,
                                                                                       "Authentication failed: "
                                                                                       + McpToolPropertyEnum.SESSION_ID.key() + " and "
                                                                                       + McpToolPropertyEnum.SECRET_KEY.key()
                                                                                       + " are both required on every tool call. Copy them verbatim from your session identity block."));
                        return;
                    }

                    if (!AiSessionInboxBroker.getInstance().validateSecret(sessionId, secretKey)) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32600,
                                                                                       "Authentication failed: no session matches that "
                                                                                       + McpToolPropertyEnum.SESSION_ID.key() + "/"
                                                                                       + McpToolPropertyEnum.SECRET_KEY.key()
                                                                                       + " pair. Re-read your session identity block and copy both values exactly, character for character."));
                        return;
                    }

                    AbstractAiSession session = SessionRegistry.get(sessionId);

                    if (session == null) {
                        McpHookServerUtil.sendJson(ex, 200,
                                                   McpHookServerUtil.mcpError(id, -32600, "Unknown session"));
                        return;
                    }

                    String routeRefusal = routeCallRefusal(route, aiType, session);
                    if (routeRefusal != null) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32600, routeRefusal));
                        return;
                    }

                    String requestedName = McpHookServerUtil.str(params, McpProtocolKeyEnum.NAME.key());
                    McpToolEnum requestedTool = McpToolEnum.of(requestedName);
                    // Enforced from the live settings on every call, including the transitional legacy path, so
                    // a client holding an older tool list cannot reach a tool the session has since switched off.
                    if (requestedTool != null && hiddenToolsOf(session).contains(requestedTool)) {
                        // Names the layer that refuses (MCP group switch, or the config setting beneath it).
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32601,
                                                                                       McpToolAccess.unavailableMessage(
                                                                                               session.getSettings(), requestedTool,
                                                                                               session.getMcpToolHandlers().get(requestedTool))));
                        return;
                    }
                    if (requestedTool == null && requestedName != null && ExternalToolCatalog.find(session, requestedName) != null
                            && !session.getAiSession().isInstructionsLoaded()) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpTextResult(id,
                                                                                            "BLOCKED: call GetInstructions before using "
                                                                                            + requestedName
                                                                                            + ". It returns the plugin usage guide and unlocks the other tools. "
                                                                                            + "Call GetInstructions now, then retry."));
                        return;
                    }
                    if (isToolGated(session.getAiSession().isInstructionsLoaded(), requestedTool)) {
                        McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpTextResult(id,
                                                                                            "BLOCKED: call GetInstructions before using "
                                                                                            + (requestedName != null ? requestedName : "this tool")
                                                                                            + ". It returns the plugin usage guide and unlocks the other tools. "
                                                                                            + "Call GetInstructions now, then retry."));
                        return;
                    }

                    handleMcpToolCall(ex, req, id, session,
                                      RawJsonArgumentScanner.duplicateKeys(body, McpProtocolKeyEnum.PARAMS.key(),
                                                                           McpProtocolKeyEnum.ARGUMENTS.key()));
                }
                default ->
                    McpHookServerUtil.sendJson(ex, 200,
                                               McpHookServerUtil.mcpError(id, -32601, "Method not found: " + rpcMethod));
            }
        }
        finally {
            try {
                ex.close();
            }
            catch (Exception ignored) {
            }
        }
    }

    private static final String UNKNOWN_ENDPOINT_MESSAGE
            = "Unknown MCP endpoint: this address does not belong to any open session. "
            + "Reconnect using the MCP URL configured for your own session.";

    /**
     * The open session of {@code type} whose routing id is {@code route}'s, or null. Never generates a routing id: an
     * address nobody was given must not resolve.
     */
    private static AbstractAiSession sessionForRoute(McpEndpointRoute route, AiTypeEnum type) {
        if (type == null) {
            return null;
        }
        AbstractAiSession owner = null;
        for (AbstractAiSession candidate : SessionRegistry.allSessions()) {
            if (!ownsRoute(candidate, type, route.routingId())) {
                continue;
            }
            // The registry can contain aliases for one session. A second distinct owner makes this
            // address ambiguous, so refuse it rather than arbitrarily exposing either session's tools.
            if (owner != null && owner.getAiSession() != candidate.getAiSession()) {
                return null;
            }
            owner = candidate;
        }
        return owner;
    }

    private static boolean ownsRoute(AbstractAiSession session, AiTypeEnum type, String routingId) {
        AiSessionSettings settings = session.getSettings();
        return session.getType() == type && settings != null && routingId.equals(settings.mcpRoutingId());
    }

    /**
     * Why a {@code tools/call} arriving on {@code route} must be refused for the already-authenticated {@code session},
     * or null if the route allows it. A routing id is an address, not a credential, so a call on someone else's URL is
     * refused even though its own sessionId and secret are valid.
     */
    private static String routeCallRefusal(McpEndpointRoute route, AiTypeEnum type, AbstractAiSession session) {
        return switch (route.kind()) {
            case LEGACY ->
                null;
            case INVALID ->
                UNKNOWN_ENDPOINT_MESSAGE;
            case SESSION -> {
                AbstractAiSession owner = sessionForRoute(route, type);
                if (owner == null) {
                    yield UNKNOWN_ENDPOINT_MESSAGE;
                }
                yield owner.getAiSession() == session.getAiSession()
                      ? null
                      : "Wrong MCP endpoint: this address belongs to a different session than the sessionId you supplied. "
                + "Use the MCP URL configured for your own session.";
            }
        };
    }

    private static Set<McpToolEnum> hiddenToolsOf(AbstractAiSession session) {
        Map<McpToolEnum, McpToolInterface> all = session.getMcpToolHandlers();
        return HiddenToolTextFilter.hiddenFrom(all, McpToolAccess.effectiveTools(session.getSettings(), all));
    }

    private void handleMcpToolCall(HttpExchange ex, JsonObject req, JsonElement id,
                                   AbstractAiSession session, Map<String, Integer> duplicateCounts) throws IOException {
        JsonObject params = McpHookServerUtil.obj(req, McpProtocolKeyEnum.PARAMS.key());
        String toolName = McpHookServerUtil.str(params, McpProtocolKeyEnum.NAME.key());
        JsonObject argsObj = McpHookServerUtil.obj(params, McpProtocolKeyEnum.ARGUMENTS.key());

        McpToolEnum tool = McpToolEnum.of(toolName);
        // Inside the try, so an external tool's failure becomes the same MCP error a built-in's does.
        try {
            if (tool == null) {
                if (ExternalToolCatalog.find(session, toolName) == null) {
                    String refusal = ExternalToolCatalog.refusalMessage(toolName);
                    McpHookServerUtil.sendJson(ex, 200,
                                               McpHookServerUtil.mcpError(id, -32601, refusal != null
                                                                                      ? refusal : "Unknown tool: " + toolName));
                    return;
                }
                // The same duplicate-parameter rule the built-in tools apply, before any external call.
                String duplicateMessage = McpToolInvoker.duplicateParametersMessage(toolName, duplicateCounts);
                if (!duplicateMessage.isEmpty()) {
                    // Logged as the built-ins log a refused call, but with the credentials removed first.
                    JsonObject logged = argsObj == null ? new JsonObject() : argsObj.deepCopy();
                    logged.remove(McpToolPropertyEnum.SESSION_ID.key());
                    logged.remove(McpToolPropertyEnum.SECRET_KEY.key());
                    McpHookServerUtil.logToolUse(session.getSessionName(), toolName, logged);
                    McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpError(id, -32602, duplicateMessage));
                    return;
                }
                String externalResult = ExternalToolCatalog.call(this, session, toolName, argsObj);
                McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpTextResult(id, externalResult));
                return;
            }
            McpToolInterface handler = session.getMcpToolHandlers().get(tool);
            if (handler == null) {
                McpHookServerUtil.sendJson(ex, 200,
                                           McpHookServerUtil.mcpError(id, -32601, "Unhandled tool: " + toolName));
                return;
            }
            // McpToolInvoker logs the call — see the note there on why it moved.
            McpToolResult result = McpToolInvoker.invokeResult(tool, handler, argsObj, session, duplicateCounts);
            McpHookServerUtil.sendJson(ex, 200, McpHookServerUtil.mcpResult(id, result));
        }
        catch (McpArgumentException e) {
            McpHookServerUtil.sendJson(ex, 200,
                                       McpHookServerUtil.mcpError(id, e.getCode(), e.getMessage()));
        }
        catch (IOException e) {
            throw e;
        }
        catch (Exception e) {
            if (PluginSettings.isLogToolUse()) {
                Exceptions.printStackTrace(e);
            }
            else {
                LOG.log(Level.FINE, "Tool failure: " + toolName, e);
            }
            McpHookServerUtil.sendJson(ex, 200,
                                       McpHookServerUtil.mcpError(id, -32603, "Internal error: " + e.getMessage()));
        }
    }
}
