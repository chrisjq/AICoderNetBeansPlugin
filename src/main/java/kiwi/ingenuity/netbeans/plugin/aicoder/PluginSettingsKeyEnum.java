package kiwi.ingenuity.netbeans.plugin.aicoder;

public enum PluginSettingsKeyEnum {
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    MAX_HISTORY("ai.maxHistory", 200),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    SAVE_HISTORY("ai.saveHistory", true),
    SAVE_SESSION_ON_CLOSE_IF_TICKED("ai.saveSessionOnCloseIfTicked", false),
    DEBUG_JSON("ai.debugJson", false),
    DEBUG_CONTEXT("ai.debugContext", false),
    MCP_SERVER_PORT("ai.mcpPort", 49167),
    DIFF_CONTEXT_LINES("ai.diffContextLines", 3),
    CHAT_FONT_SIZE("ai.chatFontSize", 13),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    AUTO_ACCEPT("ai.autoAccept", false),
    LOG_TOOL_USE("ai.logToolUse", false),
    AI_ENABLED_PREFIX("ai.enabled."),
    AI_MODEL_PREFIX("ai.model."),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    RESTRICT_TO_PROJECT("ai.session.restrictToProjectFiles", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_INTER_AI_COMMS("ai.session.allowInterAiComms", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUESTS("ai.session.allowWebRequests", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_GET("ai.session.allowWebRequests.get", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_POST("ai.session.allowWebRequests.post", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_PUT("ai.session.allowWebRequests.put", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_PATCH("ai.session.allowWebRequests.patch", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_DELETE("ai.session.allowWebRequests.delete", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_HEAD("ai.session.allowWebRequests.head", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_OPTIONS("ai.session.allowWebRequests.options", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_HEADERS("ai.session.allowWebRequests.headers", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_BODY("ai.session.allowWebRequests.body", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_LOCALHOST("ai.session.allowWebRequests.localhost", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_WEB_REQUEST_PRIVATE_NETWORKS("ai.session.allowWebRequests.privateNetworks", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    AUTO_NOTIFY_INBOX("ai.session.autoNotifyInbox", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_IMPORTANT_MESSAGES("ai.session.allowImportantMessages", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_IDLE_WATCHER_TIMER("ai.session.allowIdleWatcherTimer", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    MCP_STEERING("ai.session.mcpSteering", true),
    INBOX_RETENTION_MINUTES("ai.inbox.retentionMinutes", 60),
    INBOX_MAX_SIZE("ai.inbox.maxSize", 1000),
    LAST_SESSION_AI_TYPE("ai.session.lastAiType", null),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_DATABASE_ACCESS("ai.session.allowDatabaseAccess", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_DATABASE_READ_ONLY("ai.session.allowDatabaseAccess.readOnly", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_DATABASE_LIST_TABLES("ai.session.allowDatabaseAccess.listTables", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_DATABASE_SCHEMA("ai.session.allowDatabaseAccess.schema", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_DATABASE_SELECT("ai.session.allowDatabaseAccess.select", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_DATABASE_EXECUTE_SQL("ai.session.allowDatabaseAccess.executeSql", false),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_GIT_ACCESS("ai.session.allowGitAccess", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_GIT_READ("ai.session.allowGitAccess.read", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ALLOW_GIT_WRITE("ai.session.allowGitAccess.write", true),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    DATABASE_ROW_LIMIT("ai.session.databaseRowLimit", 25),
    /**
     * Global switch for external MCP tools contributed by other NetBeans plugins. Off by default.
     */
    ALLOW_EXTERNAL_MCP_TOOLS("ai.session.allowExternalMcpTools", false),
    /**
     * IDE-wide approvals for external MCP tool modules, stored as JSON. Only the Options panel writes this.
     */
    EXTERNAL_TOOL_APPROVALS("ai.externalMcpToolApprovals", ""),
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @Deprecated
    ENABLE_CLIPBOARD_ACCESS("ai.session.enableClipboardAccess", false),
    CONTEXT_TRIM_TRIGGER("ai.contextTrimTrigger", "ESTIMATED_TOKENS"),
    CONTEXT_TRIM_STRATEGY("ai.contextTrimStrategy", "DROP_MARKED"),
    CONTEXT_TOKEN_THRESHOLD("ai.contextTokenThreshold", 0),
    CONTEXT_TRIM_TARGET_PERCENT("ai.contextTrimTargetPercent", 70),
    CONTEXT_MAX_MESSAGES("ai.contextMaxMessages", 0),
    CONTEXT_PERSIST_ON_CLOSE("ai.contextPersistOnClose", false),
    OLLAMA_MAX_NARRATION_TURNS("ai.ollama.maxNarrationTurns", 10),
    /**
     * A turn with no tool call at all is narration — it never signals completion under the EndTurn contract, no matter
     * how varied the prose is. {@link #OLLAMA_MAX_UNPRODUCTIVE_ROUNDS} catches the far rarer exact loop (a repeat of
     * the same text or tool call); this is the normal bound on a model that will simply not end its turn.
     */
    OLLAMA_MAX_UNPRODUCTIVE_ROUNDS("ai.ollama.maxUnproductiveRounds", 3),
    /**
     * Hard upper bound on tool-loop iterations — the backstop that guarantees a turn ends whatever the model does.
     * EndTurn is the normal exit and {@link #OLLAMA_MAX_NARRATION_TURNS} handles models that cannot call tools; neither
     * binds a model making endless productive calls. Configurable mainly so tests can lower it: at the production
     * default a runaway takes ~500 requests to stop, which is far longer than a unit test should run.
     */
    OLLAMA_MAX_TOOL_ITERATIONS("ai.ollama.maxToolIterations", 500),
    TERMINAL_COMMAND("ai.terminalCommand", "");

    public static PluginSettingsKeyEnum forWebRequestAccessOption(WebRequestAccessOptionEnum option) {
        return switch (option) {
            case GET ->
                ALLOW_WEB_REQUEST_GET;
            case POST ->
                ALLOW_WEB_REQUEST_POST;
            case PUT ->
                ALLOW_WEB_REQUEST_PUT;
            case PATCH ->
                ALLOW_WEB_REQUEST_PATCH;
            case DELETE ->
                ALLOW_WEB_REQUEST_DELETE;
            case HEAD ->
                ALLOW_WEB_REQUEST_HEAD;
            case OPTIONS ->
                ALLOW_WEB_REQUEST_OPTIONS;
            case HEADERS ->
                ALLOW_WEB_REQUEST_HEADERS;
            case BODY ->
                ALLOW_WEB_REQUEST_BODY;
            case LOCALHOST ->
                ALLOW_WEB_REQUEST_LOCALHOST;
            case PRIVATE_NETWORKS ->
                ALLOW_WEB_REQUEST_PRIVATE_NETWORKS;
        };
    }

    public static PluginSettingsKeyEnum forGitAccessOption(GitAccessOptionEnum option) {
        return switch (option) {
            case READ ->
                ALLOW_GIT_READ;
            case WRITE ->
                ALLOW_GIT_WRITE;
        };
    }

    public static PluginSettingsKeyEnum forDatabaseAccessOption(DatabaseAccessOptionEnum option) {
        return switch (option) {
            case READ_ONLY ->
                ALLOW_DATABASE_READ_ONLY;
            case LIST_TABLES ->
                ALLOW_DATABASE_LIST_TABLES;
            case SCHEMA ->
                ALLOW_DATABASE_SCHEMA;
            case SELECT ->
                ALLOW_DATABASE_SELECT;
            case EXECUTE_SQL ->
                ALLOW_DATABASE_EXECUTE_SQL;
        };
    }

    private final String key;
    private final Object defaultValue;
    private final boolean hasDefaultValue;

    PluginSettingsKeyEnum(String key) {
        this(key, null, false);
    }

    PluginSettingsKeyEnum(String key, Object defaultValue) {
        this(key, defaultValue, true);
    }

    PluginSettingsKeyEnum(String key, Object defaultValue, boolean hasDefaultValue) {
        this.key = key;
        this.defaultValue = defaultValue;
        this.hasDefaultValue = hasDefaultValue;
    }

    public String key() {
        return key;
    }

    public boolean hasDefaultValue() {
        return hasDefaultValue;
    }

    public Object defaultValue() {
        return hasDefaultValue ? defaultValue : null;
    }

    public boolean defaultBoolean() {
        return defaultValue(Boolean.class);
    }

    public int defaultInt() {
        return defaultValue(Integer.class);
    }

    public double defaultDouble() {
        return defaultValue(Double.class);
    }

    public String defaultString() {
        return defaultValue(String.class);
    }

    private <T> T defaultValue(Class<T> expectedType) {
        if (!hasDefaultValue) {
            throw new IllegalStateException(name() + " does not define a default value");
        }
        if (defaultValue == null) {
            if (expectedType == String.class) {
                return expectedType.cast(defaultValue);
            }
            throw new IllegalStateException(name() + " default value is null");
        }
        if (!expectedType.isInstance(defaultValue)) {
            throw new IllegalStateException(name() + " default value is a "
                    + defaultValue.getClass().getSimpleName() + ", not a "
                    + expectedType.getSimpleName());
        }
        return expectedType.cast(defaultValue);
    }
}
