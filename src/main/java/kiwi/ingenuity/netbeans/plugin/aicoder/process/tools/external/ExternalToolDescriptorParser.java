package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Parses and validates an external tool descriptor ({@code aicoder-tools.json}). This class is pure Java: it does not
 * touch NetBeans, the file system or any session. The text is read strictly (see {@link StrictJson}): lenient syntax,
 * duplicate keys and trailing content are all errors.
 *
 * <p>
 * Every problem is collected, not just the first. A descriptor with any problem produces no
 * {@link ExternalToolDescriptor}. Unknown fields are rejected at every level.
 */
public final class ExternalToolDescriptorParser {

    static final Pattern ID_PATTERN = Pattern.compile("[a-z][a-z0-9]{0,9}");
    static final Pattern TOOL_NAME_PATTERN = Pattern.compile("[A-Z][A-Za-z0-9]{0,19}");
    static final Pattern PARAM_NAME_PATTERN = Pattern.compile("[a-z][A-Za-z0-9]{0,31}");

    /**
     * Limits on display text, counted in code points after control characters are removed.
     */
    static final int DISPLAY_NAME_MAX = 100;
    static final int PLUGIN_DESCRIPTION_MAX = 300;
    static final int TOOL_DESCRIPTION_MAX = 1000;
    static final int PARAM_DESCRIPTION_MAX = 300;

    private static final List<String> RESERVED_ID_PREFIXES = List.of("ai", "nb", "mcp");
    /**
     * Compared in lower case, so {@code SessionId} is refused as well.
     */
    private static final Set<String> RESERVED_PARAM_NAMES = Set.of("sessionid", "secretkey");
    private static final Set<String> TOP_LEVEL_FIELDS
            = Set.of("aicoderTools", "id", "displayName", "description", "tools");
    private static final Set<String> TOOL_FIELDS = Set.of("name", "description", "kind", "parameters");
    private static final Set<String> PARAM_FIELDS = Set.of("name", "type", "required", "description");

    private ExternalToolDescriptorParser() {
    }

    /**
     * The outcome of parsing one descriptor.
     *
     * @param descriptorOrNull the validated descriptor, or null when {@code errors} is not empty
     * @param errors every problem found, in document order; empty when the descriptor is valid
     * @param rawJson the descriptor as parsed, with the original text (not the display copy), or null when the text was
     * not a JSON object; each call returns a fresh copy
     */
    public record ParseResult(ExternalToolDescriptor descriptorOrNull, List<String> errors, JsonObject rawJson) {

        public ParseResult {
            if (descriptorOrNull != null && !errors.isEmpty()) {
                throw new IllegalArgumentException("a descriptor cannot be returned together with errors");
            }
            errors = List.copyOf(errors);
            rawJson = rawJson == null ? null : copyJson(rawJson);
        }

        @Override
        public JsonObject rawJson() {
            return rawJson == null ? null : copyJson(rawJson);
        }

        /**
         * True when the descriptor is valid.
         */
        public boolean isValid() {
            return descriptorOrNull != null;
        }

        private static JsonObject copyJson(JsonObject json) {
            return JsonParser.parseString(json.toString()).getAsJsonObject();
        }
    }

    /**
     * Parses and validates a descriptor.
     *
     * @param json the descriptor text
     * @param folderName the name of the layer folder the descriptor came from; the descriptor's id must equal it
     *
     * @return the result, with every error found
     */
    public static ParseResult parse(String json, String folderName) {
        List<String> errors = new ArrayList<>();
        if (json == null) {
            errors.add("descriptor text is missing");
            return new ParseResult(null, errors, null);
        }
        JsonObject raw;
        List<String> duplicates = new ArrayList<>();
        try {
            JsonElement element = StrictJson.read(json, duplicates);
            if (!element.isJsonObject()) {
                errors.add("descriptor must be a JSON object");
                return new ParseResult(null, errors, null);
            }
            raw = element.getAsJsonObject();
        }
        catch (IOException e) {
            errors.add("descriptor is not valid JSON: " + e.getMessage());
            return new ParseResult(null, errors, null);
        }
        try {
            ExternalToolFingerprint.canonicalize(raw);
        }
        catch (IllegalArgumentException e) {
            errors.add("descriptor is not valid JSON: " + e.getMessage());
            return new ParseResult(null, errors, null);
        }
        errors.addAll(duplicates);

        rejectUnknown(raw, TOP_LEVEL_FIELDS, "descriptor", errors);
        checkVersion(raw, errors);
        String id = requiredString(raw, "id", "descriptor", errors);
        if (id != null) {
            checkId(id, folderName, errors);
        }
        String displayName = displayText(raw, "displayName", "descriptor", DISPLAY_NAME_MAX, errors);
        String description = displayText(raw, "description", "descriptor", PLUGIN_DESCRIPTION_MAX, errors);
        List<ExternalToolSpec> tools = parseTools(raw, errors);

        if (!errors.isEmpty()) {
            return new ParseResult(null, errors, raw);
        }
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(
                ExternalToolDescriptor.CONTRACT_VERSION, id, displayName, description, tools);
        return new ParseResult(descriptor, errors, raw);
    }

    private static void checkVersion(JsonObject root, List<String> errors) {
        JsonElement version = root.get("aicoderTools");
        if (version == null) {
            errors.add("descriptor is missing \"aicoderTools\"; it must be 1");
        }
        else if (!isNumber(version) || !"1".equals(version.getAsString())) {
            errors.add("\"aicoderTools\" must be the integer 1");
        }
    }

    private static void checkId(String id, String folderName, List<String> errors) {
        if (!ID_PATTERN.matcher(id).matches()) {
            errors.add("id \"" + id + "\" must match [a-z][a-z0-9]{0,9}");
        }
        for (String prefix : RESERVED_ID_PREFIXES) {
            if (id.startsWith(prefix)) {
                errors.add("id \"" + id + "\" uses the reserved prefix \"" + prefix + "\"");
            }
        }
        if (!id.equals(folderName)) {
            errors.add("id \"" + id + "\" must equal the folder name \"" + folderName + "\"");
        }
    }

    private static List<ExternalToolSpec> parseTools(JsonObject root, List<String> errors) {
        List<ExternalToolSpec> tools = new ArrayList<>();
        JsonElement element = root.get("tools");
        if (element == null) {
            errors.add("descriptor is missing \"tools\"");
            return tools;
        }
        if (!element.isJsonArray()) {
            errors.add("descriptor \"tools\" must be an array");
            return tools;
        }
        JsonArray array = element.getAsJsonArray();
        if (array.size() == 0) {
            errors.add("descriptor \"tools\" must contain at least one tool");
        }
        Set<String> toolNames = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            String where = "tools[" + i + "]";
            JsonElement item = array.get(i);
            if (!item.isJsonObject()) {
                errors.add(where + " must be an object");
                continue;
            }
            ExternalToolSpec spec = parseTool(item.getAsJsonObject(), where, toolNames, errors);
            if (spec != null) {
                tools.add(spec);
            }
        }
        return tools;
    }

    private static ExternalToolSpec parseTool(JsonObject tool, String where, Set<String> toolNames,
                                              List<String> errors) {
        int before = errors.size();
        rejectUnknown(tool, TOOL_FIELDS, where, errors);
        String name = requiredString(tool, "name", where, errors);
        if (name != null) {
            if (!TOOL_NAME_PATTERN.matcher(name).matches()) {
                errors.add(where + " name \"" + name + "\" must match [A-Z][A-Za-z0-9]{0,19}");
            }
            else if (!toolNames.add(name.toLowerCase(Locale.ROOT))) {
                errors.add(where + " name \"" + name
                        + "\" duplicates another tool name in this plugin (names are compared ignoring case)");
            }
        }
        String description = displayText(tool, "description", where, TOOL_DESCRIPTION_MAX, errors);
        ExternalToolKind kind = parseKind(tool, where, errors);
        List<ExternalParamSpec> parameters = parseParameters(tool, where, errors);
        if (errors.size() > before) {
            return null;
        }
        return new ExternalToolSpec(name, description, kind, parameters);
    }

    private static ExternalToolKind parseKind(JsonObject tool, String where, List<String> errors) {
        String text = requiredString(tool, "kind", where, errors);
        if (text == null) {
            return null;
        }
        ExternalToolKind kind = ExternalToolKind.fromJsonName(text);
        if (kind == null) {
            if ("exec".equals(text)) {
                errors.add(where + " kind \"exec\" is not allowed: external tools cannot run commands");
            }
            else {
                errors.add(where + " kind \"" + text + "\" is not allowed; kind must be \"read\", \"write\" or \"action\"");
            }
        }
        return kind;
    }

    private static List<ExternalParamSpec> parseParameters(JsonObject tool, String where, List<String> errors) {
        List<ExternalParamSpec> parameters = new ArrayList<>();
        JsonElement element = tool.get("parameters");
        if (element == null) {
            return parameters;
        }
        if (!element.isJsonArray()) {
            errors.add(where + " \"parameters\" must be an array");
            return parameters;
        }
        JsonArray array = element.getAsJsonArray();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            String paramWhere = where + " parameters[" + i + "]";
            JsonElement item = array.get(i);
            if (!item.isJsonObject()) {
                errors.add(paramWhere + " must be an object");
                continue;
            }
            ExternalParamSpec param = parseParameter(item.getAsJsonObject(), paramWhere, names, errors);
            if (param != null) {
                parameters.add(param);
            }
        }
        return parameters;
    }

    private static ExternalParamSpec parseParameter(JsonObject param, String where, Set<String> names,
                                                    List<String> errors) {
        int before = errors.size();
        rejectUnknown(param, PARAM_FIELDS, where, errors);
        String name = requiredString(param, "name", where, errors);
        if (name != null) {
            if (!PARAM_NAME_PATTERN.matcher(name).matches()) {
                errors.add(where + " name \"" + name + "\" must match [a-z][A-Za-z0-9]{0,31}");
            }
            else if (RESERVED_PARAM_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                errors.add(where + " name \"" + name + "\" is reserved: AI Coder adds sessionId and secretKey itself");
            }
            else if (!names.add(name)) {
                errors.add(where + " name \"" + name + "\" duplicates another parameter of this tool");
            }
        }
        ExternalParamType type = parseType(param, where, errors);
        boolean required = parseRequired(param, where, errors);
        String description = displayText(param, "description", where, PARAM_DESCRIPTION_MAX, errors);
        if (errors.size() > before) {
            return null;
        }
        return new ExternalParamSpec(name, type, required, description);
    }

    private static ExternalParamType parseType(JsonObject param, String where, List<String> errors) {
        String text = requiredString(param, "type", where, errors);
        if (text == null) {
            return null;
        }
        if ("object".equals(text)) {
            errors.add(where + " type \"object\" is not supported in v1; declare each value as its own named parameter");
            return null;
        }
        ExternalParamType type = ExternalParamType.fromJsonName(text);
        if (type == null) {
            errors.add(where + " type \"" + text + "\" is not a known parameter type");
        }
        return type;
    }

    private static boolean parseRequired(JsonObject param, String where, List<String> errors) {
        JsonElement element = param.get("required");
        if (element == null) {
            return false;
        }
        if (isBoolean(element)) {
            return element.getAsBoolean();
        }
        errors.add(where + " \"required\" must be true or false");
        return false;
    }

    /**
     * Reads a required display text. The result is the display copy: control characters are removed, and the length
     * limit is checked on that copy. The raw text is kept in {@link ParseResult#rawJson()}.
     */
    private static String displayText(JsonObject obj, String key, String where, int max, List<String> errors) {
        String raw = requiredString(obj, key, where, errors);
        if (raw == null) {
            return null;
        }
        String shown = displayCopy(raw);
        if (shown.isBlank()) {
            errors.add(where + " \"" + key + "\" is required and must not be blank");
            return null;
        }
        int length = shown.codePointCount(0, shown.length());
        if (length > max) {
            errors.add(where + " \"" + key + "\" is " + length + " characters; the limit is " + max);
            return null;
        }
        return shown;
    }

    /**
     * Removes control characters (Unicode category Cc), since tool descriptions are shown to the model.
     */
    static String displayCopy(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints()
                .filter(cp -> Character.getType(cp) != Character.CONTROL)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    private static String requiredString(JsonObject obj, String key, String where, List<String> errors) {
        JsonElement value = obj.get(key);
        if (value == null) {
            errors.add(where + " is missing \"" + key + "\"");
            return null;
        }
        if (!isString(value)) {
            errors.add(where + " \"" + key + "\" must be a string");
            return null;
        }
        return value.getAsString();
    }

    private static void rejectUnknown(JsonObject obj, Set<String> allowed, String where, List<String> errors) {
        for (String key : obj.keySet()) {
            if (!allowed.contains(key)) {
                errors.add(where + " has unknown field \"" + key + "\"");
            }
        }
    }

    private static boolean isString(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }

    private static boolean isNumber(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
    }

    private static boolean isBoolean(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean();
    }
}
