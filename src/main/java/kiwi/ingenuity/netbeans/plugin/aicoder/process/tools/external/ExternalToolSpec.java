package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Objects;

/**
 * One tool declared by an external plugin.
 *
 * @param name the bare tool name, such as {@code ReadNote}; the wire name adds the plugin id in front
 * @param description the display copy, with control characters removed
 * @param kind whether the tool reads or proposes writes
 * @param parameters the parameters in declared order
 */
public record ExternalToolSpec(String name, String description, ExternalToolKind kind, List<ExternalParamSpec> parameters) {

    public ExternalToolSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(kind, "kind");
        parameters = List.copyOf(parameters);
    }

    /**
     * Returns the MCP input schema for this tool. Credentials are not included: AI Coder adds them itself. Semantic
     * types are sent as strings, and array types as arrays of their item type.
     *
     * @return a JSON Schema object with properties, required names and {@code additionalProperties: false}
     */
    public JsonObject inputSchema() {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        JsonObject properties = new JsonObject();
        JsonArray required = new JsonArray();
        for (ExternalParamSpec param : parameters) {
            properties.add(param.name(), propertySchema(param));
            if (param.required()) {
                required.add(param.name());
            }
        }
        schema.add("properties", properties);
        if (required.size() > 0) {
            schema.add("required", required);
        }
        schema.addProperty("additionalProperties", false);
        return schema;
    }

    private static JsonObject propertySchema(ExternalParamSpec param) {
        JsonObject property = new JsonObject();
        if (param.type().isArray()) {
            property.addProperty("type", "array");
            JsonObject items = new JsonObject();
            items.addProperty("type", param.type().wireType());
            property.add("items", items);
        }
        else {
            property.addProperty("type", param.type().wireType());
        }
        property.addProperty("description", param.description());
        return property;
    }
}
