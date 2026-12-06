package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Strict JSON reader for descriptors.
 *
 * <p>
 * Gson's own parse entry points ({@code JsonParser.parseReader}) switch a reader to lenient mode, so this class walks
 * the tokens itself with {@link Strictness#STRICT}. That refuses single quotes, unquoted names, comments and trailing
 * commas. It also reports every duplicate key, at any depth, and refuses content after the root value.
 */
final class StrictJson {

    private StrictJson() {
    }

    /**
     * Reads one JSON document.
     *
     * @param text the document
     * @param duplicates receives one message for each duplicate key, naming the key and the object that holds it. The
     * last value of a duplicated key is kept in the result, so the caller must treat any duplicate as an error.
     *
     * @return the root value
     *
     * @throws IOException if the text is not strict JSON, including any content after the root value
     */
    static JsonElement read(String text, List<String> duplicates) throws IOException {
        JsonReader reader = new JsonReader(new StringReader(text));
        reader.setStrictness(Strictness.STRICT);
        JsonElement root = readValue(reader, "descriptor", duplicates);
        if (reader.peek() != JsonToken.END_DOCUMENT) {
            throw new IOException("unexpected content after the end of the descriptor");
        }
        return root;
    }

    private static JsonElement readValue(JsonReader reader, String path, List<String> duplicates) throws IOException {
        JsonToken token = reader.peek();
        switch (token) {
            case BEGIN_OBJECT:
                return readObject(reader, path, duplicates);
            case BEGIN_ARRAY:
                return readArray(reader, path, duplicates);
            case STRING:
                return new JsonPrimitive(reader.nextString());
            case NUMBER:
                return new JsonPrimitive(number(reader.nextString()));
            case BOOLEAN:
                return new JsonPrimitive(reader.nextBoolean());
            case NULL:
                reader.nextNull();
                return JsonNull.INSTANCE;
            default:
                throw new IOException("unexpected " + token + " at " + path);
        }
    }

    private static JsonObject readObject(JsonReader reader, String path, List<String> duplicates) throws IOException {
        JsonObject object = new JsonObject();
        Set<String> names = new HashSet<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (!names.add(name)) {
                duplicates.add("duplicate key \"" + name + "\" in " + path);
            }
            object.add(name, readValue(reader, path + "." + name, duplicates));
        }
        reader.endObject();
        return object;
    }

    private static JsonArray readArray(JsonReader reader, String path, List<String> duplicates) throws IOException {
        JsonArray array = new JsonArray();
        reader.beginArray();
        int index = 0;
        while (reader.hasNext()) {
            array.add(readValue(reader, path + "[" + index + "]", duplicates));
            index++;
        }
        reader.endArray();
        return array;
    }

    private static BigDecimal number(String literal) throws IOException {
        try {
            return new BigDecimal(literal);
        }
        catch (NumberFormatException e) {
            throw new IOException("invalid number " + literal, e);
        }
    }
}
