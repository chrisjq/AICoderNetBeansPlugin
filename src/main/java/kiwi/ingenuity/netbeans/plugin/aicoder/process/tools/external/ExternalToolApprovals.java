package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable, versioned approvals for external MCP tool modules. The stored format is
 * {@code {"v":1,"modules":{"<codeNameBase>":"<fp1 hex>"}}}.
 */
public final class ExternalToolApprovals {

    private static final int VERSION = 1;
    public static final ExternalToolApprovals EMPTY = new ExternalToolApprovals(Map.of());

    private final Map<String, String> modules;

    private ExternalToolApprovals(Map<String, String> modules) {
        this.modules = Map.copyOf(modules);
    }

    /**
     * Parses a stored approvals value. Null, blank, malformed, wrong version, or wrong shape values fail closed to
     * {@link #EMPTY}.
     */
    public static ExternalToolApprovals parse(String json) {
        if (json == null || json.isBlank()) {
            return EMPTY;
        }
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                return EMPTY;
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonElement version = root.get("v");
            if (version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                    || version.getAsInt() != VERSION) {
                return EMPTY;
            }
            JsonElement modulesElement = root.get("modules");
            if (modulesElement == null || !modulesElement.isJsonObject()) {
                return EMPTY;
            }
            JsonObject modulesObject = modulesElement.getAsJsonObject();
            Map<String, String> modules = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : modulesObject.entrySet()) {
                String codeNameBase = entry.getKey();
                JsonElement value = entry.getValue();
                if (codeNameBase == null || codeNameBase.isBlank() || value == null || !value.isJsonPrimitive()
                        || !value.getAsJsonPrimitive().isString()) {
                    return EMPTY;
                }
                modules.put(codeNameBase, value.getAsString());
            }
            return modules.isEmpty() ? EMPTY : new ExternalToolApprovals(modules);
        }
        catch (RuntimeException e) {
            return EMPTY;
        }
    }

    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("v", VERSION);
        JsonObject modulesObject = new JsonObject();
        for (Map.Entry<String, String> entry : modules.entrySet()) {
            modulesObject.addProperty(entry.getKey(), entry.getValue());
        }
        root.add("modules", modulesObject);
        return root.toString();
    }

    public boolean isApproved(String codeNameBase, String fingerprint) {
        if (codeNameBase == null || codeNameBase.isBlank() || fingerprint == null || fingerprint.isEmpty()) {
            return false;
        }
        return Objects.equals(modules.get(codeNameBase), fingerprint);
    }

    public boolean hasApproval(String codeNameBase) {
        if (codeNameBase == null || codeNameBase.isBlank()) {
            return false;
        }
        return modules.containsKey(codeNameBase);
    }

    public ExternalToolApprovals withApproval(String codeNameBase, String fingerprint) {
        if (codeNameBase == null || codeNameBase.isBlank() || fingerprint == null || fingerprint.isEmpty()) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(modules);
        next.put(codeNameBase, fingerprint);
        return new ExternalToolApprovals(next);
    }

    public ExternalToolApprovals withoutApproval(String codeNameBase) {
        if (codeNameBase == null || !modules.containsKey(codeNameBase)) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(modules);
        next.remove(codeNameBase);
        return next.isEmpty() ? EMPTY : new ExternalToolApprovals(next);
    }

    Map<String, String> modules() {
        return modules;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ExternalToolApprovals that)) {
            return false;
        }
        return Objects.equals(modules, that.modules);
    }

    @Override
    public int hashCode() {
        return Objects.hash(modules);
    }

    @Override
    public String toString() {
        return toJson();
    }
}
