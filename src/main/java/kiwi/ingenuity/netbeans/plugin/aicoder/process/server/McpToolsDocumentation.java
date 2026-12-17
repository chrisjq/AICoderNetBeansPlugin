package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import kiwi.ingenuity.netbeans.plugin.aicoder.FeatureEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpInstructionOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpSectionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptor;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleStatus;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalToolSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolText;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolHandlerFactory;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolSchemaKeyEnum;

/**
 * Builds credential-free MCP tool documentation from the live tool registry.
 */
public final class McpToolsDocumentation {

    private static final EnumSet<McpInstructionOptionEnum> DOCUMENTATION_OPTIONS
            = EnumSet.of(McpInstructionOptionEnum.TOOL_INSTRUCTION);

    public static String buildHtml() {
        return buildHtml(ExternalToolRegistry.getDefault(), FeatureEnum.EXTERNAL_MCP_TOOLS.isEnabled(),
                         PluginSettings.isAllowExternalMcpTools());
    }

    static String buildHtml(ExternalToolRegistry registry, boolean featureEnabled, boolean switchEnabled) {
        return buildHtml(registry.snapshot(), module -> registry.statusOf(module) == ExternalModuleStatus.APPROVED,
                         featureEnabled, switchEnabled);
    }

    static String buildHtml(ExternalToolSnapshot snapshot, Predicate<ExternalModuleSnapshot> approved,
                            boolean featureEnabled, boolean switchEnabled) {
        Map<McpToolEnum, McpToolInterface> handlers = ToolHandlerFactory.getToolHandlers(null);
        Map<McpSectionEnum, StringBuilder> sections = new LinkedHashMap<>();
        for (McpSectionEnum section : McpSectionEnum.values()) {
            sections.put(section, new StringBuilder());
        }
        for (McpToolEnum tool : McpToolEnum.values()) {
            McpToolInterface handler = handlers.get(tool);
            if (handler == null || handler.section() == null) {
                continue;
            }
            JsonObject schema = handler.schema(DOCUMENTATION_OPTIONS);
            removeCredentials(schema);
            String description = schema.has(ToolSchemaKeyEnum.DESCRIPTION.key())
                                 ? schema.get(ToolSchemaKeyEnum.DESCRIPTION.key()).getAsString() : "";
            StringBuilder section = sections.get(handler.section());
            section.append("<h3>").append(escape(tool.toolName())).append("</h3>");
            if (!description.isBlank()) {
                section.append("<p>").append(escape(redactCredentialReferences(description))).append("</p>");
            }
            appendProperties(section, schema);
        }

        StringBuilder html = new StringBuilder("<html><body>")
                .append("<h1>MCP Tools</h1><p>Tool documentation is generated from the current MCP handlers. Session credentials are intentionally omitted.</p>");
        for (Map.Entry<McpSectionEnum, StringBuilder> entry : sections.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                html.append("<h2>").append(escape(entry.getKey().title())).append("</h2>")
                        .append(entry.getValue());
            }
        }
        if (featureEnabled && switchEnabled) {
            appendPluginTools(html, snapshot, approved);
        }
        return html.append("</body></html>").toString();
    }

    private static void appendPluginTools(StringBuilder html, ExternalToolSnapshot snapshot,
                                          Predicate<ExternalModuleSnapshot> approved) {
        List<Registration> registrations = new ArrayList<>();
        for (ExternalModuleSnapshot module : snapshot.modules()) {
            if (approved.test(module)) {
                for (ExternalRegistrationSnapshot registration : module.registrations()) {
                    if (registration.valid() && registration.descriptor() != null) {
                        registrations.add(new Registration(module, registration));
                    }
                }
            }
        }
        registrations.sort(Comparator.comparing(item -> item.registration().id()));
        if (registrations.isEmpty()) {
            return;
        }
        html.append("<h2>Plugin tools</h2>");
        for (Registration item : registrations) {
            ExternalToolDescriptor descriptor = item.registration().descriptor();
            html.append("<h3>").append(escape(item.registration().displayName())).append(" — ")
                    .append(escape(item.module().moduleDisplayName())).append(" (")
                    .append(escape(item.module().codeNameBase())).append(")</h3>")
                    .append("<p>").append(escape(descriptor.description())).append("</p>");
            for (ExternalToolSpec tool : descriptor.tools()) {
                html.append("<h4>").append(escape(descriptor.id() + "_" + tool.name()))
                        .append(" (").append(escape(tool.kind().jsonName())).append(")</h4>")
                        .append("<p>").append(escape(tool.description())).append("</p>");
                if (tool.kind() == ExternalToolKind.ACTION) {
                    html.append("<p>").append(escape(ExternalToolText.ACTION_WARNING)).append("</p>");
                }
                if (tool.parameters().isEmpty()) {
                    html.append("<p>No parameters.</p>");
                }
                else {
                    html.append("<ul>");
                    for (ExternalParamSpec parameter : tool.parameters()) {
                        html.append("<li><b>").append(escape(parameter.name())).append("</b> - ")
                                .append(escape(parameter.description())).append(" (")
                                .append(escape(parameter.type().jsonName()));
                        if (parameter.required()) {
                            html.append(", required");
                        }
                        html.append(")</li>");
                    }
                    html.append("</ul>");
                }
            }
        }
    }

    private record Registration(ExternalModuleSnapshot module, ExternalRegistrationSnapshot registration) {

    }

    private static void appendProperties(StringBuilder html, JsonObject schema) {
        JsonObject input = schema.getAsJsonObject(ToolSchemaKeyEnum.INPUT_SCHEMA.key());
        JsonObject properties = input == null ? null : input.getAsJsonObject(ToolSchemaKeyEnum.PROPERTIES.key());
        if (properties == null || properties.isEmpty()) {
            html.append("<p>No parameters.</p>");
            return;
        }
        JsonArray required = input.has(ToolSchemaKeyEnum.REQUIRED.key())
                             ? input.getAsJsonArray(ToolSchemaKeyEnum.REQUIRED.key()) : null;
        html.append("<ul>");
        for (Map.Entry<String, JsonElement> entry : properties.entrySet()) {
            JsonObject property = entry.getValue().getAsJsonObject();
            html.append("<li><b>").append(escape(entry.getKey())).append("</b>");
            appendPropertyDetails(html, property, isRequired(required, entry.getKey()));
            html.append("</li>");
        }
        html.append("</ul>");
    }

    private static void appendPropertyDetails(StringBuilder html, JsonObject property, boolean required) {
        if (property.has(ToolSchemaKeyEnum.DESCRIPTION.key())) {
            html.append(" - ").append(escape(redactCredentialReferences(
                    property.get(ToolSchemaKeyEnum.DESCRIPTION.key()).getAsString())));
        }
        if (property.has(ToolSchemaKeyEnum.TYPE.key())) {
            html.append(" (").append(escape(property.get(ToolSchemaKeyEnum.TYPE.key()).getAsString()));
            if (required) {
                html.append(", required");
            }
            if (property.has(ToolSchemaKeyEnum.DEFAULT.key())) {
                html.append(", default: ").append(escape(property.get(ToolSchemaKeyEnum.DEFAULT.key()).toString()));
            }
            html.append(")");
        }
        else if (required) {
            html.append(" (required)");
        }
    }

    private static boolean isRequired(JsonArray required, String name) {
        if (required == null) {
            return false;
        }
        for (JsonElement element : required) {
            if (name.equals(element.getAsString())) {
                return true;
            }
        }
        return false;
    }

    private static void removeCredentials(JsonObject schema) {
        if (schema == null || !schema.has(ToolSchemaKeyEnum.INPUT_SCHEMA.key())) {
            return;
        }
        JsonObject input = schema.getAsJsonObject(ToolSchemaKeyEnum.INPUT_SCHEMA.key());
        if (input == null) {
            return;
        }
        if (input.has(ToolSchemaKeyEnum.PROPERTIES.key())) {
            input.getAsJsonObject(ToolSchemaKeyEnum.PROPERTIES.key()).remove(McpToolPropertyEnum.SESSION_ID.key());
            input.getAsJsonObject(ToolSchemaKeyEnum.PROPERTIES.key()).remove(McpToolPropertyEnum.SECRET_KEY.key());
        }
        if (input.has(ToolSchemaKeyEnum.REQUIRED.key()) && input.get(ToolSchemaKeyEnum.REQUIRED.key()).isJsonArray()) {
            JsonArray required = input.getAsJsonArray(ToolSchemaKeyEnum.REQUIRED.key());
            for (int index = required.size() - 1; index >= 0; index--) {
                String name = required.get(index).getAsString();
                if (McpToolPropertyEnum.SESSION_ID.key().equals(name)
                        || McpToolPropertyEnum.SECRET_KEY.key().equals(name)) {
                    required.remove(index);
                }
            }
        }
    }

    private static String redactCredentialReferences(String value) {
        return value.replaceAll("(?i)session\\s*id", "current session")
                .replaceAll("(?i)secret\\s*key", "current session credential");
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private McpToolsDocumentation() {
    }
}
