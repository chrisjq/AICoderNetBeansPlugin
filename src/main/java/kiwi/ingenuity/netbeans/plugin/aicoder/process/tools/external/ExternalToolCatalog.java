package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import kiwi.ingenuity.netbeans.plugin.aicoder.FeatureEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpInstructionOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServerUtil;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.ExternalToolKey;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolAccess;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolSchemas;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolSchemaKeyEnum;

/**
 * Single lookup point for external MCP tools visible to a session. Callers use this class rather than querying the
 * registry or adapter directly, so the visibility gate lives in one place.
 */
public final class ExternalToolCatalog {

    private static final Logger LOG = Logger.getLogger(ExternalToolCatalog.class.getName());
    private static final ExternalToolAdapter ADAPTER = new ExternalToolAdapter();

    static {
        registerPoolRetention(ExternalToolRegistry.getDefault(), ADAPTER);
    }

    static void registerPoolRetention(ExternalToolRegistry registry, ExternalToolAdapter adapter) {
        registerPoolRetention(registry, adapter::retainPools);
    }

    static void registerPoolRetention(ExternalToolRegistry registry, Consumer<Set<String>> retainPools) {
        registry.addPublishListener(snapshot -> retainPools.accept(validRegistrationIds(snapshot)));
    }

    private ExternalToolCatalog() {
    }

    public static List<ExternalToolEntry> toolsFor(AbstractAiSession session) {
        return toolsFor(session, ExternalToolRegistry.getDefault(), FeatureEnum.EXTERNAL_MCP_TOOLS::isEnabled,
                        PluginSettings::isAllowExternalMcpTools);
    }

    static List<ExternalToolEntry> toolsFor(AbstractAiSession session, ExternalToolRegistry registry,
                                            BooleanSupplier featureEnabled, BooleanSupplier switchEnabled) {

        if (session == null || registry == null || !featureEnabled.getAsBoolean() || !switchEnabled.getAsBoolean()) {
            return List.of();
        }
        Set<ExternalToolKey> enabled = McpToolAccess.configOf(session.getSettings()).enabledExternalTools();
        return entriesFor(registry.forSession()).stream()
                .filter(entry -> enabled.stream().anyMatch(key -> key.module().equals(entry.module().codeNameBase())
                        && key.wireName().equals(entry.wireName()) && key.permits(entry.kind())))
                .toList();
    }

    static List<ExternalToolEntry> entriesFor(ExternalToolRegistry.ExternalToolSnapshot snapshot) {
        if (snapshot == null) {
            return List.of();
        }
        List<ExternalToolEntry> entries = new ArrayList<>();
        for (ExternalToolRegistry.ExternalModuleSnapshot module : snapshot.modules()) {
            for (ExternalToolRegistry.ExternalRegistrationSnapshot registration : module.registrations()) {
                ExternalToolDescriptor descriptor = registration.descriptor();
                if (descriptor == null) {
                    continue;
                }
                for (ExternalToolSpec tool : descriptor.tools()) {
                    entries.add(new ExternalToolEntry(
                            ExternalToolAdapter.wireName(descriptor, tool),
                            tool.description(),
                            inputSchema(tool),
                            tool.kind(),
                            tool,
                            registration,
                            descriptor,
                            module.moduleDisplayName(),
                            module));
                }
            }
        }
        entries.sort(Comparator.comparing((ExternalToolEntry entry) -> entry.registration().id())
                .thenComparing(entry -> entry.toolSpec().name()));
        return List.copyOf(entries);
    }

    public static ExternalToolEntry find(AbstractAiSession session, String wireName) {
        return find(session, wireName, ExternalToolRegistry.getDefault(), FeatureEnum.EXTERNAL_MCP_TOOLS::isEnabled,
                    PluginSettings::isAllowExternalMcpTools);
    }

    static ExternalToolEntry find(AbstractAiSession session, String wireName, ExternalToolRegistry registry,
                                  BooleanSupplier featureEnabled, BooleanSupplier switchEnabled) {

        if (wireName == null || wireName.isBlank()) {
            return null;
        }
        for (ExternalToolEntry entry : toolsFor(session, registry, featureEnabled, switchEnabled)) {
            if (wireName.equals(entry.wireName())) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Keeps currently approved tools and records their current kind.
     */
    public static McpToolConfig filterApproved(McpToolConfig config) {
        return filterApproved(config, ExternalToolRegistry.getDefault().forSession());
    }

    public static McpToolConfig filterApproved(McpToolConfig config, ExternalToolRegistry.ExternalToolSnapshot approved) {
        Set<ExternalToolKey> selected = new LinkedHashSet<>();
        for (ExternalToolEntry entry : entriesFor(approved)) {
            if (config.enabledExternalTools().stream().anyMatch(key
                    -> key.module().equals(entry.module().codeNameBase())
                    && key.wireName().equals(entry.wireName()) && key.permits(entry.kind()))) {
                selected.add(new ExternalToolKey(entry.module().codeNameBase(), entry.wireName(), entry.kind()));
            }
        }
        return McpToolConfig.of(config.disabledGroups(), selected);
    }

    public static ExternalToolEntry findApproved(String wireName) {
        return findApproved(wireName, ExternalToolRegistry.getDefault());
    }

    static ExternalToolEntry findApproved(String wireName, ExternalToolRegistry registry) {
        if (wireName == null || wireName.isBlank() || registry == null) {
            return null;
        }
        return entriesFor(registry.forSession()).stream()
                .filter(entry -> wireName.equals(entry.wireName())).findFirst().orElse(null);
    }

    public static String switchedOffMessage(String wireName) {
        return "Tool not enabled for this session: " + wireName
                + ". It is switched off for this session (session settings → MCP Tools).";
    }

    public static String refusalMessage(String wireName) {
        return refusalMessage(wireName, ExternalToolRegistry.getDefault(), FeatureEnum.EXTERNAL_MCP_TOOLS::isEnabled,
                              PluginSettings::isAllowExternalMcpTools);
    }

    static String refusalMessage(String wireName, ExternalToolRegistry registry, BooleanSupplier featureEnabled,
                                 BooleanSupplier switchEnabled) {
        if (featureEnabled.getAsBoolean() && switchEnabled.getAsBoolean() && findApproved(wireName, registry) != null) {
            return switchedOffMessage(wireName);
        }
        return null;
    }

    @FunctionalInterface
    interface ToolCallInvoker {

        String call(AbstractAiSession session, ExternalToolEntry entry, JsonObject args);
    }

    public static String call(McpHookServer server, AbstractAiSession session, String wireName, JsonObject args) {
        return call(server, session, wireName, args, ExternalToolRegistry.getDefault(), ADAPTER,
                    FeatureEnum.EXTERNAL_MCP_TOOLS::isEnabled, PluginSettings::isAllowExternalMcpTools);
    }

    static String call(McpHookServer server, AbstractAiSession session, String wireName, JsonObject args,
                       ExternalToolRegistry registry, ExternalToolAdapter adapter,
                       BooleanSupplier featureEnabled, BooleanSupplier switchEnabled) {
        return call(server, session, wireName, args, registry,
                    (callSession, entry, callArgs) -> invokeAdapter(server, adapter, registry, callSession, entry, callArgs),
                    featureEnabled, switchEnabled);
    }

    static String call(McpHookServer server, AbstractAiSession session, String wireName, JsonObject args,
                       ExternalToolRegistry registry, ToolCallInvoker invoker,
                       BooleanSupplier featureEnabled, BooleanSupplier switchEnabled) {
        try {
            ExternalToolEntry entry = find(session, wireName, registry, featureEnabled, switchEnabled);
            if (entry == null) {
                McpHookServerUtil.logToolUse(sessionNameOf(session), wireName, new JsonObject());
                String refusal = refusalMessage(wireName, registry, featureEnabled, switchEnabled);
                return refusal != null ? "Error: " + refusal : "Error: unknown tool " + wireName;
            }
            JsonObject argsForHandler = stripCredentials(args);
            McpHookServerUtil.logToolUse(sessionNameOf(session), wireName, argsForHandler);
            return invoker.call(session, entry, argsForHandler);
        }
        catch (VirtualMachineError e) {
            throw e;
        }
        catch (Throwable t) {
            LOG.log(Level.WARNING, "External tool call failed: " + wireName, t);
            McpHookServerUtil.logToolUse(sessionNameOf(session), wireName, new JsonObject());
            return "Error: " + wireName + " failed: " + t.getClass().getName();
        }
    }

    private static String invokeAdapter(McpHookServer server, ExternalToolAdapter adapter, ExternalToolRegistry registry,
                                        AbstractAiSession session, ExternalToolEntry entry, JsonObject args) {
        Function<String, String> handler = registry.handlerFor(entry.module(), entry.registration());
        if (handler == null) {
            return "Error: " + entry.moduleDisplayName() + " could not be started";
        }
        return adapter.call(server, session, entry.moduleDisplayName(), entry.descriptor(), entry.toolSpec(), args, handler);
    }

    private static JsonObject stripCredentials(JsonObject args) {
        JsonObject copy = args == null ? new JsonObject() : args.deepCopy();
        copy.remove(McpToolPropertyEnum.SESSION_ID.key());
        copy.remove(McpToolPropertyEnum.SECRET_KEY.key());
        return copy;
    }

    private static String sessionNameOf(AbstractAiSession session) {
        return session == null ? null : session.getSessionName();
    }

    public static void resetSuspensions() {
        ADAPTER.resetAllSuspensions();
    }

    static void resetSuspensions(ExternalToolAdapter adapter) {
        if (adapter != null) {
            adapter.resetAllSuspensions();
        }
    }

    public static Set<String> wireNamesFor(AbstractAiSession session) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (ExternalToolEntry entry : toolsFor(session)) {
            names.add(entry.wireName());
        }
        return Set.copyOf(names);
    }

    public static JsonObject schemaObject(ExternalToolEntry entry, Set<McpInstructionOptionEnum> options) {
        JsonObject schema = new JsonObject();
        schema.addProperty(ToolSchemaKeyEnum.NAME.key(), entry.wireName());
        schema.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), entry.description() == null ? "" : entry.description());
        schema.add(ToolSchemaKeyEnum.INPUT_SCHEMA.key(), entry.inputSchema().deepCopy());
        return McpToolSchemas.applyCredentialsIfRequested(schema, options == null ? Set.of() : options);
    }

    static JsonObject inputSchema(ExternalToolSpec tool) {
        JsonObject schema = tool.inputSchema();
        JsonObject properties = schema.getAsJsonObject(ToolSchemaKeyEnum.PROPERTIES.key());
        if (properties != null) {
            for (ExternalParamSpec param : tool.parameters()) {
                if (properties.get(param.name()) instanceof JsonObject property) {
                    String format = formatHint(param.type());
                    if (format != null && !property.has("format")) {
                        property.addProperty("format", format);
                    }
                }
            }
        }
        return schema;
    }

    private static String formatHint(ExternalParamType type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case FILE_PATH ->
                "filePath";
            case DIRECTORY_PATH ->
                "directoryPath";
            case PROJECT_PATH ->
                "projectPath";
            case URL ->
                "uri";
            default ->
                null;
        };
    }

    private static Set<String> validRegistrationIds(ExternalToolRegistry.ExternalToolSnapshot snapshot) {
        if (snapshot == null) {
            return Set.of();
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (ExternalToolRegistry.ExternalModuleSnapshot module : snapshot.modules()) {
            for (ExternalToolRegistry.ExternalRegistrationSnapshot registration : module.registrations()) {
                if (registration != null && registration.valid() && registration.id() != null && !registration.id().isBlank()) {
                    ids.add(registration.id());
                }
            }
        }
        return Set.copyOf(ids);
    }

    public record ExternalToolEntry(String wireName, String description, JsonObject inputSchema, ExternalToolKind kind,
                                    ExternalToolSpec toolSpec,
                                    ExternalToolRegistry.ExternalRegistrationSnapshot registration,
                                    ExternalToolDescriptor descriptor,
                                    String moduleDisplayName,
                                    ExternalToolRegistry.ExternalModuleSnapshot module) {

        public ExternalToolEntry {
            Objects.requireNonNull(wireName, "wireName");
            Objects.requireNonNull(inputSchema, "inputSchema");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(toolSpec, "toolSpec");
            Objects.requireNonNull(registration, "registration");
            Objects.requireNonNull(descriptor, "descriptor");
            Objects.requireNonNull(moduleDisplayName, "moduleDisplayName");
            Objects.requireNonNull(module, "module");
        }
    }
}
