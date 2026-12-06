package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Canonical JSON and module fingerprints for external tool approvals.
 *
 * <p>
 * The canonical form is RFC 8785 (JCS): object keys sorted by UTF-16 code units, strings escaped with only the JCS
 * escapes, numbers in ES6 shortest form, and no whitespace.
 *
 * <h2>Module fingerprint layout (fp1)</h2>
 * <p>
 * {@link #moduleFingerprint} is the SHA-256 (lowercase hex) of these lines, joined with a single newline and with no
 * trailing newline, encoded as UTF-8:
 * <ol>
 * <li>{@code fp1}, the layout version;</li>
 * <li>the owning module's code name base;</li>
 * <li>the module's specification version, or an empty line if it has none;</li>
 * <li>the module's implementation version, or an empty line if it has none;</li>
 * <li>the SHA-256 of the handler's jar in lowercase hex, or an empty line if it is not known;</li>
 * <li>one canonical JSON line per registration, sorted by the registration's {@code id} and then by its canonical
 * text.</li>
 * </ol>
 * <p>
 * <b>This layout must never change.</b> Any change alters every stored approval, so every plugin would have to be
 * approved again. A new layout gets a new {@code LAYOUT_VERSION}, and the old one is kept for existing approvals.
 */
public final class ExternalToolFingerprint {

    /**
     * The first line of every module fingerprint. The layout is described in the class documentation.
     */
    public static final String LAYOUT_VERSION = "fp1";

    private static final char BACKSLASH = '\\';
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private ExternalToolFingerprint() {
    }

    /**
     * Returns the RFC 8785 canonical text of a JSON value.
     *
     * @param element the value; null is treated as JSON null
     *
     * @return the canonical text, with no whitespace
     *
     * @throws IllegalArgumentException if a number is not finite
     */
    public static String canonicalize(JsonElement element) {
        StringBuilder out = new StringBuilder();
        appendCanonical(out, element);
        return out.toString();
    }

    /**
     * Returns the fingerprint of a module and all of its registrations, in the fp1 layout.
     *
     * @param codeNameBase the owning module's code name base
     * @param specVersion the module's specification version, or null or empty when it has none
     * @param implVersion the module's implementation version, or null or empty when it has none
     * @param jarSha256OrEmpty the handler jar's SHA-256 in lowercase hex, or empty when not known
     * @param rawDescriptors the registrations as parsed, before any sanitising; each must have a string {@code id}
     *
     * @return the fingerprint as lowercase hex
     *
     * @throws IllegalArgumentException if a fixed field contains a line break or a registration has no id
     */
    public static String moduleFingerprint(String codeNameBase, String specVersion, String implVersion,
                                           String jarSha256OrEmpty, List<JsonObject> rawDescriptors) {
        List<String> lines = new ArrayList<>();
        lines.add(LAYOUT_VERSION);
        lines.add(fixedLine(codeNameBase, "codeNameBase"));
        lines.add(fixedLine(specVersion == null ? "" : specVersion, "specVersion"));
        lines.add(fixedLine(implVersion == null ? "" : implVersion, "implVersion"));
        lines.add(fixedLine(jarSha256OrEmpty == null ? "" : jarSha256OrEmpty, "jarSha256"));
        List<Registration> registrations = new ArrayList<>();
        for (JsonObject descriptor : rawDescriptors) {
            registrations.add(new Registration(idOf(descriptor), canonicalize(descriptor)));
        }
        registrations.sort(Comparator.comparing(Registration::id).thenComparing(Registration::json));
        for (Registration registration : registrations) {
            lines.add(registration.json());
        }
        return sha256Hex(String.join("\n", lines));
    }

    private record Registration(String id, String json) {

    }

    private static String fixedLine(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException(field + " must not contain a line break");
        }
        return value;
    }

    private static String idOf(JsonObject descriptor) {
        JsonElement id = descriptor.get("id");
        if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("registration has no string id");
        }
        return id.getAsString();
    }

    private static void appendCanonical(StringBuilder out, JsonElement element) {
        if (element == null || element.isJsonNull()) {
            out.append("null");
        }
        else if (element.isJsonObject()) {
            TreeMap<String, JsonElement> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                sorted.put(entry.getKey(), entry.getValue());
            }
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, JsonElement> entry : sorted.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                appendString(out, entry.getKey());
                out.append(':');
                appendCanonical(out, entry.getValue());
            }
            out.append('}');
        }
        else if (element.isJsonArray()) {
            JsonArray array = element.getAsJsonArray();
            out.append('[');
            for (int i = 0; i < array.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                appendCanonical(out, array.get(i));
            }
            out.append(']');
        }
        else {
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            if (primitive.isBoolean()) {
                out.append(primitive.getAsBoolean());
            }
            else if (primitive.isString()) {
                appendString(out, primitive.getAsString());
            }
            else {
                out.append(numberText(primitive.getAsDouble()));
            }
        }
    }

    /**
     * Writes a JCS string. Quote, backslash and the short control escapes use their two-character forms. Other control
     * characters below 0x20 use a six-character lowercase hex escape. Everything else is written as it is.
     */
    private static void appendString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.append(BACKSLASH).append('"');
                    break;
                case BACKSLASH:
                    out.append(BACKSLASH).append(BACKSLASH);
                    break;
                case '\b':
                    out.append(BACKSLASH).append('b');
                    break;
                case '\t':
                    out.append(BACKSLASH).append('t');
                    break;
                case '\n':
                    out.append(BACKSLASH).append('n');
                    break;
                case '\f':
                    out.append(BACKSLASH).append('f');
                    break;
                case '\r':
                    out.append(BACKSLASH).append('r');
                    break;
                default:
                    if (c < 0x20) {
                        out.append(BACKSLASH).append('u').append('0').append('0')
                                .append(HEX[c >> 4]).append(HEX[c & 0xF]);
                    }
                    else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
    }

    /**
     * Formats a double as an ES6 Number. The digits are the shortest ones that read back to the same double, found by
     * rounding the exact value to 1 to 17 significant digits. This does not depend on the JDK's own
     * {@code Double.toString} algorithm.
     */
    static String numberText(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException("number is not finite");
        }
        if (value == 0.0) {
            return "0";
        }
        BigDecimal exact = new BigDecimal(value);
        BigDecimal shortest = exact;
        for (int precision = 1; precision <= 17; precision++) {
            BigDecimal candidate = exact.round(new MathContext(precision, RoundingMode.HALF_EVEN));
            if (candidate.doubleValue() == value) {
                shortest = candidate;
                break;
            }
        }
        BigDecimal stripped = shortest.stripTrailingZeros();
        String digits = stripped.unscaledValue().abs().toString();
        int k = digits.length();
        int n = k - stripped.scale();
        return (value < 0 ? "-" : "") + layout(digits, k, n);
    }

    /**
     * Lays out digits with decimal exponent n, following ES6 Number::toString.
     */
    private static String layout(String digits, int k, int n) {
        if (k <= n && n <= 21) {
            return digits + "0".repeat(n - k);
        }
        if (0 < n && n <= 21) {
            return digits.substring(0, n) + "." + digits.substring(n);
        }
        if (-6 < n && n <= 0) {
            return "0." + "0".repeat(-n) + digits;
        }
        int exponent = n - 1;
        String exponentText = (exponent < 0 ? "-" : "+") + Math.abs(exponent);
        if (k == 1) {
            return digits + "e" + exponentText;
        }
        return digits.charAt(0) + "." + digits.substring(1) + "e" + exponentText;
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
            }
            return hex.toString();
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
