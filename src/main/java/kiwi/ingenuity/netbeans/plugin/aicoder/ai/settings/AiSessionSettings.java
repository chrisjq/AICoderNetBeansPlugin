package kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import kiwi.ingenuity.netbeans.plugin.aicoder.DatabaseAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.GitAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.WebRequestAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;

public class AiSessionSettings {

    private static final Pattern MCP_ROUTING_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    // volatile: this object is shared by reference across the EDT, broker and
    // message-delivery threads and is mutated in place, so each field needs
    // safe cross-thread visibility.
    private volatile Integer maxHistory;
    private volatile Boolean saveHistory;
    private volatile Boolean restrictToProjectFiles;
    private volatile Boolean allowInterAiComms;
    private volatile Boolean autoNotifyInbox;
    private volatile Boolean allowImportantMessages;
    private volatile Boolean allowIdleWatcherTimer;
    private volatile Boolean mcpSteering;

    private volatile String sessionInstructions;
    private volatile Boolean autoAccept;
    private volatile Boolean allowWebRequests;
    private volatile Boolean allowWebRequestGet;
    private volatile Boolean allowWebRequestPost;
    private volatile Boolean allowWebRequestPut;
    private volatile Boolean allowWebRequestPatch;
    private volatile Boolean allowWebRequestDelete;
    private volatile Boolean allowWebRequestHead;
    private volatile Boolean allowWebRequestOptions;
    private volatile Boolean allowWebRequestHeaders;
    private volatile Boolean allowWebRequestBody;
    private volatile Boolean allowWebRequestLocalhost;
    private volatile Boolean allowWebRequestPrivateNetworks;
    private volatile Boolean allowDatabaseAccess;
    private volatile Boolean allowDatabaseReadOnly;
    private volatile Boolean allowListTables;
    private volatile Boolean allowDatabaseSchema;
    private volatile Boolean allowDatabaseSelect;
    private volatile Boolean allowDatabaseExecuteSql;
    private volatile Integer databaseRowLimit;
    private volatile Boolean allowGitAccess;
    private volatile Boolean allowGitRead;
    private volatile Boolean allowGitWrite;
    private volatile Boolean enableClipboardAccess;
    private volatile McpToolConfig mcpToolConfig;
    private volatile Set<String> enabledExternalRegistrationIds = Set.of();
    private volatile String mcpRoutingId;
    private volatile Boolean backendDebugLog;
    private final Object mcpRoutingIdLock = new Object();

    public AiSessionSettings() {
    }

    /**
     * Copies every persisted field, including null/unset values, without replacing the shared settings object.
     */
    public void copyFrom(AiSessionSettings source) {
        requireCompatible(source);
        for (Field field : copyableFields()) {
            writeField(field, this, readField(field, source));
        }
    }

    /**
     * Copies only the fields where {@code candidate} differs from {@code snapshot}. A field the caller did not change
     * keeps whatever this object holds now, so runtime fields written while the caller was working (such as the MCP
     * routing id) survive the commit.
     */
    public void copyChangedFrom(AiSessionSettings snapshot, AiSessionSettings candidate) {
        requireCompatible(snapshot);
        requireCompatible(candidate);
        for (Field field : copyableFields()) {
            Object base = readField(field, snapshot);
            Object next = readField(field, candidate);
            if (!Objects.equals(base, next)) {
                writeField(field, this, next);
            }
        }
    }

    private void requireCompatible(AiSessionSettings source) {
        if (source == null || !getClass().isAssignableFrom(source.getClass())
                && !source.getClass().isAssignableFrom(getClass())) {
            throw new IllegalArgumentException("incompatible settings");
        }
    }

    /**
     * The persisted fields of this class and its settings superclasses: no statics, no finals, no locks.
     */
    private List<Field> copyableFields() {
        List<Field> fields = new ArrayList<>();
        for (Class<?> type = getClass(); type != null && AiSessionSettings.class.isAssignableFrom(type);
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (Modifier.isStatic(modifiers) || Modifier.isFinal(modifiers)
                        || field.getName().endsWith("Lock")) {
                    continue;
                }
                field.setAccessible(true);
                fields.add(field);
            }
        }
        return fields;
    }

    private static Object readField(Field field, AiSessionSettings target) {
        try {
            return field.get(target);
        }
        catch (IllegalAccessException ex) {
            throw new IllegalStateException("Could not copy settings field " + field.getName(), ex);
        }
    }

    private static void writeField(Field field, AiSessionSettings target, Object value) {
        try {
            field.set(target, value);
        }
        catch (IllegalAccessException ex) {
            throw new IllegalStateException("Could not copy settings field " + field.getName(), ex);
        }
    }

    /**
     * Whether sessions with these settings can use the session memory tools; only the OpenAI Compatible backend does.
     */
    public boolean supportsSessionMemory() {
        return false;
    }

    public AiSessionSettings(Integer maxHistory, Boolean restrictToProjectFiles,
                             Boolean allowInterAiComms, Boolean autoNotifyInbox,
                             Boolean allowImportantMessages, String sessionInstructions,
                             Boolean autoAccept, Boolean allowWebRequests) {
        this(maxHistory, restrictToProjectFiles, allowInterAiComms, autoNotifyInbox,
             allowImportantMessages, sessionInstructions, autoAccept,
             allowWebRequests, null, null, null, null, null, null, null, null,
             null);
    }

    public AiSessionSettings(Integer maxHistory, Boolean restrictToProjectFiles,
                             Boolean allowInterAiComms, Boolean autoNotifyInbox,
                             Boolean allowImportantMessages, String sessionInstructions,
                             Boolean autoAccept, Boolean allowWebRequests,
                             Boolean allowWebRequestGet, Boolean allowWebRequestPost,
                             Boolean allowWebRequestPut, Boolean allowWebRequestPatch,
                             Boolean allowWebRequestDelete, Boolean allowWebRequestHead,
                             Boolean allowWebRequestOptions, Boolean allowWebRequestHeaders,
                             Boolean allowWebRequestBody) {
        this.maxHistory = maxHistory;
        this.restrictToProjectFiles = restrictToProjectFiles;
        this.allowInterAiComms = allowInterAiComms;
        this.autoNotifyInbox = autoNotifyInbox;
        this.allowImportantMessages = allowImportantMessages;
        this.sessionInstructions = sessionInstructions;
        this.autoAccept = autoAccept;
        this.allowWebRequests = allowWebRequests;
        this.allowWebRequestGet = allowWebRequestGet;
        this.allowWebRequestPost = allowWebRequestPost;
        this.allowWebRequestPut = allowWebRequestPut;
        this.allowWebRequestPatch = allowWebRequestPatch;
        this.allowWebRequestDelete = allowWebRequestDelete;
        this.allowWebRequestHead = allowWebRequestHead;
        this.allowWebRequestOptions = allowWebRequestOptions;
        this.allowWebRequestHeaders = allowWebRequestHeaders;
        this.allowWebRequestBody = allowWebRequestBody;
    }

    public Integer maxHistory() {
        return maxHistory;
    }

    public Boolean saveHistory() {
        return saveHistory;
    }

    public boolean effectiveSaveHistory() {
        return saveHistory != null ? saveHistory : PluginSettings.isSaveHistory();
    }

    public Boolean restrictToProjectFiles() {
        return restrictToProjectFiles;
    }

    public Boolean allowInterAiComms() {
        return allowInterAiComms;
    }

    public Boolean autoNotifyInbox() {
        return autoNotifyInbox;
    }

    public Boolean allowImportantMessages() {
        return allowImportantMessages;
    }

    public Boolean allowIdleWatcherTimer() {
        return allowIdleWatcherTimer;
    }

    public Boolean mcpSteering() {
        return mcpSteering;
    }

    public String sessionInstructions() {
        return sessionInstructions;
    }

    public Boolean autoAccept() {
        return autoAccept;
    }

    public Boolean allowWebRequests() {
        return allowWebRequests;
    }

    public Boolean allowWebRequestAccess(WebRequestAccessOptionEnum option) {
        return switch (option) {
            case GET ->
                allowWebRequestGet;
            case POST ->
                allowWebRequestPost;
            case PUT ->
                allowWebRequestPut;
            case PATCH ->
                allowWebRequestPatch;
            case DELETE ->
                allowWebRequestDelete;
            case HEAD ->
                allowWebRequestHead;
            case OPTIONS ->
                allowWebRequestOptions;
            case HEADERS ->
                allowWebRequestHeaders;
            case BODY ->
                allowWebRequestBody;
            case LOCALHOST ->
                allowWebRequestLocalhost;
            case PRIVATE_NETWORKS ->
                allowWebRequestPrivateNetworks;
        };
    }

    public int effectiveMaxHistory() {
        return maxHistory != null ? maxHistory : PluginSettings.getMaxHistory();
    }

    public boolean effectiveRestrictToProjectFiles() {
        return restrictToProjectFiles != null ? restrictToProjectFiles : PluginSettings.isRestrictToProjectFiles();
    }

    public boolean effectiveAllowInterAiComms() {
        return allowInterAiComms != null ? allowInterAiComms : PluginSettings.isAllowInterAiComms();
    }

    public boolean effectiveAutoNotifyInbox() {
        return autoNotifyInbox != null ? autoNotifyInbox : PluginSettings.isAutoNotifyInbox();
    }

    public boolean effectiveAllowImportantMessages() {
        return allowImportantMessages != null ? allowImportantMessages : PluginSettings.isAllowImportantMessages();
    }

    public boolean effectiveAllowIdleWatcherTimer() {
        return allowIdleWatcherTimer != null ? allowIdleWatcherTimer : PluginSettings.isAllowIdleWatcherTimer();
    }

    public boolean effectiveMcpSteering() {
        return mcpSteering != null ? mcpSteering : PluginSettings.isMcpSteering();
    }

    public boolean effectiveAutoAccept() {
        return autoAccept != null ? autoAccept : PluginSettings.isAutoAccept();
    }

    public boolean effectiveAllowWebRequests() {
        return allowWebRequests != null ? allowWebRequests : PluginSettings.isAllowWebRequests();
    }

    public boolean effectiveAllowWebRequestAccess(WebRequestAccessOptionEnum option) {
        Boolean value = allowWebRequestAccess(option);
        return value != null ? value : PluginSettings.isAllowWebRequestAccess(option);
    }

    public Boolean allowDatabaseAccess() {
        return allowDatabaseAccess;
    }

    public Boolean allowDatabaseAccessOption(DatabaseAccessOptionEnum option) {
        return switch (option) {
            case READ_ONLY ->
                allowDatabaseReadOnly;
            case LIST_TABLES ->
                allowListTables;
            case SCHEMA ->
                allowDatabaseSchema;
            case SELECT ->
                allowDatabaseSelect;
            case EXECUTE_SQL ->
                allowDatabaseExecuteSql;
        };
    }

    public Boolean allowGitAccess() {
        return allowGitAccess;
    }

    public Boolean allowGitAccessOption(GitAccessOptionEnum option) {
        return switch (option) {
            case READ ->
                allowGitRead;
            case WRITE ->
                allowGitWrite;
        };
    }

    public Integer databaseRowLimit() {
        return databaseRowLimit;
    }

    public Boolean enableClipboardAccess() {
        return enableClipboardAccess;
    }

    public McpToolConfig mcpToolConfig() {
        return mcpToolConfig;
    }

    /**
     * The ids of the external MCP tool registrations this session may use. Empty by default. An id is kept even when no
     * installed registration has it; such an id grants nothing.
     */
    public Set<String> getEnabledExternalRegistrationIds() {
        return enabledExternalRegistrationIds;
    }

    /**
     * The address of this session's MCP endpoint, or null if none has been generated yet. An address, not a credential:
     * it is written into backend configuration and process arguments.
     */
    public String mcpRoutingId() {
        return mcpRoutingId;
    }

    /**
     * Returns the routing id, generating and storing a random one if this session has none. Stable once generated.
     */
    public String ensureMcpRoutingId() {
        String existing = mcpRoutingId;
        if (existing != null) {
            return existing;
        }
        synchronized (mcpRoutingIdLock) {
            if (mcpRoutingId == null) {
                mcpRoutingId = UUID.randomUUID().toString();
            }
            return mcpRoutingId;
        }
    }

    public boolean effectiveAllowDatabaseAccess() {
        return allowDatabaseAccess != null ? allowDatabaseAccess : PluginSettings.isAllowDatabaseAccess();
    }

    public boolean effectiveAllowDatabaseAccessOption(DatabaseAccessOptionEnum option) {
        Boolean value = allowDatabaseAccessOption(option);
        return value != null ? value : PluginSettings.isAllowDatabaseAccessOption(option);
    }

    public boolean effectiveAllowGitAccess() {
        return allowGitAccess != null ? allowGitAccess : PluginSettings.isAllowGitAccess();
    }

    public boolean effectiveAllowGitAccessOption(GitAccessOptionEnum option) {
        Boolean value = allowGitAccessOption(option);
        return value != null ? value : PluginSettings.isAllowGitAccessOption(option);
    }

    public int effectiveDatabaseRowLimit() {
        return databaseRowLimit != null ? databaseRowLimit : PluginSettings.getDatabaseRowLimit();
    }

    public boolean effectiveEnableClipboardAccess() {
        return enableClipboardAccess != null ? enableClipboardAccess : PluginSettings.isEnableClipboardAccess();
    }

    public void setAutoAccept(Boolean newAutoAccept) {
        this.autoAccept = newAutoAccept;
    }

    public void setMaxHistory(Integer newMaxHistory) {
        this.maxHistory = newMaxHistory;
    }

    public void setSaveHistory(Boolean newSaveHistory) {
        this.saveHistory = newSaveHistory;
    }

    public void setRestrictToProjectFiles(Boolean newRestrictToProjectFiles) {
        this.restrictToProjectFiles = newRestrictToProjectFiles;
    }

    public void setAllowInterAiComms(Boolean newAllowInterAiComms) {
        this.allowInterAiComms = newAllowInterAiComms;
    }

    public void setAutoNotifyInbox(Boolean newAutoNotifyInbox) {
        this.autoNotifyInbox = newAutoNotifyInbox;
    }

    public void setAllowImportantMessages(Boolean newAllowImportantMessages) {
        this.allowImportantMessages = newAllowImportantMessages;
    }

    public void setAllowIdleWatcherTimer(Boolean newAllowIdleWatcherTimer) {
        this.allowIdleWatcherTimer = newAllowIdleWatcherTimer;
    }

    public void setMcpSteering(Boolean newMcpSteering) {
        this.mcpSteering = newMcpSteering;
    }

    public void setSessionInstructions(String newSessionInstructions) {
        this.sessionInstructions = newSessionInstructions;
    }

    public void setAllowWebRequests(Boolean newAllowWebRequests) {
        this.allowWebRequests = newAllowWebRequests;
    }

    public void setAllowWebRequestAccess(WebRequestAccessOptionEnum option, Boolean allowed) {
        switch (option) {
            case GET ->
                allowWebRequestGet = allowed;
            case POST ->
                allowWebRequestPost = allowed;
            case PUT ->
                allowWebRequestPut = allowed;
            case PATCH ->
                allowWebRequestPatch = allowed;
            case DELETE ->
                allowWebRequestDelete = allowed;
            case HEAD ->
                allowWebRequestHead = allowed;
            case OPTIONS ->
                allowWebRequestOptions = allowed;
            case HEADERS ->
                allowWebRequestHeaders = allowed;
            case BODY ->
                allowWebRequestBody = allowed;
            case LOCALHOST ->
                allowWebRequestLocalhost = allowed;
            case PRIVATE_NETWORKS ->
                allowWebRequestPrivateNetworks = allowed;
        }
    }

    public void setAllowDatabaseAccess(Boolean newAllowDatabaseAccess) {
        this.allowDatabaseAccess = newAllowDatabaseAccess;
    }

    public void setAllowDatabaseAccessOption(DatabaseAccessOptionEnum option, Boolean allowed) {
        switch (option) {
            case READ_ONLY ->
                allowDatabaseReadOnly = allowed;
            case LIST_TABLES ->
                allowListTables = allowed;
            case SCHEMA ->
                allowDatabaseSchema = allowed;
            case SELECT ->
                allowDatabaseSelect = allowed;
            case EXECUTE_SQL ->
                allowDatabaseExecuteSql = allowed;
        }
    }

    public void setAllowGitAccess(Boolean newAllowGitAccess) {
        this.allowGitAccess = newAllowGitAccess;
    }

    public void setAllowGitAccessOption(GitAccessOptionEnum option, Boolean allowed) {
        switch (option) {
            case READ ->
                allowGitRead = allowed;
            case WRITE ->
                allowGitWrite = allowed;
        }
    }

    public void setDatabaseRowLimit(Integer newDatabaseRowLimit) {
        this.databaseRowLimit = newDatabaseRowLimit;
    }

    public void setEnableClipboardAccess(Boolean newEnableClipboardAccess) {
        this.enableClipboardAccess = newEnableClipboardAccess;
    }

    public void setMcpToolConfig(McpToolConfig newMcpToolConfig) {
        this.mcpToolConfig = newMcpToolConfig;
    }

    /**
     * Replaces the enabled external registration ids. Null means none; null elements are dropped.
     */
    public void setEnabledExternalRegistrationIds(Set<String> ids) {
        this.enabledExternalRegistrationIds = ids == null
                                              ? Set.of()
                                              : Set.copyOf(ids.stream().filter(Objects::nonNull).toList());
    }

    /**
     * Whether this session writes everything sent to and received from the model to backend-debug.log in its session
     * folder, or null when not set.
     */
    public Boolean backendDebugLog() {
        return backendDebugLog;
    }

    /**
     * The backend debug log is off unless the session (or its config template) switches it on; there is no global
     * default.
     */
    public boolean effectiveBackendDebugLog() {
        return backendDebugLog != null && backendDebugLog;
    }

    public void setBackendDebugLog(Boolean newBackendDebugLog) {
        this.backendDebugLog = newBackendDebugLog;
    }

    public static boolean isValidMcpRoutingId(String id) {
        return id != null && MCP_ROUTING_ID.matcher(id).matches();
    }

    /**
     * Sets the session routing id. Null clears it; malformed values are ignored so persisted/user-provided data cannot
     * escape the session URL path (valid ids contain only ASCII letters, digits and hyphens and are 8-64 characters).
     */
    public void setMcpRoutingId(String newMcpRoutingId) {
        if (newMcpRoutingId != null && !isValidMcpRoutingId(newMcpRoutingId)) {
            return;
        }
        synchronized (mcpRoutingIdLock) {
            this.mcpRoutingId = newMcpRoutingId;
        }
    }

    public void applyDefaultSettingsFromGlobal() {
        if (maxHistory == null) {
            maxHistory = PluginSettings.getMaxHistory();
        }
        if (saveHistory == null) {
            saveHistory = PluginSettings.isSaveHistory();
        }
        if (restrictToProjectFiles == null) {
            restrictToProjectFiles = PluginSettings.isRestrictToProjectFiles();
        }
        if (allowInterAiComms == null) {
            allowInterAiComms = PluginSettings.isAllowInterAiComms();
        }
        if (autoNotifyInbox == null) {
            autoNotifyInbox = PluginSettings.isAutoNotifyInbox();
        }
        if (allowImportantMessages == null) {
            allowImportantMessages = PluginSettings.isAllowImportantMessages();
        }
        if (allowIdleWatcherTimer == null) {
            allowIdleWatcherTimer = PluginSettings.isAllowIdleWatcherTimer();
        }
        if (mcpSteering == null) {
            mcpSteering = PluginSettings.isMcpSteering();
        }
        if (autoAccept == null) {
            autoAccept = PluginSettings.isAutoAccept();
        }
        if (allowWebRequests == null) {
            allowWebRequests = PluginSettings.isAllowWebRequests();
        }
        for (WebRequestAccessOptionEnum o : WebRequestAccessOptionEnum.values()) {
            if (allowWebRequestAccess(o) == null) {
                setAllowWebRequestAccess(o, PluginSettings.isAllowWebRequestAccess(o));
            }
        }
        if (allowDatabaseAccess == null) {
            allowDatabaseAccess = PluginSettings.isAllowDatabaseAccess();
        }
        for (DatabaseAccessOptionEnum o : DatabaseAccessOptionEnum.values()) {
            if (allowDatabaseAccessOption(o) == null) {
                setAllowDatabaseAccessOption(o, PluginSettings.isAllowDatabaseAccessOption(o));
            }
        }
        if (allowGitAccess == null) {
            allowGitAccess = PluginSettings.isAllowGitAccess();
        }
        for (GitAccessOptionEnum o : GitAccessOptionEnum.values()) {
            if (allowGitAccessOption(o) == null) {
                setAllowGitAccessOption(o, PluginSettings.isAllowGitAccessOption(o));
            }
        }
        if (databaseRowLimit == null) {
            databaseRowLimit = PluginSettings.getDatabaseRowLimit();
        }
        if (enableClipboardAccess == null) {
            enableClipboardAccess = PluginSettings.isEnableClipboardAccess();
        }
        // sessionInstructions intentionally left as-is (no global equivalent).
    }

    public String getAdditionalInfo() {
        return "";
    }

    /**
     * Populates a JSON object with this settings' configuration. Only non-null values are added to the JSON object.
     */
    public void populateJsonObject(JsonObject cfgObj) {
        if (maxHistory != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.MAX_HISTORY.key(), maxHistory);
        }
        if (saveHistory != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.SAVE_HISTORY.key(), saveHistory);
        }
        if (restrictToProjectFiles != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.RESTRICT_TO_PROJECT_FILES.key(), restrictToProjectFiles);
        }
        if (allowInterAiComms != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ALLOW_INTER_AI_COMMS.key(), allowInterAiComms);
        }
        if (autoNotifyInbox != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.AUTO_NOTIFY_INBOX.key(), autoNotifyInbox);
        }
        if (allowImportantMessages != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ALLOW_IMPORTANT_MESSAGES.key(), allowImportantMessages);
        }
        if (allowIdleWatcherTimer != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ALLOW_IDLE_WATCHER_TIMER.key(), allowIdleWatcherTimer);
        }
        if (mcpSteering != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.MCP_STEERING.key(), mcpSteering);
        }
        if (sessionInstructions != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.SESSION_INSTRUCTIONS.key(), sessionInstructions);
        }
        if (autoAccept != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.AUTO_ACCEPT.key(), autoAccept);
        }
        if (allowWebRequests != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ALLOW_WEB_REQUESTS.key(), allowWebRequests);
        }
        for (WebRequestAccessOptionEnum option : WebRequestAccessOptionEnum.values()) {
            Boolean value = allowWebRequestAccess(option);
            if (value != null) {
                cfgObj.addProperty(AiSessionSettingsKeyEnum.forWebRequestAccessOption(option).key(), value);
            }
        }
        if (allowDatabaseAccess != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ALLOW_DATABASE_ACCESS.key(), allowDatabaseAccess);
        }
        for (DatabaseAccessOptionEnum option : DatabaseAccessOptionEnum.values()) {
            Boolean value = allowDatabaseAccessOption(option);
            if (value != null) {
                cfgObj.addProperty(AiSessionSettingsKeyEnum.forDatabaseAccessOption(option).key(), value);
            }
        }
        if (allowGitAccess != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ALLOW_GIT_ACCESS.key(), allowGitAccess);
        }
        for (GitAccessOptionEnum option : GitAccessOptionEnum.values()) {
            Boolean value = allowGitAccessOption(option);
            if (value != null) {
                cfgObj.addProperty(AiSessionSettingsKeyEnum.forGitAccessOption(option).key(), value);
            }
        }
        if (databaseRowLimit != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.DATABASE_ROW_LIMIT.key(), databaseRowLimit);
        }
        if (enableClipboardAccess != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.ENABLE_CLIPBOARD_ACCESS.key(), enableClipboardAccess);
        }
        if (mcpToolConfig != null) {
            cfgObj.add(AiSessionSettingsKeyEnum.MCP_TOOL_CONFIG.key(), mcpToolConfig.toJson());
        }
        if (!enabledExternalRegistrationIds.isEmpty()) {
            JsonArray ids = new JsonArray();
            enabledExternalRegistrationIds.stream().sorted().forEach(ids::add);
            cfgObj.add(AiSessionSettingsKeyEnum.EXTERNAL_MCP_TOOLS.key(), ids);
        }
        if (mcpRoutingId != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.MCP_ROUTING_ID.key(), mcpRoutingId);
        }
        if (backendDebugLog != null) {
            cfgObj.addProperty(AiSessionSettingsKeyEnum.BACKEND_DEBUG_LOG.key(), backendDebugLog);
        }
    }
}
