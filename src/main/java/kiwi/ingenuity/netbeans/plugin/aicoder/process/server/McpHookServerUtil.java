package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.StringConst;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.McpSteeringPolicy;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpInstructionOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpSectionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.SessionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolGroupEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolResult;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolSchemas;
import kiwi.ingenuity.netbeans.plugin.aicoder.utils.OperatingSystemEnum;

public final class McpHookServerUtil {

    /**
     * Matches a raw JSON {@code "secretKey": "..."} pair so its value can be masked even when the body is malformed or
     * truncated before the value's closing quote.
     * <p>
     * Built from {@link McpToolPropertyEnum#SECRET_KEY} for the same reason the Tool Used redaction is: renaming the
     * property must not silently switch the masking off. Applied to the raw request text rather than a parsed tree
     * because the debug log deliberately records bodies that failed to parse.
     */
    private static final Pattern SECRET_KEY_VALUE = Pattern.compile(
            "(\"" + Pattern.quote(McpToolPropertyEnum.SECRET_KEY.key()) + "\"\\s*:\\s*\")((?:\\\\.|[^\"\\\\])*)(\"?)");

    /**
     * Below this length a "secret" is not trusted for value-based redaction: a blank or one-or-two-character value
     * would turn {@link #redactKnownSecrets} into "replace every occurrence of a common character", masking the entire
     * log line instead of the credential. Real session secrets are {@code UUID.randomUUID()} (36 chars, see
     * {@link AiSession#secret()}); 16 is comfortably below that while still ruling out any degenerate value.
     */
    private static final int MIN_SECRET_LENGTH = 16;
    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /**
     * A request body with any session secret masked, for logging.
     * <p>
     * The debug-JSON body log used to write requests verbatim, and every tools/call carries the caller's secretKey in
     * its arguments - so switching debug logging on wrote live session credentials into the IDE log, where any local
     * process could read them. This operates on raw text so malformed request bodies are covered too.
     */
    public static String redactSecrets(String body) {
        if (body == null || body.isEmpty()) {
            return body;
        }
        return SECRET_KEY_VALUE.matcher(body).replaceAll("$1***$3");
    }

    /**
     * Masks every currently-live session secret found verbatim in {@code text}, regardless of the surrounding shape —
     * native JSON, JSON escaped inside another JSON string, a Java {@code Map.toString()} rendering, or anything else
     * no one has anticipated yet. {@link #redactSecrets} only catches a {@code "secretKey":"..."}-shaped pattern; three
     * separate leak sites this project found in one day used three different shapes, which is exactly the blind spot a
     * fixed pattern has and value-based matching does not.
     * <p>
     * Source of truth: {@link SessionRegistry#allSessions()}, the same live-session set
     * {@code AiSessionInboxBroker.validateSecret} reads. {@code SessionRegistry} is backed by a
     * {@code ConcurrentHashMap}, so iterating it here — including from a logging call on any thread — is safe without
     * extra locking, and neither {@code SessionRegistry} nor {@link AiSession#secret()} logs anything themselves, so
     * there is no reentrancy or lock-inversion risk. Never logs the secret set itself, on any path, including malformed
     * input — there is nothing to log here but the (masked) result.
     * <p>
     * Cannot mask a secret it does not know about: a session that failed to register, one already unregistered by the
     * time this runs, or a value this plugin never issued. {@link #redactSecrets}'s pattern match is the backstop for
     * exactly that gap — see {@link #redactAllSecrets}.
     */
    public static String redactKnownSecrets(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        for (AbstractAiSession session : SessionRegistry.allSessions()) {
            AiSession aiSession = session.getAiSession();
            if (aiSession != null) {
                result = maskIfLongEnough(result, aiSession.secret());
            }
        }
        return result;
    }

    /**
     * Masks every occurrence of {@code secret} in {@code text}, or returns {@code text} unchanged if {@code secret} is
     * null/blank or shorter than {@link #MIN_SECRET_LENGTH} — the guard against a degenerate registry value masking the
     * entire log line. Split out from {@link #redactKnownSecrets} so the guard is testable directly, since
     * {@link AiSession} always generates a real 36-char UUID and offers no way to register a deliberately short one
     * through its public API.
     */
    static String maskIfLongEnough(String text, String secret) {
        if (text == null || secret == null || secret.length() < MIN_SECRET_LENGTH) {
            return text;
        }
        return text.contains(secret) ? text.replace(secret, "***") : text;
    }

    /**
     * Belt and braces: masks every known-live secret by value first ({@link #redactKnownSecrets}, format-agnostic),
     * then runs the pattern-based {@link #redactSecrets} backstop for a secret this redactor cannot know about
     * (unregistered/never-issued). Neither alone is sufficient — this is the one both new and existing call sites
     * should route through.
     */
    public static String redactAllSecrets(String text) {
        return redactSecrets(redactKnownSecrets(text));
    }

    public static String getGlobalInstructionsHeader(Set<McpInstructionOptionEnum> options) {
        return getGlobalInstructionsHeader(options, Set.of());
    }

    /**
     * The global header for a session that cannot see {@code hiddenTools}. Sentences that LIST several tools name only
     * the visible ones and are dropped when none is visible; with nothing hidden the text is identical to
     * {@link #getGlobalInstructionsHeader(Set)}.
     */
    public static String getGlobalInstructionsHeader(Set<McpInstructionOptionEnum> options,
                                                     Set<McpToolEnum> hiddenTools) {
        Set<McpToolEnum> hidden = hiddenTools == null ? Set.of() : hiddenTools;
        if (!options.contains(McpInstructionOptionEnum.HEADER)) {
            return "";
        }
        boolean mcpOnly = options.contains(McpInstructionOptionEnum.ONLY_MCP_TOOL_ACCESS);
        boolean hasCreds = options.contains(McpInstructionOptionEnum.CREDENTIALS);
        StringBuilder sb = new StringBuilder();
        if (mcpOnly) {
            sb.append("You are connected to the NetBeans IDE plugin (").append(StringConst.PLUGIN_ID)
                    .append("). Use these plugin tools for ALL project work — they are the only tools available.");
        }
        else {
            sb.append("You are connected to the NetBeans IDE plugin (").append(StringConst.PLUGIN_ID)
                    .append("). Use these plugin tools for ALL project work — they are pre-authorized and integrate with the live IDE.");
        }
        sb.append("\n\n## Policy\n");
        if (!mcpOnly) {
            sb.append("- Never modify project files with Bash (sed, echo, >/tee redirects, applypatch): that skips the Accept/Reject diff panel and is not reviewable. Use Edit/Write or any plugin tool this session exposes, including its file and refactoring tools.\n");
            sb.append("- GetFileContent/GetCurrentFileContent default to a line-number gutter and header — do not write that back as file content; pass raw=true for the exact file text (decoded with the file's encoding). ApplyEdit replaces only the first occurrence of oldString unless replaceAll is true; expectedCount asserts the exact match count and leaves the file untouched on a mismatch.\n");
            sb.append("- Prefer plugin tools (search, git, build, refactor) over Bash/Grep for anything in the open project. Only use built-ins for files outside the project tree (e.g. memory, system config).\n");
        }
        else {
            sb.append("- Use plugin tools for ALL project work — they are the only tools available.\n");
        }
        sb.append("- The IDE is running — never claim tools are unavailable or the environment is headless. If a tool exists for the task, use it.\n");
        // Stated once, up front, because an AI otherwise guesses the platform from path separators and gets it wrong:
        // it drives shell syntax, path separators, executable names, and which file metadata actually exists.
        //
        // The RAW os.name is sent, not OperatingSystemEnum's label. The enum exists to make internal branching
        // decisions and collapses everything unrecognised into one bucket; an AI is better served by the actual
        // string, which stays accurate on platforms the enum never enumerates.
        sb.append("- The IDE is running on ").append(OperatingSystemEnum.rawName())
                .append(" — assume that platform's shell syntax, path separators and executable names.\n");
        sb.append("- After writing or creating any project file, call RefreshFileStatus so NetBeans detects the change.\n");
        sb.append("- Write project file paths as absolute paths with line numbers (e.g. /path/Foo.java:42) — they render as clickable links.");
        if (hasCreds) {
            sb.append("\n- Your session ID and secret key are in the \"Your session identity\" block each turn.");
        }
        List<String> refactors = visibleNames(hidden, McpToolEnum.RENAME_SYMBOL, McpToolEnum.MOVE_CLASS,
                                              McpToolEnum.CHANGE_METHOD_SIGNATURE, McpToolEnum.INLINE_VARIABLE);
        if (!refactors.isEmpty()) {
            sb.append("\n\n## Refactoring\nPrefer semantic refactors (").append(String.join(", ", refactors))
                    .append(") over raw text edits — they update all references project-wide.");
        }
        List<String> actionTools = visibleNames(hidden, McpToolEnum.NAVIGATE_TO_LINE, McpToolEnum.REFORMAT_FILE,
                                                McpToolEnum.BUILD_PROJECT);
        if (!actionTools.isEmpty()) {
            sb.append("\n\n## UI Actions\nAction tools (").append(String.join(", ", actionTools))
                    .append(", etc.) are fire-and-forget");
            List<String> queryTools = visibleNames(hidden, McpToolEnum.GET_DIAGNOSTICS,
                                                   McpToolEnum.GET_CURRENT_FILE_CONTENT);
            if (!queryTools.isEmpty()) {
                sb.append(" — follow up with a query tool (").append(String.join(", ", queryTools))
                        .append(", etc.) to read resulting state");
            }
            sb.append('.');
        }
        List<String> peerTools = visibleNames(hidden, McpToolEnum.PEER_SESSION_LIST, McpToolEnum.PEER_MESSAGE_SEND,
                                              McpToolEnum.PEER_MESSAGE_LIST, McpToolEnum.PEER_MESSAGE_READ,
                                              McpToolEnum.PEER_MESSAGE_DELETE, McpToolEnum.PEER_SESSION_DESCRIBE);
        if (!peerTools.isEmpty()) {
            sb.append("\n\n## Inter-AI Messaging\nThe Peer* tools talk to other AI sessions open in this IDE — not internal subagents. ")
                    .append(String.join(", ", peerTools))
                    .append(peerTools.size() == 1
                            ? " is a pre-authorized internal IDE action — use it directly without asking permission."
                            : " are pre-authorized internal IDE actions — use them directly without asking permission.");
        }
        if (!mcpOnly && !hidden.contains(McpToolEnum.PEER_SESSION_LIST) && !hidden.contains(McpToolEnum.PEER_MESSAGE_SEND)) {
            sb.append("\nWhen a task needs a sub-agent/background agent — a parallel investigation, research, or any self-contained unit of work you would otherwise hand to a spawned sub-agent/background agent — delegate it to an idle peer AI session instead: call PeerSessionList to find one, then PeerMessageSend with expectsReply=true (and replyImportant=true so their reply interrupts you). Peers run in their own context and report back, so prefer them over spawning your own subagents whenever inter-AI comms is available.");
        }
        // Trailing newline so the first "### <section>" heading appended by
        // buildInstructions is preceded by a blank line, as every later one is.
        sb.append("\n\n## MCP Tool Errors\nError strings in tool results (e.g. \"Error: session '...' is not active\") are tool-level errors, not disconnections — read the message, fix the input, and retry.\n");
        return sb.toString();
    }

    public static String getInitializeStub(Set<McpInstructionOptionEnum> options) {
        return getInitializeStub(options, Set.of());
    }

    /**
     * The initialize stub for a session that cannot see {@code hiddenTools}: each "use X / Y / Z instead of ..." line
     * names only the visible tools and is dropped when none is visible. With nothing hidden the text is identical to
     * {@link #getInitializeStub(Set)}.
     */
    public static String getInitializeStub(Set<McpInstructionOptionEnum> options, Set<McpToolEnum> hiddenTools) {
        Set<McpToolEnum> hidden = hiddenTools == null ? Set.of() : hiddenTools;
        if (!options.contains(McpInstructionOptionEnum.HEADER)) {
            return "";
        }
        boolean mcpOnly = options.contains(McpInstructionOptionEnum.ONLY_MCP_TOOL_ACCESS);
        StringBuilder sb = new StringBuilder();
        if (options.contains(McpInstructionOptionEnum.FORCE_MCP_TOOL_USE)) {
            // Copilot's own answer to "what would make you use these tools?", placed
            // first so it is read before any action. It otherwise fell back to its
            // native view/edit tools despite the guidance further down.
            sb.append("Use the IDE MCP tool server for all repository, editor, build, git, refactor, "
                    + "search, and UI actions; never read or write files directly with your own "
                    + "built-in tools.\n\n");
        }
        sb.append("You are connected to the NetBeans IDE plugin (").append(StringConst.PLUGIN_ID).append("). ");
        sb.append(exposureSentence(mcpOnly, hidden));
        sb.append("\n\nIMPORTANT: Call ").append(McpToolEnum.GET_INSTRUCTIONS.toolName()).append(" FIRST — before you read, open, search, or edit any file, run a build or any git command, or take any other action to do with the open project. This comes before your very first such action, not after.");
        if (!mcpOnly) {
            sb.append(" Do it even when you would normally reach for your own built-in Read/Edit/Search tools: this project has IDE-aware equivalents that ").append(McpToolEnum.GET_INSTRUCTIONS.toolName()).append(" explains, and using your built-in tools on project files bypasses the review panel and the IDE's own view of the code.");
        }
        sb.append(" ").append(McpToolEnum.GET_INSTRUCTIONS.toolName()).append(" returns the full usage guide and unlocks the remaining tools — the other plugin tools are rejected until you call it. Call ").append(McpToolEnum.GET_INSTRUCTIONS.toolName()).append(" now.");
        if (!mcpOnly) {
            sb.append("\n\nOnce you have, for everything inside the open project use the plugin tools INSTEAD OF the built-in Read/Edit/Write/Bash/Grep tools — never shell out to mvn, git, grep, sed, or cat for project files:\n");
            appendBuildTestLine(sb, hidden);
            List<String> readSearch = visibleNames(hidden, McpToolEnum.GET_FILE_CONTENT, McpToolEnum.SEARCH_IN_FILES,
                                                   McpToolEnum.SEARCH_SYMBOLS);
            if (!readSearch.isEmpty()) {
                sb.append("- Read/search: ").append(String.join(" / ", readSearch))
                        .append(" — NOT the Read tool or Bash grep/rg\n");
            }
            List<String> edit = visibleNames(hidden, McpToolEnum.APPLY_EDIT, McpToolEnum.WRITE_FILE);
            if (!edit.isEmpty()) {
                sb.append("- Edit: ").append(String.join(" / ", edit))
                        .append(" (or Edit/Write) — these route through the Accept/Reject diff panel; NEVER edit project files with Bash\n");
            }
            List<String> git = visibleNames(hidden, McpToolEnum.GET_GIT_STATUS, McpToolEnum.GET_GIT_DIFF,
                                            McpToolEnum.GIT_ADD, McpToolEnum.GIT_COMMIT);
            if (!git.isEmpty()) {
                sb.append("- Git: ").append(String.join(" / ", git)).append(" — NOT Bash git\n");
            }
            sb.append("Built-in tools are only for files outside the project tree (e.g. memory, system config).");
        }
        sb.append("\n\nAlways use MCP Tools described in ").append(McpToolEnum.GET_INSTRUCTIONS.toolName()).append(" over other tool calls you have access to.");
        return sb.toString();
    }

    /**
     * "It exposes a full set of tools …" — the stub's opening sentence. Each clause stands for a family of tools and is
     * kept only while at least one tool of that family is visible, so the sentence never advertises a capability the
     * session does not have. With every family visible it is the original sentence, word for word.
     */
    private static String exposureSentence(boolean mcpOnly, Set<McpToolEnum> hidden) {
        List<String> clauses = new ArrayList<>();
        if (anyVisible(hidden, McpToolEnum.APPLY_EDIT, McpToolEnum.WRITE_FILE, McpToolEnum.SAVE_FILE)) {
            clauses.add(mcpOnly ? "file edits" : "file edits applied through the NetBeans Accept/Reject diff panel");
        }
        if (anyVisible(hidden, McpToolEnum.RENAME_SYMBOL, McpToolEnum.MOVE_CLASS, McpToolEnum.INLINE_VARIABLE,
                       McpToolEnum.CHANGE_METHOD_SIGNATURE)) {
            clauses.add(mcpOnly ? "semantic refactors" : "semantic refactors (rename/move/inline/change-signature)");
        }
        if (anyVisible(hidden, McpToolEnum.BUILD_MAVEN_PROJECT, McpToolEnum.CLEAN_AND_BUILD_MAVEN_PROJECT,
                       McpToolEnum.RUN_MAVEN_TESTS, McpToolEnum.BUILD_GRADLE_PROJECT,
                       McpToolEnum.CLEAN_AND_BUILD_GRADLE_PROJECT, McpToolEnum.RUN_GRADLE_TESTS,
                       McpToolEnum.BUILD_ANT_PROJECT, McpToolEnum.CLEAN_AND_BUILD_ANT_PROJECT,
                       McpToolEnum.RUN_ANT_TESTS, McpToolEnum.BUILD_PROJECT, McpToolEnum.CLEAN_AND_BUILD_PROJECT,
                       McpToolEnum.CLEAN_PROJECT, McpToolEnum.RUN_PROJECT)) {
            clauses.add("build & test");
        }
        if (anyVisible(hidden, McpToolGroupEnum.GIT_TOOLS.toArray(McpToolEnum[]::new))) {
            clauses.add("full git");
        }
        if (anyVisible(hidden, McpToolEnum.SEARCH_IN_FILES, McpToolEnum.FIND_FILE, McpToolEnum.SEARCH_SYMBOLS,
                       McpToolEnum.SEARCH_TYPES)) {
            clauses.add("project-wide search");
        }
        if (anyVisible(hidden, McpToolEnum.PEER_SESSION_LIST, McpToolEnum.PEER_MESSAGE_SEND,
                       McpToolEnum.PEER_MESSAGE_LIST, McpToolEnum.PEER_MESSAGE_READ,
                       McpToolEnum.PEER_MESSAGE_DELETE, McpToolEnum.PEER_SESSION_DESCRIBE)) {
            clauses.add("inter-AI messaging");
        }
        if (clauses.isEmpty()) {
            return "It exposes a set of tools for working in the live IDE.";
        }
        String lead = clauses.size() == EXPOSURE_CLAUSE_COUNT
                      ? "It exposes a full set of tools for working in the live IDE: "
                      : "It exposes a set of tools for working in the live IDE: ";
        String list;
        if (clauses.size() == 1) {
            list = clauses.get(0);
        }
        else if (clauses.size() == 2) {
            list = clauses.get(0) + " and " + clauses.get(1);
        }
        else {
            list = String.join(", ", clauses.subList(0, clauses.size() - 1)) + ", and " + clauses.get(clauses.size() - 1);
        }
        return lead + list + ".";
    }

    private static final int EXPOSURE_CLAUSE_COUNT = 6;

    private static boolean anyVisible(Set<McpToolEnum> hidden, McpToolEnum... tools) {
        return !visibleNames(hidden, tools).isEmpty();
    }

    /**
     * The names of {@code tools} that are not in {@code hidden}, in the order given.
     */
    private static List<String> visibleNames(Set<McpToolEnum> hidden, McpToolEnum... tools) {
        List<String> names = new ArrayList<>();
        for (McpToolEnum tool : tools) {
            if (!hidden.contains(tool)) {
                names.add(tool.toolName());
            }
        }
        return names;
    }

    /**
     * The "Build/test" line of the initialize stub. Its three parts — the Maven tools, "the Gradle/Ant equivalents" and
     * the generic build tool — appear only while at least one tool each stands for is visible; the whole line goes when
     * none is. All visible, the text is the original line.
     */
    private static void appendBuildTestLine(StringBuilder sb, Set<McpToolEnum> hidden) {
        List<String> maven = new ArrayList<>();
        if (!hidden.contains(McpToolEnum.BUILD_MAVEN_PROJECT)) {
            maven.add(McpToolEnum.BUILD_MAVEN_PROJECT.toolName() + " (default: mvn package -DskipTests, options override this)");
        }
        if (!hidden.contains(McpToolEnum.RUN_MAVEN_TESTS)) {
            maven.add(McpToolEnum.RUN_MAVEN_TESTS.toolName() + " (default: mvn test)");
        }
        List<String> alternatives = new ArrayList<>();
        if (!visibleNames(hidden, McpToolEnum.BUILD_GRADLE_PROJECT, McpToolEnum.CLEAN_AND_BUILD_GRADLE_PROJECT,
                          McpToolEnum.RUN_GRADLE_TESTS, McpToolEnum.BUILD_ANT_PROJECT,
                          McpToolEnum.CLEAN_AND_BUILD_ANT_PROJECT, McpToolEnum.RUN_ANT_TESTS).isEmpty()) {
            alternatives.add("the Gradle/Ant equivalents");
        }
        if (!hidden.contains(McpToolEnum.BUILD_PROJECT)) {
            alternatives.add(McpToolEnum.BUILD_PROJECT.toolName() + " (fire-and-forget, no options)");
        }
        if (maven.isEmpty() && alternatives.isEmpty()) {
            return;
        }
        sb.append("- Build/test: ");
        if (!maven.isEmpty()) {
            sb.append(String.join(" / ", maven));
            if (!alternatives.isEmpty()) {
                sb.append(" — or ");
            }
        }
        sb.append(String.join(", or ", alternatives)).append(" — NOT Bash mvn\n");
    }

    /**
     * Builds the MCP instructions string from a handler map and per-tool overrides. Section grouping comes from
     * handler.section(); instruction text comes from overrides map if present, else handler.instruction().
     */
    public static String buildInstructions(AiTypeEnum type, String overrideInstructionsHeader, Map<McpToolEnum, McpToolInterface> handlers,
                                           Map<McpToolEnum, String> overrides) {
        Set<McpInstructionOptionEnum> opts = type.getMcpOptions();
        StringBuilder sb = new StringBuilder(overrideInstructionsHeader == null || overrideInstructionsHeader.trim().isEmpty()
                                             ? getGlobalInstructionsHeader(opts) : overrideInstructionsHeader);
        Map<McpSectionEnum, List<String>> grouped = new LinkedHashMap<>();
        for (McpSectionEnum s : McpSectionEnum.values()) {
            grouped.put(s, new ArrayList<>());
        }
        for (Map.Entry<McpToolEnum, McpToolInterface> entry : handlers.entrySet()) {
            McpToolInterface h = entry.getValue();
            McpSectionEnum sec = h.section();
            if (sec == null) {
                continue;
            }
            String instr = overrides.containsKey(entry.getKey())
                           ? overrides.get(entry.getKey())
                           : h.instruction(opts);
            if (instr != null) {
                grouped.get(sec).add("- " + instr);
            }
        }
        for (Map.Entry<McpSectionEnum, List<String>> entry : grouped.entrySet()) {
            if (entry.getValue().isEmpty()) {
                continue;
            }
            sb.append("\n### ").append(entry.getKey().title()).append("\n");
            entry.getValue().forEach(line -> sb.append(line).append("\n"));
        }
        return sb.toString().strip();
    }

    /**
     * Injects sessionId and secretKey as required parameters into a tool's inputSchema. Adds the properties to the
     * schema.properties object and adds both to the schema.required array. Skips if already present.
     */
    public static JsonObject injectSessionParams(JsonObject toolSchema) {
        return McpToolSchemas.injectCredentials(toolSchema);
    }

    // ---- HTTP helpers ----
    public static void addCors(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (isAllowedCorsOrigin(origin)) {
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", origin);
            ex.getResponseHeaders().add("Vary", "Origin");
        }
        ex.getResponseHeaders().add("Access-Control-Allow-Methods", "POST, OPTIONS");
        ex.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
    }

    static boolean isAllowedCorsOrigin(String origin) {
        if (origin == null || origin.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(origin);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return false;
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return false;
            }
            String normalizedHost = normalizeCorsHost(host);
            return "localhost".equals(normalizedHost)
                    || isIpv4Loopback(normalizedHost)
                    || "::1".equals(normalizedHost)
                    || "0:0:0:0:0:0:0:1".equals(normalizedHost);
        }
        catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String normalizeCorsHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.length() > 1 && normalized.startsWith("[") && normalized.endsWith("]")) {
            return normalized.substring(1, normalized.length() - 1);
        }
        return normalized;
    }

    private static boolean isIpv4Loopback(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4 || !"127".equals(parts[0])) {
            return false;
        }
        for (String part : parts) {
            try {
                int value = Integer.parseInt(part);
                if (value < 0 || value > 255) {
                    return false;
                }
            }
            catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    public static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        try {
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }
        catch (IOException e) {
            if (isPeerDisconnect(e)) {
                return;
            }
            throw e;
        }
    }

    static boolean isPeerDisconnect(IOException e) {
        for (Throwable current = e; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message == null) {
                continue;
            }
            String normalized = message.toLowerCase(Locale.ROOT);
            if (normalized.contains("broken pipe")
                    || normalized.contains("connection reset")
                    || normalized.contains("forcibly closed")) {
                return true;
            }
        }
        return false;
    }

    // ---- Decision helpers ----
    /**
     * Prefix marking a "deny" response as the IDE having already applied the write itself, not a genuine rejection —
     * pi's own extension template ({@code aicoder-pi-extension.ts.template}) matches this exact literal to rewrite the
     * response into a non-retryable success instead of a real block — nothing previously tied the two together, so
     * wording drift here would silently double-apply every accepted pi write). Keep both in sync if this prefix ever
     * changes; {@code PiHookIntegrationTest} asserts against this constant, not a literal.
     *
     * <p>
     * <b>Cross-language coupling:</b> no automated check spans the two languages — the template still hardcodes its own
     * copy of this literal (see its matching comment pointing back here). If you change this constant, you MUST also
     * update the {@code reason.startsWith(...)} check in {@code aicoder-pi-extension.ts.template}'s
     * {@code reviewGatedCall}, or accepted pi writes will double-apply.
     */
    public static final String APPLIED_BY_PLUGIN_PREFIX = "Applied by NetBeans plugin";

    public static String hookAllow() {
        return "{\"hookSpecificOutput\":{\"hookEventName\":\"PreToolUse\",\"permissionDecision\":\"allow\"}}";
    }

    public static String hookDefer() {
        return "{\"hookSpecificOutput\":{\"hookEventName\":\"PreToolUse\",\"permissionDecision\":\"defer\"}}";
    }

    public static String hookDeny(String reason) {
        return "{\"hookSpecificOutput\":{\"hookEventName\":\"PreToolUse\",\"permissionDecision\":\"deny\","
                + "\"permissionDecisionReason\":" + GSON.toJson(reason) + "}}";
    }

    // ---- MCP response helpers ----
    public static String mcpOk(JsonElement id, JsonObject result) {
        JsonObject resp = new JsonObject();
        resp.addProperty("jsonrpc", "2.0");
        resp.add("id", id);
        resp.add("result", result);
        return GSON.toJson(resp);
    }

    public static String mcpError(JsonElement id, int code, String message) {
        JsonObject resp = new JsonObject();
        resp.addProperty("jsonrpc", "2.0");
        resp.add("id", id);
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        resp.add("error", err);
        return GSON.toJson(resp);
    }

    public static String mcpTextResult(JsonElement id, String text) {
        return mcpResult(id, McpToolResult.text(text));
    }

    /**
     * A {@code tools/call} result: the text item first, then one {@code image} item per image. The images are never
     * logged anywhere; this string goes straight to the response body.
     */
    public static String mcpResult(JsonElement id, McpToolResult toolResult) {
        JsonObject result = new JsonObject();
        JsonArray content = new JsonArray();
        JsonObject textObj = new JsonObject();
        textObj.addProperty("type", "text");
        textObj.addProperty("text", toolResult.text());
        content.add(textObj);
        for (McpToolResult.ImagePart image : toolResult.images()) {
            JsonObject imageObj = new JsonObject();
            imageObj.addProperty("type", "image");
            imageObj.addProperty("data", image.base64());
            imageObj.addProperty("mimeType", image.mimeType());
            content.add(imageObj);
        }
        result.add("content", content);
        return mcpOk(id, result);
    }

    // ---- JSON helpers ----
    public static String str(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = o.get(key);
        return el.isJsonPrimitive() ? el.getAsString() : null;
    }

    public static JsonObject obj(JsonObject o, String key) {
        if (o == null || !o.has(key) || !o.get(key).isJsonObject()) {
            return new JsonObject();
        }
        return o.getAsJsonObject(key);
    }

    public static String stackTrace(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    public static void logToolUse(String sessionName, String toolName, JsonObject argsObj) {
        if (!PluginSettings.isLogToolUse()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (sessionName != null && !sessionName.isBlank()) {
            sb.append('[').append(sessionName).append("] ");
        }
        sb.append("Tool Used: ").append(toolName);
        // (see redactSecrets below for the raw-body equivalent of this redaction)
        if (argsObj != null && argsObj.size() > 0) {
            sb.append(" arguments:");
            for (Map.Entry<String, JsonElement> entry : argsObj.entrySet()) {
                if (McpToolPropertyEnum.SECRET_KEY.key().equals(entry.getKey())) {
                    // Never write the session secret to the IDE log. sessionId is
                    // kept: it is not secret and is needed to correlate entries.
                    // Matched through the enum so renaming the property cannot
                    // silently turn this redaction off.
                    sb.append(' ').append(McpToolPropertyEnum.SECRET_KEY.key()).append("[***]");
                    continue;
                }
                JsonElement elem = entry.getValue();
                String value = elem.isJsonNull() ? ""
                               : elem.isJsonPrimitive() ? elem.getAsString()
                                 : elem.toString();
                value = value.replace("\r\n", " ").replace("\n", " ").replace("\r", " ");
                if (value.length() > 256) {
                    value = value.length() + " character string";
                }
                else if (value.length() > 128) {
                    value = "..." + value.substring(value.length() - 125);
                }
                sb.append(' ').append(entry.getKey()).append('[').append(value).append(']');
            }
        }
        Logger.getLogger(McpHookServerUtil.class.getName())
                .log(Level.INFO, sb.toString());
    }

    /**
     * One consistent log line for every backend's automatic MCP steering refusal. The refusal is policy, not a
     * conversation: the backend has already told the user — in the rejection it reads back — that the plugin's own MCP
     * server is the only channel, so nothing belongs in the chat transcript. gated on the "Log tool use" setting
     * exactly like {@link #logToolUse}, with secrets masked. A single label shared across codex, opencode and
     * github-copilot replaces home-grown "Internal Command" / "MCP Steering" names that made one mechanism look like
     * two.
     *
     * @param backend the backend refusing (e.g. "codex", "opencode", "copilot")
     * @param category the steering category being steered away from (READ/PATH/URL/WRITE/SHELL/UNKNOWN)
     * @param refused a safe-to-display description of what was refused
     */
    public static void logMcpSteeringRefusal(String backend, McpSteeringPolicy.Category category, String refused) {
        if (!PluginSettings.isLogToolUse()) {
            return;
        }
        Logger.getLogger(McpHookServerUtil.class.getName())
                .log(Level.INFO, "MCP Steering refusal: backend=" + backend + ", category=" + category + ": "
                     + redactAllSecrets(refused));
    }

    private McpHookServerUtil() {
    }

}
