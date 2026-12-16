package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.ConfirmEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpToolInvoker;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.SessionFileScopeRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tempfile.TempFileDirEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tempfile.TempFileSpooler;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.TimeoutEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.files.ReviewedWrite;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.system.UrlAccessPolicy;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ui.OpenProjects;

/**
 * Runs one external MCP tool for a session. The adapter is where the per-tool rules of a built-in tool are applied to
 * an external one: argument validation, the path, project and URL checks, the file locks, the handler's time limit and
 * the review of any proposed file change and confirmation of actions.
 * <p>
 * The call runs in five steps:
 * <ol>
 * <li>Refuse a tool suspended after repeated timeouts.</li>
 * <li>Validate the arguments: required and unknown keys, types, the per-argument size cap, and the semantic checks of
 * each parameter type. Path arguments are replaced by their normalised real paths, so the handler never sees the raw
 * spelling.</li>
 * <li>Confirm actions before taking any file locks. Run the handler on a bounded executor while holding a shared read
 * lock on the path arguments. Only the handler runs on the executor; the lock is taken and released on the calling
 * thread. A call with no path arguments takes no lock. A proposal is applied later, under ReviewedWrite's own mutation
 * lock.</li>
 * <li>Parse the handler's reply strictly. A read or action returns text. A write returns a proposal.</li>
 * <li>Apply a proposal, after the lock is released, through {@link ReviewedWrite}, which opens the diff panel and
 * rechecks the file before writing.</li>
 * </ol>
 * <p>
 * The read lock is held while the caller waits for the handler, up to the handler's timeout. A handler that times out
 * is sent an interrupt, but one that ignores it may keep running after the lock is released. Such a thread is counted
 * as stuck until it really finishes, and a plugin with as many stuck threads as its pool has threads is suspended.
 */
public final class ExternalToolAdapter {

    /**
     * The largest value of one argument, in characters.
     */
    static final int MAX_ARGUMENT_CHARS = 64 * 1024;

    /**
     * The largest read result, in UTF-8 bytes.
     */
    static final int MAX_RESULT_BYTES = 256 * 1024;

    /**
     * How long a read handler may run before it is cancelled.
     */
    static final long READ_TIMEOUT_MILLIS = 30_000L;

    /**
     * How long a write handler may run before it is cancelled.
     */
    static final long WRITE_TIMEOUT_MILLIS = 120_000L;

    /**
     * Consecutive timeouts after which a tool is suspended until {@link #resetSuspension} is called.
     */
    static final int TIMEOUTS_BEFORE_SUSPENSION = 3;

    /**
     * The largest arguments object, measured as its JSON text, in characters.
     */
    static final int MAX_ARGUMENTS_CHARS = 256 * 1024;

    /**
     * Threads in each plugin's pool, so one plugin cannot occupy another's threads.
     */
    static final int THREADS_PER_PLUGIN = 2;

    /**
     * How long an idle plugin thread lives before it is released; the core threads time out too.
     */
    static final long IDLE_THREAD_KEEP_ALIVE_MILLIS = 60_000L;

    private static final int RUNNING = 0;
    private static final int FINISHED = 1;
    private static final int ABANDONED = 2;

    private static final String NOT_AN_ARGUMENT = "Error: the proposal names a file that is not an argument of this call";

    private final Function<String, ExecutorService> poolFactory;
    private final Map<String, PluginPool> pools = new ConcurrentHashMap<>();
    private final long readTimeoutMillis;
    private final long writeTimeoutMillis;
    private final Map<String, Integer> consecutiveTimeouts = new ConcurrentHashMap<>();

    public ExternalToolAdapter() {
        this(ExternalToolAdapter::newPluginPool, READ_TIMEOUT_MILLIS, WRITE_TIMEOUT_MILLIS);
    }

    ExternalToolAdapter(Function<String, ExecutorService> poolFactory, long readTimeoutMillis,
                        long writeTimeoutMillis) {
        this.poolFactory = Objects.requireNonNull(poolFactory, "poolFactory");
        this.readTimeoutMillis = readTimeoutMillis;
        this.writeTimeoutMillis = writeTimeoutMillis;
    }

    /**
     * The reply to a call that found every thread of its plugin busy and so never started. Names the tool, as every
     * refusal does, so the model can match it to the call it made.
     */
    static String busyMessage(String wireName) {
        return "Error: " + wireName + " is busy; try again later";
    }

    /**
     * The pool for one plugin, created on first use. The key is the plugin id.
     */
    private PluginPool poolFor(String pluginKey) {
        return pools.computeIfAbsent(pluginKey, key -> new PluginPool(poolFactory.apply(key), new AtomicInteger()));
    }

    /**
     * Runs one call of an external tool. The project roots sent to the handler are the session's own roots when it is
     * restricted, otherwise the open projects.
     *
     * @return the text to show the model: a read's text, a write's outcome, or an {@code Error:} message
     */
    public String call(McpHookServer server, AbstractAiSession session, String moduleDisplayName,
                       ExternalToolDescriptor descriptor, ExternalToolSpec tool, JsonObject arguments,
                       Function<String, String> handler) {
        return call(server, session, moduleDisplayName, descriptor, tool, arguments, handler,
                    projectRootsFor(server, session));
    }

    String call(McpHookServer server, AbstractAiSession session, String moduleDisplayName,
                ExternalToolDescriptor descriptor, ExternalToolSpec tool, JsonObject arguments,
                Function<String, String> handler, List<String> projectRoots) {
        String wire = wireName(descriptor, tool);
        if (isSuspended(wire, descriptor.id(), tool)) {
            return "Error: " + wire + " is suspended after repeated timeouts";
        }
        if (server == null || session == null || session.getId() == null) {
            return "Error: no active session";
        }
        Checked checked;
        try {
            checked = check(server, session, tool, arguments);
        }
        catch (ArgumentRefusal refusal) {
            return refusal.getMessage();
        }
        if (tool.kind() == ExternalToolKind.ACTION) {
            String denial = confirmAction(session, moduleDisplayName, wire, tool, checked);
            if (denial != null) {
                return denial;
            }
        }
        JsonObject request = envelope(tool, checked.arguments(), projectRoots);
        long timeout = tool.kind() == ExternalToolKind.READ ? readTimeoutMillis : writeTimeoutMillis;
        AtomicReference<Reply> reply = new AtomicReference<>();
        Runnable runHandler = () -> reply.set(runHandler(wire, descriptor.id(), request, handler, timeout));
        String sessionId = session.getId();
        String locked = checked.lockPaths().isEmpty()
                        ? runWithoutLock(runHandler)
                        : McpToolInvoker.withFileRead(sessionId, checked.lockPaths(), () -> {
                                                  runHandler.run();
                                                  return "";
                                              });
        Reply result = reply.get();
        if (result == null) {
            // The lock layer refused the call before the handler ran; its message says why.
            return locked;
        }
        if (result.refusal() != null) {
            return result.refusal();
        }
        return interpret(server, session, moduleDisplayName, wire, tool, checked, result.json());
    }

    private static String confirmAction(AbstractAiSession session, String moduleDisplayName, String wire,
                                        ExternalToolSpec tool, Checked checked) {
        String denial = "Error: the user denied " + wire;
        AiProcessEventListener listener = session.getAiProcessEventListener();
        if (listener == null) {
            return denial;
        }
        StringBuilder display = new StringBuilder(tool.description());
        for (Map.Entry<String, JsonElement> argument : checked.arguments().entrySet()) {
            JsonElement element = argument.getValue();
            String value = element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                           ? element.getAsString() : element.toString();
            if (value.length() > 200) {
                value = value.substring(0, 200) + "…";
            }
            display.append("\n").append(argument.getKey()).append(": ").append(value);
        }
        CompletableFuture<PermissionDecision> future = new CompletableFuture<>();
        try {
            String filePath = checked.filePaths().isEmpty() ? null : checked.filePaths().get(0);
            listener.onAiProcessEvent(new ConfirmEvent(wire + " (" + moduleDisplayName + ")", display.toString(),
                                                       filePath, null, future));
            PermissionDecision decision = future.get(TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis(), TimeUnit.MILLISECONDS);
            if (decision != null && decision.allow()) {
                return null;
            }
            if (decision != null && decision.message() != null && !decision.message().isBlank()) {
                return denial + ": " + decision.message().trim();
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        catch (Exception e) {
            // Refuse when the prompt fails or times out.
        }
        finally {
            future.complete(PermissionDecision.denied(null));
        }
        return denial;
    }

    /**
     * Runs the handler for a call with no path arguments: nothing to lock, so the file lock layer is not entered.
     */
    private static String runWithoutLock(Runnable runHandler) {
        runHandler.run();
        return "";
    }

    /**
     * Clears one tool's suspension, so it may run again. Called by the options UI.
     */
    public void resetSuspension(String wireName) {
        consecutiveTimeouts.remove(wireName);
    }

    /**
     * Clears every tool's suspension at once. Called when the user resets external tools from the options store.
     */
    public void resetAllSuspensions() {
        consecutiveTimeouts.clear();
        // A pool with stuck threads is discarded, so the next call gets fresh threads.
        for (Map.Entry<String, PluginPool> entry : pools.entrySet()) {
            if (entry.getValue().stuck().get() > 0) {
                discardPool(entry.getKey());
            }
        }
    }

    /**
     * Shuts down and forgets every plugin pool whose plugin is not in {@code pluginIds}, so a disabled or updated
     * module's threads, and its class loader, can be released. A later call for a dropped plugin creates a fresh pool.
     */
    public void retainPools(Set<String> pluginIds) {
        for (Map.Entry<String, PluginPool> entry : pools.entrySet()) {
            if (!pluginIds.contains(entry.getKey()) && pools.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().executor().shutdownNow();
            }
        }
    }

    /**
     * Shuts down a plugin's pool. The stuck count goes with it, so the next call gets a fresh pool and a fresh count.
     */
    private void discardPool(String pluginKey) {
        PluginPool removed = pools.remove(pluginKey);
        if (removed != null) {
            removed.executor().shutdownNow();
        }
    }

    /**
     * The name a tool is known by on the wire: the plugin id, an underscore, then the tool name.
     */
    static String wireName(ExternalToolDescriptor descriptor, ExternalToolSpec tool) {
        return descriptor.id() + "_" + tool.name();
    }

    /**
     * A write or action suspends its tool on the first timeout, because it may still be changing its target. A read
     * keeps the three-strikes rule.
     */
    private boolean isSuspended(String wire, String pluginKey, ExternalToolSpec tool) {
        int threshold = tool.kind() == ExternalToolKind.READ ? TIMEOUTS_BEFORE_SUSPENSION : 1;
        return consecutiveTimeouts.getOrDefault(wire, 0) >= threshold
                || stuckCount(pluginKey) >= THREADS_PER_PLUGIN;
    }

    /**
     * Handlers of a plugin that timed out and have not yet returned. Each still holds one of the plugin's threads.
     */
    private int stuckCount(String pluginKey) {
        PluginPool holder = pools.get(pluginKey);
        return holder == null ? 0 : holder.stuck().get();
    }

    private Reply runHandler(String wire, String pluginKey, JsonObject request,
                             Function<String, String> handler, long timeoutMillis) {
        AtomicBoolean started = new AtomicBoolean();
        AtomicInteger state = new AtomicInteger(RUNNING);
        PluginPool holder = poolFor(pluginKey);
        ExecutorService pool = holder.executor();
        AtomicInteger stuck = holder.stuck();
        Future<String> future;
        try {
            future = pool.submit(() -> {
                started.set(true);
                try {
                    return handler.apply(request.toString());
                }
                finally {
                    if (!state.compareAndSet(RUNNING, FINISHED)) {
                        // The call gave up on this handler, so its thread is no longer stuck.
                        stuck.decrementAndGet();
                    }
                }
            });
        }
        catch (RejectedExecutionException e) {
            // Refused at once, and never counted as a timeout. A shut-down pool (dropped, or discarded by a reset that
            // raced this call) is unavailable; a full pool is busy.
            return Reply.refusal(pool.isShutdown()
                                 ? "Error: " + wire + " is unavailable; try again"
                                 : busyMessage(wire));
        }
        try {
            String json = future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            consecutiveTimeouts.remove(wire);
            return json == null
                   ? Reply.refusal("Error: " + wire + " returned an invalid response")
                   : Reply.json(json);
        }
        catch (TimeoutException e) {
            future.cancel(true);
            if (!started.get()) {
                // The task was handed to a thread that had not run it by the deadline. That happens only when a thread
                // is slow to start under heavy load. The handler never ran, so this is busy, and it is not counted.
                return Reply.refusal(busyMessage(wire));
            }
            if (state.compareAndSet(RUNNING, ABANDONED)) {
                // The handler is still running and may ignore the interrupt, so its thread stays busy until it returns.
                stuck.incrementAndGet();
            }
            consecutiveTimeouts.merge(wire, 1, Integer::sum);
            return Reply.refusal("Error: " + wire + " timed out");
        }
        catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof InterruptedException || cause instanceof CancellationException) {
                return Reply.refusal("Error: " + wire + " was cancelled");
            }
            return Reply.refusal("Error: " + wire + " " + cause.getClass().getName() + ": " + cause.getMessage());
        }
        catch (CancellationException e) {
            return Reply.refusal("Error: " + wire + " was cancelled");
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Reply.refusal("Error: " + wire + " was cancelled");
        }
    }

    /**
     * Validates the arguments and their semantic checks. Returns the normalised arguments and the paths to lock.
     *
     * @throws ArgumentRefusal when an argument is refused; the message is the caller's answer
     */
    private static Checked check(McpHookServer server, AbstractAiSession session, ExternalToolSpec tool,
                                 JsonObject arguments) {
        if (arguments != null && arguments.toString().length() > MAX_ARGUMENTS_CHARS) {
            throw refusal("Error: the arguments are larger than 256 KB");
        }
        JsonObject input = arguments == null ? new JsonObject() : arguments;
        Set<String> declared = new HashSet<>();
        for (ExternalParamSpec param : tool.parameters()) {
            declared.add(param.name());
        }
        for (String key : input.keySet()) {
            if (!declared.contains(key)) {
                throw refusal("Error: unknown argument " + key);
            }
        }
        JsonObject normalised = new JsonObject();
        List<String> filePaths = new ArrayList<>();
        List<String> lockPaths = new ArrayList<>();
        for (ExternalParamSpec param : tool.parameters()) {
            JsonElement value = input.get(param.name());
            if (value == null || value.isJsonNull()) {
                if (param.required()) {
                    throw refusal("Error: " + param.name() + " is required");
                }
                continue;
            }
            ExternalParamType type = param.type();
            if (type.isArray()) {
                normalised.add(param.name(), checkArray(param, value));
            }
            else if (type == ExternalParamType.FILE_PATH || type == ExternalParamType.DIRECTORY_PATH) {
                String real = checkedPath(server, session, param.name(), checkString(param.name(), value));
                normalised.addProperty(param.name(), real);
                lockPaths.add(real);
                if (type == ExternalParamType.FILE_PATH) {
                    filePaths.add(real);
                }
            }
            else if (type == ExternalParamType.PROJECT_PATH) {
                String raw = checkString(param.name(), value);
                if (!McpHookServer.isProjectFileAllowed(server, session.getId(), raw)) {
                    throw refusal(McpHookServer.fileAccessDeniedMessage(server, session.getId(), raw));
                }
                Path real = SessionFileScopeRegistry.realPathOrNull(raw);
                if (real == null) {
                    throw refusal("Error: " + param.name() + " is not a usable path");
                }
                normalised.addProperty(param.name(), real.toString());
            }
            else if (type == ExternalParamType.URL) {
                String raw = checkString(param.name(), value);
                String denial = UrlAccessPolicy.denialOrNull(session.getSettings(), raw);
                if (denial != null) {
                    throw refusal(denial);
                }
                normalised.add(param.name(), value);
            }
            else {
                checkWire(param.name(), type.wireType(), value);
                normalised.add(param.name(), value);
            }
        }
        return new Checked(normalised, filePaths, lockPaths);
    }

    /**
     * A path argument as the handler will see it: allowed for this tool's kind, and resolved to its real path.
     */
    private static String checkedPath(McpHookServer server, AbstractAiSession session, String name, String raw) {
        String sessionId = session.getId();
        if (!McpHookServer.isProjectFileAllowed(server, sessionId, raw)) {
            throw refusal(McpHookServer.fileAccessDeniedMessage(server, sessionId, raw));
        }
        Path real = SessionFileScopeRegistry.realPathOrNull(raw);
        if (real == null) {
            throw refusal("Error: " + name + " is not a usable path");
        }
        return real.toString();
    }

    private static String checkString(String name, JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw refusal("Error: " + name + " must be text");
        }
        String text = value.getAsString();
        if (text.length() > MAX_ARGUMENT_CHARS) {
            throw refusal("Error: " + name + " is larger than 64 KB");
        }
        return text;
    }

    private static JsonArray checkArray(ExternalParamSpec param, JsonElement value) {
        if (!value.isJsonArray()) {
            throw refusal("Error: " + param.name() + " must be a list");
        }
        JsonArray items = value.getAsJsonArray();
        for (JsonElement item : items) {
            checkWire(param.name(), param.type().wireType(), item);
        }
        return items;
    }

    /**
     * Checks one value against a wire type: string, integer, number or boolean. An integer has no fraction.
     */
    private static void checkWire(String name, String wire, JsonElement value) {
        switch (wire) {
            case "string" ->
                checkString(name, value);
            case "integer" -> {
                BigDecimal number = number(name, value, "a whole number");
                if (number.stripTrailingZeros().scale() > 0) {
                    throw refusal("Error: " + name + " must be a whole number");
                }
            }
            case "number" ->
                number(name, value, "a number");
            case "boolean" -> {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                    throw refusal("Error: " + name + " must be true or false");
                }
            }
            default ->
                throw refusal("Error: " + name + " has an unsupported type");
        }
    }

    private static BigDecimal number(String name, JsonElement value, String phrase) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw refusal("Error: " + name + " must be " + phrase);
        }
        return value.getAsBigDecimal();
    }

    /**
     * The real path of a proposal's file name, as a string; null when it cannot be resolved.
     */
    private static String normalisedOrNull(String raw) {
        Path real = SessionFileScopeRegistry.realPathOrNull(raw);
        return real == null ? null : real.toString();
    }

    private static JsonObject envelope(ExternalToolSpec tool, JsonObject arguments, List<String> projectRoots) {
        JsonObject request = new JsonObject();
        request.addProperty("aicoderTools", ExternalToolDescriptor.CONTRACT_VERSION);
        request.addProperty("tool", tool.name());
        request.add("arguments", arguments);
        JsonArray roots = new JsonArray();
        for (String root : projectRoots) {
            roots.add(root);
        }
        request.add("projectRoots", roots);
        request.add("ext", new JsonObject());
        return request;
    }

    /**
     * Strictly parses the handler's reply and returns what it means for the caller. Applies a proposal when there is
     * one. The label is the tool name the diff panel and the log show: the wire name and the module.
     */
    private static String interpret(McpHookServer server, AbstractAiSession session, String moduleDisplayName,
                                    String wire, ExternalToolSpec tool, Checked checked, String json) {
        String invalid = "Error: " + wire + " returned an invalid response";
        String toolLabel = wire + " (" + moduleDisplayName + ")";
        List<String> duplicates = new ArrayList<>();
        JsonObject object;
        try {
            JsonElement element = StrictJson.read(json, duplicates);
            if (!duplicates.isEmpty() || !element.isJsonObject()) {
                return invalid;
            }
            object = element.getAsJsonObject();
        }
        catch (IOException | RuntimeException e) {
            return invalid;
        }
        int variants = (object.has("error") ? 1 : 0) + (object.has("text") ? 1 : 0)
                + (object.has("proposal") ? 1 : 0);
        if (variants != 1) {
            return invalid;
        }
        if (object.has("error")) {
            return isString(object.get("error")) ? "Error: " + object.get("error").getAsString() : invalid;
        }
        if (tool.kind() != ExternalToolKind.WRITE) {
            if (!isString(object.get("text"))) {
                return invalid;
            }
            return readResult(object.get("text").getAsString(), session == null ? null : session.getId());
        }
        if (!object.has("proposal") || !object.get("proposal").isJsonObject()) {
            return invalid;
        }
        return applyProposal(server, session, checked, object.getAsJsonObject("proposal"), invalid, toolLabel);
    }

    static String readResult(String text, String sessionId) {
        int size = text.getBytes(StandardCharsets.UTF_8).length;
        if (size <= MAX_RESULT_BYTES) {
            return text;
        }
        Path file = TempFileSpooler.spool(sessionId, TempFileDirEnum.TOOL_RESULTS, "external-tool", ".txt", text);
        return file == null ? "Error: the result is too large (over 256 KB); ask for less"
               : "Full external tool result (" + size + " bytes) written to: " + file.toAbsolutePath();
    }

    private static String applyProposal(McpHookServer server, AbstractAiSession session, Checked checked,
                                        JsonObject proposal, String invalid, String toolLabel) {
        if (proposal.has("edits") == proposal.has("create")) {
            return invalid;
        }
        if (proposal.has("edits")) {
            return applyEdits(server, session, checked, proposal.get("edits"), invalid, toolLabel);
        }
        if (proposal.has("create")) {
            return applyCreate(server, session, checked, proposal.get("create"), invalid, toolLabel);
        }
        return invalid;
    }

    private static String applyEdits(McpHookServer server, AbstractAiSession session, Checked checked,
                                     JsonElement edits, String invalid, String toolLabel) {
        if (!edits.isJsonArray() || edits.getAsJsonArray().isEmpty()) {
            return invalid;
        }
        String path = null;
        List<ReviewedWrite.Edit> list = new ArrayList<>();
        for (JsonElement item : edits.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                return invalid;
            }
            JsonObject edit = item.getAsJsonObject();
            if (!isString(edit.get("filePath")) || !isString(edit.get("oldString")) || !isString(edit.get("newString"))) {
                return invalid;
            }
            boolean replaceAll = false;
            if (edit.has("replaceAll")) {
                JsonElement flag = edit.get("replaceAll");
                if (!flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean()) {
                    return invalid;
                }
                replaceAll = flag.getAsBoolean();
            }
            String editPath = normalisedOrNull(edit.get("filePath").getAsString());
            if (editPath == null) {
                return NOT_AN_ARGUMENT;
            }
            if (path == null) {
                path = editPath;
            }
            else if (!path.equals(editPath)) {
                return "Error: a proposal may change only one file";
            }
            list.add(new ReviewedWrite.Edit(edit.get("oldString").getAsString(),
                                            edit.get("newString").getAsString(), replaceAll));
        }
        if (!checked.filePaths().contains(path)) {
            return NOT_AN_ARGUMENT;
        }
        return ReviewedWrite.edits(server, session, path, list, false, true, toolLabel);
    }

    private static String applyCreate(McpHookServer server, AbstractAiSession session, Checked checked,
                                      JsonElement create, String invalid, String toolLabel) {
        if (!create.isJsonObject()) {
            return invalid;
        }
        JsonObject object = create.getAsJsonObject();
        if (!isString(object.get("filePath")) || !isString(object.get("content"))) {
            return invalid;
        }
        String path = normalisedOrNull(object.get("filePath").getAsString());
        if (path == null || !checked.filePaths().contains(path)) {
            return NOT_AN_ARGUMENT;
        }
        return ReviewedWrite.saveNew(server, session, path, object.get("content").getAsString(), false, true, toolLabel);
    }

    private static boolean isString(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }

    /**
     * The roots sent to the handler: a restricted session's own roots, or every open project for an unrestricted one.
     */
    private static List<String> projectRootsFor(McpHookServer server, AbstractAiSession session) {
        String sessionId = session.getId();
        if (server.restrictsToProjectFiles(sessionId)) {
            return server.projectRoots(sessionId);
        }
        return openProjectRoots();
    }

    private static List<String> openProjectRoots() {
        List<String> roots = new ArrayList<>();
        for (Project project : OpenProjects.getDefault().getOpenProjects()) {
            Path real = SessionFileScopeRegistry.realPathOrNull(project.getProjectDirectory().getPath());
            if (real != null) {
                roots.add(real.toString());
            }
        }
        return roots;
    }

    /**
     * A plugin's pool. It has no queue: when both threads are busy a new call is refused at once, rather than waiting
     * behind them for its whole timeout.
     */
    static ExecutorService newPluginPool(String pluginKey) {
        return newPluginPool(pluginKey, IDLE_THREAD_KEEP_ALIVE_MILLIS);
    }

    /**
     * The same pool with a chosen idle time. Its core threads time out too, so an idle plugin's threads are released on
     * their own rather than kept until the pool is dropped.
     */
    static ExecutorService newPluginPool(String pluginKey, long keepAliveMillis) {
        AtomicInteger number = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable,
                                       "AiCoder-ExternalTool-" + pluginKey + "-" + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(THREADS_PER_PLUGIN, THREADS_PER_PLUGIN, keepAliveMillis,
                                                         TimeUnit.MILLISECONDS, new SynchronousQueue<>(), factory,
                                                         new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static ArgumentRefusal refusal(String message) {
        return new ArgumentRefusal(message);
    }

    /**
     * The arguments after validation: path arguments are real paths, and the lists name the paths the call touches.
     *
     * @param arguments the normalised arguments sent to the handler
     * @param filePaths the real paths of the file arguments, which a proposal may name
     * @param lockPaths the real paths of the file and directory arguments, which the call locks
     */
    private record Checked(JsonObject arguments, List<String> filePaths, List<String> lockPaths) {

    }

    /**
     * A plugin's pool with its stuck-thread count. The two live and die together, so a count can never outlive the pool
     * it describes.
     */
    private record PluginPool(ExecutorService executor, AtomicInteger stuck) {

    }

    /**
     * The handler's answer: its JSON, or a refusal to report instead of one.
     */
    private record Reply(String json, String refusal) {

        static Reply json(String json) {
            return new Reply(json, null);
        }

        static Reply refusal(String message) {
            return new Reply(null, message);
        }
    }

    private static final class ArgumentRefusal extends RuntimeException {

        private static final long serialVersionUID = 1L;

        ArgumentRefusal(String message) {
            super(message);
        }
    }
}
