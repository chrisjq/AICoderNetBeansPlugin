package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.plugin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpSectionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpInstructionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog.ExternalToolEntry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.AbstractActionTool;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolRequestArguments;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolSchemaKeyEnum;

/**
 * Returns the full plugin usage guide on demand and marks the conversation as having loaded instructions. The MCP
 * server gates all other tools until this has been called once per conversation, so the slim initialize stub can point
 * the AI here instead of shipping the whole guide on every connect.
 * <p>
 * External tool sections are appended after the built-in guide, so the hidden-built-in-tool sentence filter never sees
 * or rewrites them.
 */
public class GetInstructionsTool extends AbstractActionTool {

    private static final String FORMAT_KEY = "format";
    private static final String WRITE_NOTE = "Changes open in the review diff; the user accepts or rejects them.";

    private final Function<AbstractAiSession, List<ExternalToolEntry>> externalTools;

    public GetInstructionsTool() {
        this(session -> ExternalToolCatalog.toolsFor(session));
    }

    GetInstructionsTool(Function<AbstractAiSession, List<ExternalToolEntry>> externalTools) {
        super(McpSectionEnum.PLUGIN,
              McpToolEnum.GET_INSTRUCTIONS.toolName(),
              "Returns the full NetBeans plugin usage guide (tool policies, the "
              + "diff-panel edit flow, refactoring and inter-AI messaging guidance). "
              + "You MUST call this once before using any other plugin tool — other "
              + "tools are rejected until you do.",
              null);
        this.externalTools = externalTools;
    }

    @Override
    public boolean isMutating() {
        return false;
    }

    @Override
    public String handle(ToolRequestArguments args, AbstractAiSession session) {
        AiTypeEnum type = session.getType();
        // The session's own handler map — the one tools/list answers from — so the guide and the tool list cannot
        // disagree about what exists.
        Map<McpToolEnum, McpToolInterface> handlers = session.getMcpToolHandlers();
        String full = McpInstructionRegistry.buildFullInstructions(type, handlers, session.getSettings());
        String guide = appendExternalSections(full, externalTools.apply(session));
        session.getAiSession().setInstructionsLoaded(true);
        return guide;
    }

    /**
     * Appends one section per registration that has visible tools. With no entries the guide is returned as the same
     * instance, so the output is unchanged.
     */
    static String appendExternalSections(String guide, List<ExternalToolEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return guide;
        }
        Map<ExternalRegistrationSnapshot, List<ExternalToolEntry>> byRegistration = new LinkedHashMap<>();
        for (ExternalToolEntry entry : entries) {
            byRegistration.computeIfAbsent(entry.registration(), r -> new ArrayList<>()).add(entry);
        }
        StringBuilder sb = new StringBuilder(guide);
        for (Map.Entry<ExternalRegistrationSnapshot, List<ExternalToolEntry>> group : byRegistration.entrySet()) {
            ExternalRegistrationSnapshot registration = group.getKey();
            sb.append("\n### ").append(oneLine(registration.displayName())).append("\n");
            String description = oneLine(registration.description());
            if (!description.isEmpty()) {
                sb.append(sentence(description)).append("\n");
            }
            boolean hasWrite = false;
            boolean hasAction = false;
            for (ExternalToolEntry entry : group.getValue()) {
                String summary = sentence(oneLine(entry.description()));
                sb.append("- ").append(entry.wireName())
                        .append(" (").append(entry.kind().jsonName()).append("):")
                        .append(summary.isEmpty() ? "" : " " + summary)
                        .append(" Parameters: ").append(parameters(entry.inputSchema())).append(".\n");
                hasWrite |= entry.kind() == ExternalToolKind.WRITE;
                hasAction |= entry.kind() == ExternalToolKind.ACTION;
            }
            if (hasWrite) {
                sb.append(WRITE_NOTE).append("\n");
            }
            if (hasAction) {
                sb.append("Action tools change things outside files and require user confirmation, subject to auto-accept.\n");
            }
        }
        return sb.toString().strip();
    }

    /**
     * Renders a tool's parameters as {@code name (type, required)} from its input schema, or {@code none}.
     */
    static String parameters(JsonObject schema) {
        JsonObject properties = schema.has(ToolSchemaKeyEnum.PROPERTIES.key())
                                ? schema.getAsJsonObject(ToolSchemaKeyEnum.PROPERTIES.key()) : new JsonObject();
        if (properties.size() == 0) {
            return "none";
        }
        Set<String> required = new HashSet<>();
        if (schema.has(ToolSchemaKeyEnum.REQUIRED.key())) {
            for (JsonElement name : schema.getAsJsonArray(ToolSchemaKeyEnum.REQUIRED.key())) {
                required.add(name.getAsString());
            }
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, JsonElement> property : properties.entrySet()) {
            String suffix = required.contains(property.getKey()) ? ", required" : "";
            parts.add(property.getKey() + " (" + typeOf(property.getValue().getAsJsonObject()) + suffix + ")");
        }
        return String.join(", ", parts);
    }

    /**
     * Shows the format (filePath, uri and so on) when the property has one, otherwise its JSON type.
     */
    private static String typeOf(JsonObject property) {
        if ("array".equals(property.get(ToolSchemaKeyEnum.TYPE.key()).getAsString())) {
            return describe(property.getAsJsonObject(ToolSchemaKeyEnum.ITEMS.key())) + "[]";
        }
        return describe(property);
    }

    private static String describe(JsonObject property) {
        if (property.has(FORMAT_KEY)) {
            return property.get(FORMAT_KEY).getAsString();
        }
        return property.get(ToolSchemaKeyEnum.TYPE.key()).getAsString();
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }

    private static String sentence(String text) {
        if (text.isEmpty() || text.endsWith(".") || text.endsWith("!") || text.endsWith("?")) {
            return text;
        }
        return text + ".";
    }
}
