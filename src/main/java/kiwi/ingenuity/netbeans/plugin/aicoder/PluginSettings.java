package kiwi.ingenuity.netbeans.plugin.aicoder;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.prefs.PreferenceChangeListener;
import java.util.prefs.Preferences;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolApprovals;
import org.openide.util.NbPreferences;

public final class PluginSettings {

    private static final Logger LOG = Logger.getLogger(PluginSettings.class.getName());
    private static final Set<String> WARNED_AI_TYPES = ConcurrentHashMap.newKeySet();

    // Cache the Preferences node. NbPreferences.forModule triggers NetBeans'
    // Repository/URL-factory lazy init the first time it is touched; on a JVM
    // without --add-opens java.base/java.net (e.g. some run/dev harnesses) that
    // init logs an InaccessibleObjectException. NbPreferences still returns a
    // usable node, but re-resolving it on every call (the MCP server reads
    // isDebugJson() per request, off the EDT) re-triggers that noisy path.
    // Caching resolves it once; the returned node is live, so reads/writes and
    // change listeners still work.
    // In unit tests, org-netbeans-core-startup supplies PreferencesProviderImpl;
    // with no netbeans.user in the surefire JVM, storage is the in-memory config
    // filesystem, not ~/.netbeans/<version>/config/Preferences or ~/.java/.userPrefs.
    // Only the catch fallback below (Preferences.userRoot()) can persist outside
    // NetBeans storage, and only when that storage is unavailable.
    private static volatile Preferences cachedPrefs;

    private static Preferences prefs() {
        Preferences p = cachedPrefs;
        if (p != null) {
            return p;
        }
        synchronized (PluginSettings.class) {
            if (cachedPrefs == null) {
                try {
                    cachedPrefs = NbPreferences.forModule(PluginSettings.class);
                }
                catch (Throwable t) {
                    // NetBeans preference storage genuinely unavailable — fall
                    // back to a plain JDK node so callers get defaults instead of
                    // an exception. Logged once.
                    LOG.log(Level.WARNING, "NbPreferences unavailable; using fallback prefs (defaults only)", t);
                    cachedPrefs = Preferences.userRoot().node("kiwi/ingenuity/aicoder/plugin");
                }
            }
            return cachedPrefs;
        }
    }

    private static boolean getBoolean(PluginSettingsKeyEnum key) {
        return prefs().getBoolean(key.key(), key.defaultBoolean());
    }

    private static int getInt(PluginSettingsKeyEnum key) {
        return prefs().getInt(key.key(), key.defaultInt());
    }

    private static String getString(PluginSettingsKeyEnum key) {
        return prefs().get(key.key(), key.defaultString());
    }

    /**
     * Listens for changes on the plugin settings node.
     */
    public static void addPreferenceChangeListener(PreferenceChangeListener listener) {
        prefs().addPreferenceChangeListener(listener);
    }

    /**
     * Stops listening for changes on the plugin settings node.
     */
    public static void removePreferenceChangeListener(PreferenceChangeListener listener) {
        prefs().removePreferenceChangeListener(listener);
    }

    // The legacy session-default keys are @Deprecated in PluginSettingsKeyEnum. The accessors below are their sanctioned
    // readers (AiSessionSettings.effective*(), LegacyToolGroups, template seeding), so each carries a narrow
    // @SuppressWarnings("deprecation") instead of the whole class doing so.
    /**
     * Global switch for external MCP tools contributed by other NetBeans plugins. Off by default.
     */
    public static boolean isAllowExternalMcpTools() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_EXTERNAL_MCP_TOOLS);
    }

    /**
     * Global switch for external MCP tools contributed by other NetBeans plugins.
     */
    public static void setAllowExternalMcpTools(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.ALLOW_EXTERNAL_MCP_TOOLS.key(), v);
    }

    /**
     * IDE-wide approvals for external MCP tool modules.
     */
    public static ExternalToolApprovals getExternalToolApprovals() {
        return ExternalToolApprovals.parse(getString(PluginSettingsKeyEnum.EXTERNAL_TOOL_APPROVALS));
    }

    /**
     * Stores IDE-wide approvals for external MCP tool modules. Only the Options panel's store() may call this.
     */
    public static void setExternalToolApprovals(ExternalToolApprovals approvals) {
        ExternalToolApprovals value = approvals == null ? ExternalToolApprovals.EMPTY : approvals;
        prefs().put(PluginSettingsKeyEnum.EXTERNAL_TOOL_APPROVALS.key(), value.toJson());
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isSaveHistory() {
        return getBoolean(PluginSettingsKeyEnum.SAVE_HISTORY);
    }

    public static boolean isSaveSessionOnCloseIfTicked() {
        return getBoolean(PluginSettingsKeyEnum.SAVE_SESSION_ON_CLOSE_IF_TICKED);
    }

    public static void setSaveSessionOnCloseIfTicked(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.SAVE_SESSION_ON_CLOSE_IF_TICKED.key(), v);
    }

    public static int getDiffContextLines() {
        return getInt(PluginSettingsKeyEnum.DIFF_CONTEXT_LINES);
    }

    public static void setDiffContextLines(int v) {
        prefs().putInt(PluginSettingsKeyEnum.DIFF_CONTEXT_LINES.key(), v);
    }

    public static int getChatFontSize() {
        return getInt(PluginSettingsKeyEnum.CHAT_FONT_SIZE);
    }

    public static void setChatFontSize(int v) {
        prefs().putInt(PluginSettingsKeyEnum.CHAT_FONT_SIZE.key(), v);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAutoAccept() {
        return getBoolean(PluginSettingsKeyEnum.AUTO_ACCEPT);
    }

    // ---- Per-AI type ----
    public static boolean isAiEnabled(AiTypeEnum type) {
        boolean defaultEnabled = type.isEnabledByDefault();
        return prefs().getBoolean(PluginSettingsKeyEnum.AI_ENABLED_PREFIX.key() + type.key(), defaultEnabled);
    }

    public static void setAiEnabled(AiTypeEnum type, boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.AI_ENABLED_PREFIX.key() + type.key(), v);
    }

    /**
     * Removes a per-backend enabled override, restoring the backend's default state.
     */
    public static void clearAiEnabled(AiTypeEnum type) {
        prefs().remove(PluginSettingsKeyEnum.AI_ENABLED_PREFIX.key() + type.key());
    }

    // ---- Global session defaults ----
    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isRestrictToProjectFiles() {
        return getBoolean(PluginSettingsKeyEnum.RESTRICT_TO_PROJECT);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAllowWebRequests() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_WEB_REQUESTS);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11). Kept only so tests can seed the global.
     *
     * @deprecated no production code writes the global any more.
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    public static void setAllowWebRequests(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.ALLOW_WEB_REQUESTS.key(), v);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    public static boolean isAllowWebRequestAccess(WebRequestAccessOptionEnum option) {
        return getBoolean(PluginSettingsKeyEnum.forWebRequestAccessOption(option));
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAllowDatabaseAccess() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_DATABASE_ACCESS);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11). Kept only so tests can seed the global.
     *
     * @deprecated no production code writes the global any more.
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    public static void setAllowDatabaseAccess(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.ALLOW_DATABASE_ACCESS.key(), v);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAllowGitAccess() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_GIT_ACCESS);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11). Kept only so tests can seed the global.
     *
     * @deprecated no production code writes the global any more.
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    public static void setAllowGitAccess(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.ALLOW_GIT_ACCESS.key(), v);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    public static boolean isAllowGitAccessOption(GitAccessOptionEnum option) {
        return getBoolean(PluginSettingsKeyEnum.forGitAccessOption(option));
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11). Kept only so tests can seed the global.
     *
     * @deprecated no production code writes the global any more.
     */
    @Deprecated
    public static void setAllowGitAccessOption(GitAccessOptionEnum option, boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.forGitAccessOption(option).key(), v);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isEnableClipboardAccess() {
        return getBoolean(PluginSettingsKeyEnum.ENABLE_CLIPBOARD_ACCESS);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11). Kept only so tests can seed the global.
     *
     * @deprecated no production code writes the global any more.
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    public static void setEnableClipboardAccess(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.ENABLE_CLIPBOARD_ACCESS.key(), v);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    public static boolean isAllowDatabaseAccessOption(DatabaseAccessOptionEnum option) {
        return getBoolean(PluginSettingsKeyEnum.forDatabaseAccessOption(option));
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static int getDatabaseRowLimit() {
        return getInt(PluginSettingsKeyEnum.DATABASE_ROW_LIMIT);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAllowInterAiComms() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_INTER_AI_COMMS);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAutoNotifyInbox() {
        return getBoolean(PluginSettingsKeyEnum.AUTO_NOTIFY_INBOX);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAllowImportantMessages() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_IMPORTANT_MESSAGES);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isAllowIdleWatcherTimer() {
        return getBoolean(PluginSettingsKeyEnum.ALLOW_IDLE_WATCHER_TIMER);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static boolean isMcpSteering() {
        return getBoolean(PluginSettingsKeyEnum.MCP_STEERING);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11).
     */
    @SuppressWarnings("deprecation")
    public static int getMaxHistory() {
        return getInt(PluginSettingsKeyEnum.MAX_HISTORY);
    }

    /**
     * Legacy fallback only: read for existing sessions' unset values and when seeding the Default config/MCP templates.
     * New sessions take this from the Default config template (Decision 11). Kept only so tests can seed the global.
     *
     * @deprecated no production code writes the global any more.
     */
    @Deprecated
    @SuppressWarnings("deprecation")
    public static void setMaxHistory(int v) {
        prefs().putInt(PluginSettingsKeyEnum.MAX_HISTORY.key(), v);
    }

    public static boolean isDebugJson() {
        return getBoolean(PluginSettingsKeyEnum.DEBUG_JSON);
    }

    public static void setDebugJson(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.DEBUG_JSON.key(), v);
    }

    public static boolean isDebugContext() {
        return getBoolean(PluginSettingsKeyEnum.DEBUG_CONTEXT);
    }

    public static void setDebugContext(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.DEBUG_CONTEXT.key(), v);
    }

    public static int getHookServerPort() {
        return getInt(PluginSettingsKeyEnum.MCP_SERVER_PORT);
    }

    public static void setHookServerPort(int v) {
        prefs().putInt(PluginSettingsKeyEnum.MCP_SERVER_PORT.key(), v);
    }

    public static boolean isLogToolUse() {
        return getBoolean(PluginSettingsKeyEnum.LOG_TOOL_USE);
    }

    public static void setLogToolUse(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.LOG_TOOL_USE.key(), v);
    }

    public static String getTerminalCommand() {
        return getString(PluginSettingsKeyEnum.TERMINAL_COMMAND);
    }

    public static void setTerminalCommand(String value) {
        prefs().put(PluginSettingsKeyEnum.TERMINAL_COMMAND.key(), value == null ? "" : value.trim());
    }

    // ---- Inbox lifecycle ----
    public static int getInboxRetentionMinutes() {
        return getInt(PluginSettingsKeyEnum.INBOX_RETENTION_MINUTES);
    }

    public static void setInboxRetentionMinutes(int v) {
        prefs().putInt(PluginSettingsKeyEnum.INBOX_RETENTION_MINUTES.key(), Math.max(0, v));
    }

    public static int getInboxMaxSize() {
        return getInt(PluginSettingsKeyEnum.INBOX_MAX_SIZE);
    }

    public static void setInboxMaxSize(int v) {
        prefs().putInt(PluginSettingsKeyEnum.INBOX_MAX_SIZE.key(), Math.max(1, v));
    }

    // ---- New-session dialog memory ----
    public static AiTypeEnum getLastSessionAiType() {
        String key = getString(PluginSettingsKeyEnum.LAST_SESSION_AI_TYPE);
        AiTypeEnum type = AiTypeEnum.fromKey(key);
        if (type == null && key != null && !key.isBlank() && WARNED_AI_TYPES.add(key)) {
            LOG.log(Level.WARNING, "Unknown last-session AI type {0}; treating it as absent", key);
        }
        return type;
    }

    public static void setLastSessionAiType(AiTypeEnum type) {
        if (type != null) {
            prefs().put(PluginSettingsKeyEnum.LAST_SESSION_AI_TYPE.key(), type.key());
        }
    }

    // ---- Context broker global defaults ----
    public static String getContextTrimTrigger() {
        return getString(PluginSettingsKeyEnum.CONTEXT_TRIM_TRIGGER);
    }

    public static void setContextTrimTrigger(String v) {
        prefs().put(PluginSettingsKeyEnum.CONTEXT_TRIM_TRIGGER.key(), v);
    }

    public static String getContextTrimStrategy() {
        return getString(PluginSettingsKeyEnum.CONTEXT_TRIM_STRATEGY);
    }

    public static void setContextTrimStrategy(String v) {
        prefs().put(PluginSettingsKeyEnum.CONTEXT_TRIM_STRATEGY.key(), v);
    }

    public static int getContextTokenThreshold() {
        return getInt(PluginSettingsKeyEnum.CONTEXT_TOKEN_THRESHOLD);
    }

    public static void setContextTokenThreshold(int v) {
        prefs().putInt(PluginSettingsKeyEnum.CONTEXT_TOKEN_THRESHOLD.key(), v);
    }

    public static int getContextTrimTargetPercent() {
        return getInt(PluginSettingsKeyEnum.CONTEXT_TRIM_TARGET_PERCENT);
    }

    public static void setContextTrimTargetPercent(int v) {
        prefs().putInt(PluginSettingsKeyEnum.CONTEXT_TRIM_TARGET_PERCENT.key(), v);
    }

    public static int getContextMaxMessages() {
        return getInt(PluginSettingsKeyEnum.CONTEXT_MAX_MESSAGES);
    }

    public static void setContextMaxMessages(int v) {
        prefs().putInt(PluginSettingsKeyEnum.CONTEXT_MAX_MESSAGES.key(), v);
    }

    public static boolean isContextPersistOnClose() {
        return getBoolean(PluginSettingsKeyEnum.CONTEXT_PERSIST_ON_CLOSE);
    }

    public static void setContextPersistOnClose(boolean v) {
        prefs().putBoolean(PluginSettingsKeyEnum.CONTEXT_PERSIST_ON_CLOSE.key(), v);
    }

    public static int getOllamaMaxNarrationTurns() {
        return Math.max(1, getInt(PluginSettingsKeyEnum.OLLAMA_MAX_NARRATION_TURNS));
    }

    public static void setOllamaMaxNarrationTurns(int v) {
        prefs().putInt(PluginSettingsKeyEnum.OLLAMA_MAX_NARRATION_TURNS.key(), Math.max(1, v));
    }

    public static int getOllamaMaxUnproductiveRounds() {
        return Math.max(1, getInt(PluginSettingsKeyEnum.OLLAMA_MAX_UNPRODUCTIVE_ROUNDS));
    }

    public static void setOllamaMaxUnproductiveRounds(int v) {
        prefs().putInt(PluginSettingsKeyEnum.OLLAMA_MAX_UNPRODUCTIVE_ROUNDS.key(), Math.max(1, v));
    }

    /**
     * Floor of 1 so a corrupt or zero preference can never disable the cap — an uncapped tool loop is an unbounded
     * allocation, not merely a long one.
     */
    public static int getOllamaMaxToolIterations() {
        return Math.max(1, getInt(PluginSettingsKeyEnum.OLLAMA_MAX_TOOL_ITERATIONS));
    }

    public static void setOllamaMaxToolIterations(int v) {
        prefs().putInt(PluginSettingsKeyEnum.OLLAMA_MAX_TOOL_ITERATIONS.key(), Math.max(1, v));
    }

    private PluginSettings() {
    }
}
