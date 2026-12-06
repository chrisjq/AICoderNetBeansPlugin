package kiwi.ingenuity.aicoder.sample.mcptools;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Copyable, JDK-only implementation of the AI Coder external tool envelope.
 */
public abstract class AiCoderTools implements Function<String, String> {

    @Override
    public final String apply(String json) {
        try {
            return call(ToolRequest.parse(json)).json();
        }
        catch (Exception ex) {
            return ToolResponse.error(ex.getMessage() == null ? ex.toString() : ex.getMessage()).json();
        }
    }

    protected abstract ToolResponse call(ToolRequest request) throws Exception;
}

/**
 * Provides typed access to a request without coupling a module to AI Coder.
 */
final class ToolRequest {

    private final Map<String, Object> root;
    private final Map<String, Object> arguments;

    private ToolRequest(Map<String, Object> root) {
        this.root = root;
        this.arguments = object(root.get("arguments"));
    }

    static ToolRequest parse(String json) {
        Map<String, Object> root = object(Json.read(json));
        if (!(root.get("aicoderTools") instanceof BigDecimal version)
                || version.compareTo(BigDecimal.ONE) != 0) {
            throw new IllegalArgumentException("Unsupported aicoderTools version");
        }
        if (!(root.get("tool") instanceof String)) {
            throw new IllegalArgumentException("Missing tool");
        }
        return new ToolRequest(root);
    }

    String tool() {
        return (String) root.get("tool");
    }

    String string(String name) {
        Object value = arguments.get(name);
        if (!(value instanceof String result)) {
            throw new IllegalArgumentException("Expected string argument: " + name);
        }
        return result;
    }

    Path path(String name) {
        return Path.of(string(name));
    }

    long integer(String name) {
        return number(name).longValueExact();
    }

    BigDecimal number(String name) {
        Object value = arguments.get(name);
        if (!(value instanceof BigDecimal result)) {
            throw new IllegalArgumentException("Expected number argument: " + name);
        }
        return result;
    }

    boolean bool(String name) {
        Object value = arguments.get(name);
        if (!(value instanceof Boolean result)) {
            throw new IllegalArgumentException("Expected boolean argument: " + name);
        }
        return result;
    }

    List<?> array(String name) {
        Object value = arguments.get(name);
        if (!(value instanceof List<?> result)) {
            throw new IllegalArgumentException("Expected array argument: " + name);
        }
        return result;
    }

    List<String> projectRoots() {
        Object value = root.get("projectRoots");
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("Expected projectRoots array");
        }
        List<String> roots = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException("Expected project root string");
            }
            roots.add(text);
        }
        return List.copyOf(roots);
    }

    Map<String, Object> ext() {
        return object(root.get("ext"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Expected JSON object");
        }
        return (Map<String, Object>) value;
    }
}

/**
 * Creates the permitted text, error, edit and create responses.
 */
final class ToolResponse {

    private final Map<String, Object> value;

    private ToolResponse(Map<String, Object> value) {
        this.value = value;
    }

    static ToolResponse text(String text) {
        return new ToolResponse(Map.of("text", text));
    }

    static ToolResponse error(String error) {
        return new ToolResponse(Map.of("error", error));
    }

    static Map<String, Object> edit(Path path, String oldString, String newString, boolean replaceAll) {
        return Map.of("filePath", path.toString(), "oldString", oldString,
                      "newString", newString, "replaceAll", replaceAll);
    }

    @SafeVarargs
    static ToolResponse edits(Map<String, Object>... edits) {
        return new ToolResponse(Map.of("proposal", Map.of("edits", List.of(edits))));
    }

    static ToolResponse create(Path path, String content) {
        return new ToolResponse(Map.of("proposal", Map.of("create",
                                                          Map.of("filePath", path.toString(), "content", content))));
    }

    String json() {
        return Json.write(value);
    }
}

/**
 * Strict JSON reader and writer for the small set of envelope value types.
 */
final class Json {

    private final String input;
    private int index;

    private Json(String input) {
        this.input = input;
    }

    static Object read(String input) {
        Json parser = new Json(input);
        Object value = parser.value();
        parser.space();
        if (parser.index != input.length()) {
            throw new IllegalArgumentException("Trailing JSON content");
        }
        return value;
    }

    private Object value() {
        space();
        if (index >= input.length()) {
            throw new IllegalArgumentException("Unexpected end of JSON");
        }
        char ch = input.charAt(index);
        if (ch == '{') {
            return object();
        }
        if (ch == '[') {
            return array();
        }
        if (ch == '"') {
            return string();
        }
        if (input.startsWith("true", index)) {
            index += 4;
            return Boolean.TRUE;
        }
        if (input.startsWith("false", index)) {
            index += 5;
            return Boolean.FALSE;
        }
        if (input.startsWith("null", index)) {
            index += 4;
            return null;
        }
        int start = index;
        while (index < input.length() && "-+0123456789.eE".indexOf(input.charAt(index)) >= 0) {
            index++;
        }
        String number = input.substring(start, index);
        if (!number.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
            throw new IllegalArgumentException("Invalid JSON number");
        }
        return new BigDecimal(number);
    }

    private Map<String, Object> object() {
        index++;
        Map<String, Object> map = new LinkedHashMap<>();
        space();
        if (take('}')) {
            return map;
        }
        do {
            space();
            if (index >= input.length() || input.charAt(index) != '"') {
                throw new IllegalArgumentException("Expected object key");
            }
            String key = string();
            space();
            expect(':');
            Object value = value();
            if (map.containsKey(key)) {
                throw new IllegalArgumentException("Duplicate object key");
            }
            map.put(key, value);
            space();
            if (take('}')) {
                return map;
            }
            expect(',');
        }
        while (true);
    }

    private List<Object> array() {
        index++;
        List<Object> values = new ArrayList<>();
        space();
        if (take(']')) {
            return values;
        }
        do {
            values.add(value());
            space();
            if (take(']')) {
                return values;
            }
            expect(',');
        }
        while (true);
    }

    private String string() {
        expect('"');
        StringBuilder result = new StringBuilder();
        while (index < input.length()) {
            char ch = input.charAt(index++);
            if (ch == '"') {
                return result.toString();
            }
            if (ch < 32) {
                throw new IllegalArgumentException("Control character in string");
            }
            if (ch != '\\') {
                result.append(ch);
                continue;
            }
            if (index == input.length()) {
                break;
            }
            char escaped = input.charAt(index++);
            switch (escaped) {
                case '"', '\\', '/' ->
                    result.append(escaped);
                case 'b' ->
                    result.append((char) 8);
                case 'f' ->
                    result.append((char) 12);
                case 'n' ->
                    result.append('\n');
                case 'r' ->
                    result.append('\r');
                case 't' ->
                    result.append('\t');
                case 'u' -> {
                    if (index + 4 > input.length()) {
                        throw new IllegalArgumentException("Incomplete JSON escape");
                    }
                    for (int digit = index; digit < index + 4; digit++) {
                        char hex = input.charAt(digit);
                        if (!((hex >= '0' && hex <= '9') || (hex >= 'a' && hex <= 'f')
                                || (hex >= 'A' && hex <= 'F'))) {
                            throw new IllegalArgumentException("Invalid JSON escape");
                        }
                    }
                    try {
                        result.append((char) Integer.parseInt(input.substring(index, index + 4), 16));
                    }
                    catch (NumberFormatException ex) {
                        throw new IllegalArgumentException("Invalid JSON escape", ex);
                    }
                    index += 4;
                }
                default ->
                    throw new IllegalArgumentException("Invalid JSON escape");
            }
        }
        throw new IllegalArgumentException("Unterminated JSON string");
    }

    private void space() {
        while (index < input.length() && " \t\r\n".indexOf(input.charAt(index)) >= 0) {
            index++;
        }
    }

    private boolean take(char ch) {
        if (index < input.length() && input.charAt(index) == ch) {
            index++;
            return true;
        }
        return false;
    }

    private void expect(char ch) {
        if (!take(ch)) {
            throw new IllegalArgumentException("Expected " + ch);
        }
    }

    static String write(Object value) {
        StringBuilder result = new StringBuilder();
        append(result, value);
        return result.toString();
    }

    private static void append(StringBuilder result, Object value) {
        if (value == null) {
            result.append("null");
        }
        else if (value instanceof String text) {
            result.append('"');
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                switch (ch) {
                    case '"' ->
                        result.append("\\\"");
                    case '\\' ->
                        result.append("\\\\");
                    case '\n' ->
                        result.append("\\n");
                    case '\r' ->
                        result.append("\\r");
                    case '\t' ->
                        result.append("\\t");
                    default -> {
                        if (ch < 32) {
                            result.append('\\').append('u').append(String.format("%04x", (int) ch));
                        }
                        else {
                            result.append(ch);
                        }
                    }
                }
            }
            result.append('"');
        }
        else if (value instanceof Boolean || value instanceof BigDecimal
                || value instanceof Integer || value instanceof Long) {
            result.append(value);
        }
        else if (value instanceof List<?> list) {
            result.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    result.append(',');
                }
                append(result, list.get(i));
            }
            result.append(']');
        }
        else if (value instanceof Map<?, ?> map) {
            result.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object key must be a string");
                }
                if (!first) {
                    result.append(',');
                }
                first = false;
                append(result, key);
                result.append(':');
                append(result, entry.getValue());
            }
            result.append('}');
        }
        else {
            throw new IllegalArgumentException("Unsupported JSON value");
        }
    }
}
