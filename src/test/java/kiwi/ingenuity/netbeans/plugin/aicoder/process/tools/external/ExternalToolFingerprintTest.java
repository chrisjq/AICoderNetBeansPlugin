package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

class ExternalToolFingerprintTest {

    private static final String BS = String.valueOf((char) 92);

    @Test
    void sortsKeysRecursivelyAndDropsWhitespace() {
        assertEquals("{\"a\":{\"c\":[true,null,\"x\"],\"d\":2},\"b\":1}",
                     canonical("{ \"b\": 1, \"a\": { \"d\": 2, \"c\": [true, null, \"x\"] } }"));
    }

    @Test
    void sortsKeysByUtf16CodeUnitsNotCodePoints() {
        // U+1F600 is the surrogate pair D83D DE00. U+FF61 is a single unit above D83D, so UTF-16 order puts the
        // emoji first, even though its code point is higher.
        String emoji = "" + (char) 0xD83D + (char) 0xDE00;
        String highBmp = "" + (char) 0xFF61;
        JsonObject object = new JsonObject();
        object.addProperty(highBmp, 1);
        object.addProperty(emoji, 2);

        assertEquals("{\"" + emoji + "\":2,\"" + highBmp + "\":1}", ExternalToolFingerprint.canonicalize(object));
    }

    @Test
    void escapesOnlyTheJcsCharacters() {
        String input = "\"" + BS + (char) 8 + (char) 9 + (char) 10 + (char) 12 + (char) 13 + (char) 1 + (char) 31
                + "/" + (char) 0xE9 + (char) 0x7F;

        String expected = "\"" + BS + "\"" + BS + BS
                + BS + "b" + BS + "t" + BS + "n" + BS + "f" + BS + "r"
                + BS + "u0001" + BS + "u001f"
                + "/" + (char) 0xE9 + (char) 0x7F + "\"";

        assertEquals(expected, ExternalToolFingerprint.canonicalize(new JsonPrimitive(input)));
    }

    @Test
    void numbersUseEs6ShortestForm() {
        assertEquals("1", canonical("1"));
        assertEquals("1", canonical("1.0"));
        assertEquals("0", canonical("-0"));
        assertEquals("0.1", canonical("0.1"));
        assertEquals("1.5", canonical("1.50"));
        assertEquals("1e+21", canonical("1e21"));
        assertEquals("1" + "0".repeat(20), canonical("1e20"));
        assertEquals("0.000001", canonical("0.000001"));
        assertEquals("1e-7", canonical("1e-7"));
        assertEquals("-1.5e+300", canonical("-1.5e300"));
    }

    @Test
    void nonFiniteNumbersAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> canonical("1e400"));
    }

    @Test
    void identicalDescriptorsWithDifferentFormattingHaveTheSameFingerprint() throws Exception {
        String first = fingerprint(List.of(object("{\"id\":\"notes\",\"aicoderTools\":1}")));
        String second = fingerprint(List.of(object("{ \"aicoderTools\" : 1.0 , \"id\" : \"notes\" }")));

        assertEquals(first, second);
    }

    @Test
    void registrationOrderDoesNotChangeTheFingerprint() throws Exception {
        JsonObject notes = object("{\"aicoderTools\":1,\"id\":\"notes\"}");
        JsonObject agenda = object("{\"aicoderTools\":1,\"id\":\"agenda\"}");

        assertEquals(fingerprint(List.of(notes, agenda)), fingerprint(List.of(agenda, notes)));
    }

    @Test
    void anyChangeToAnInputChangesTheFingerprint() throws Exception {
        JsonObject base = object("{\"aicoderTools\":1,\"id\":\"notes\",\"description\":\"Read.\"}");
        String baseline = fingerprint(List.of(base));

        assertNotEquals(baseline, ExternalToolFingerprint.moduleFingerprint("kiwi.example.other", "1.0", "1.0.0", "",
                                                                            List.of(base)));
        assertNotEquals(baseline, ExternalToolFingerprint.moduleFingerprint("kiwi.example.notes", "1.1", "1.0.0", "",
                                                                            List.of(base)));
        assertNotEquals(baseline, ExternalToolFingerprint.moduleFingerprint("kiwi.example.notes", "1.0", "1.0.1", "",
                                                                            List.of(base)));
        assertNotEquals(baseline, ExternalToolFingerprint.moduleFingerprint("kiwi.example.notes", "1.0", "1.0.0",
                                                                            "0123456789abcdef", List.of(base)));
        assertNotEquals(baseline, fingerprint(List.of(object(
                        "{\"aicoderTools\":1,\"id\":\"notes\",\"description\":\"Read and write.\"}"))));
        assertNotEquals(baseline, fingerprint(List.of(base, object("{\"aicoderTools\":1,\"id\":\"agenda\"}"))));
    }

    /**
     * Frozen fixture: the expected value is the SHA-256 of the fp1 layout written out literally. Never change this test
     * after release. A change means the layout changed, and every stored approval would be reset.
     */
    @Test
    void singleRegistrationFixtureLayoutIsFrozen() throws Exception {
        String layout = "fp1\nkiwi.example.notes\n1.0\n1.0.0\n\n{\"aicoderTools\":1,\"id\":\"notes\"}";

        String actual = ExternalToolFingerprint.moduleFingerprint("kiwi.example.notes", "1.0", "1.0.0", "",
                                                                  List.of(object("{\"id\":\"notes\",\"aicoderTools\":1}")));

        assertEquals(sha256Hex(layout), actual);
        assertEquals("5048c4cf6bc0d692f7d19d125d8fde82de1ce1d5e6564c3ef161d519ef4a65b5", actual);
    }

    /**
     * Frozen fixture with two registrations and a jar hash. The registration with id {@code agenda} must sort first.
     * Never change this test after release.
     */
    @Test
    void twoRegistrationFixtureLayoutIsFrozen() throws Exception {
        String layout = "fp1\nkiwi.example.tools\n1.0\n1.0.0\n0123456789abcdef\n"
                + "{\"aicoderTools\":1,\"id\":\"agenda\"}\n"
                + "{\"aicoderTools\":1,\"id\":\"notes\"}";

        String actual = ExternalToolFingerprint.moduleFingerprint("kiwi.example.tools", "1.0", "1.0.0",
                                                                  "0123456789abcdef", List.of(object("{\"aicoderTools\":1,\"id\":\"notes\"}"),
                                                                                              object("{\"aicoderTools\":1,\"id\":\"agenda\"}")));

        assertEquals(sha256Hex(layout), actual);
        assertEquals("8b5b49020dc316b85e9d2504bdeff3e28c9e07465a5865cbc9fd11ee6654290d", actual);
    }

    @Test
    void lineBreaksInFixedFieldsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ExternalToolFingerprint.moduleFingerprint(
                     "kiwi.example\nnotes", "1.0", "1.0.0", "", List.of()));
    }

    @Test
    void registrationWithoutAnIdIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ExternalToolFingerprint.moduleFingerprint(
                     "kiwi.example.notes", "1.0", "1.0.0", "", List.of(object("{\"aicoderTools\":1}"))));
    }

    private static String fingerprint(List<JsonObject> registrations) {
        return ExternalToolFingerprint.moduleFingerprint("kiwi.example.notes", "1.0", "1.0.0", "", registrations);
    }

    private static String canonical(String json) {
        return ExternalToolFingerprint.canonicalize(JsonParser.parseString(json));
    }

    private static JsonObject object(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String sha256Hex(String text) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        return hex.toString();
    }
}
