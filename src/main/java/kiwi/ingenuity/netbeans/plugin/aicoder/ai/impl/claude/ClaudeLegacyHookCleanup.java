package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.prefs.Preferences;
import org.openide.awt.StatusDisplayer;
import org.openide.util.NbPreferences;

/**
 * Removes obsolete permission hooks without changing unrelated settings.
 */
public final class ClaudeLegacyHookCleanup {

    private static final Logger LOG = Logger.getLogger(ClaudeLegacyHookCleanup.class.getName());
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final String DONE = "legacyClaudeHookRemoved";
    private static final String WARNED = "legacyClaudeHookWarned";

    private ClaudeLegacyHookCleanup() {
    }

    public static void runOnce() {
        runOnce(settingsPath(), NbPreferences.forModule(ClaudeLegacyHookCleanup.class),
                text -> StatusDisplayer.getDefault().setStatusText(text));
    }

    static void runOnce(Path path, Preferences prefs, Consumer<String> status) {
        if (!prefs.getBoolean(DONE, false) && runCleanup(path, prefs, status)) {
            prefs.putBoolean(DONE, true);
        }
    }

    public static void onUninstall() {
        runCleanup(settingsPath(), NbPreferences.forModule(ClaudeLegacyHookCleanup.class),
                   text -> StatusDisplayer.getDefault().setStatusText(text));
    }

    private static Path settingsPath() {
        return Path.of(System.getProperty("user.home"), ".claude", "settings.json");
    }

    private static boolean runCleanup(Path path, Preferences prefs, Consumer<String> status) {
        try {
            if (removeLegacyHooks(path)) {
                status.accept("Removed the old AI Coder hook from ~/.claude/settings.json (backup saved)");
            }
            return true;
        }
        catch (IOException | RuntimeException ex) {
            if (!prefs.getBoolean(WARNED, false)) {
                LOG.log(Level.INFO, "Could not clean the old Claude hook; settings were left unchanged", ex);
                status.accept("Could not clean the old AI Coder Claude hook; check settings.json.");
                prefs.putBoolean(WARNED, true);
            }
            return false;
        }
    }

    static boolean removeLegacyHooks(Path path) throws IOException {
        if (!Files.exists(path)) {
            return false;
        }
        path = path.toRealPath();
        byte[] original = Files.readAllBytes(path);
        JsonElement parsed;
        try (JsonReader reader = new JsonReader(new StringReader(new String(original, StandardCharsets.UTF_8)))) {
            reader.setStrictness(Strictness.STRICT);
            validateValue(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Claude settings contain extra JSON data");
            }
            parsed = JsonParser.parseString(new String(original, StandardCharsets.UTF_8));
        }
        catch (RuntimeException ex) {
            throw new IOException("Claude settings are not valid JSON", ex);
        }
        if (!parsed.isJsonObject()) {
            throw new IOException("Claude settings must be a JSON object");
        }
        JsonObject root = parsed.getAsJsonObject();
        if (!root.has("hooks") || !root.get("hooks").isJsonObject()) {
            return false;
        }
        JsonObject hooks = root.getAsJsonObject("hooks");
        if (!hooks.has("PreToolUse") || !hooks.get("PreToolUse").isJsonArray()) {
            return false;
        }
        JsonArray existing = hooks.getAsJsonArray("PreToolUse");
        JsonArray kept = new JsonArray();
        boolean removed = false;
        for (JsonElement entry : existing) {
            if (isLegacyEntry(entry)) {
                removed = true;
            }
            else {
                kept.add(entry);
            }
        }
        if (!removed) {
            return false;
        }
        hooks.add("PreToolUse", kept);
        Path backup = path.resolveSibling("settings.json.aicoder-bak");
        if (!Files.exists(backup)) {
            Files.write(backup, original, StandardOpenOption.CREATE_NEW);
        }
        else if (!Arrays.equals(original, Files.readAllBytes(backup))) {
            String prefix = "settings.json.aicoder-bak." + System.currentTimeMillis();
            int suffix = 0;
            while (true) {
                Path alternate = path.resolveSibling(prefix + (suffix == 0 ? "" : "-" + suffix));
                try {
                    Files.write(alternate, original, StandardOpenOption.CREATE_NEW);
                    break;
                }
                catch (FileAlreadyExistsException ex) {
                    suffix++;
                }
            }
        }
        Path temp = Files.createTempFile(path.getParent(), ".aicoder-settings-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(root), StandardCharsets.UTF_8);
            if (Files.getFileAttributeView(path, PosixFileAttributeView.class) != null
                    && Files.getFileAttributeView(temp, PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(path));
            }
            if (!Arrays.equals(original, Files.readAllBytes(path))) {
                throw new IOException("Claude settings changed during cleanup");
            }
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        finally {
            Files.deleteIfExists(temp);
        }
        return true;
    }

    private static void validateValue(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                Set<String> names = new HashSet<>();
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!names.add(reader.nextName())) {
                        throw new IOException("Claude settings contain duplicate keys");
                    }
                    validateValue(reader);
                }
                reader.endObject();
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                while (reader.hasNext()) {
                    validateValue(reader);
                }
                reader.endArray();
            }
            default ->
                reader.skipValue();
        }
    }

    private static boolean isLegacyEntry(JsonElement element) {
        if (!element.isJsonObject()) {
            return false;
        }
        JsonObject entry = element.getAsJsonObject();
        if (entry.size() != 2 || !entry.has("matcher") || !entry.get("matcher").isJsonPrimitive()
                || !entry.get("matcher").getAsJsonPrimitive().isString()
                || !"*".equals(entry.get("matcher").getAsString())
                || !entry.has("hooks") || !entry.get("hooks").isJsonArray()) {
            return false;
        }
        JsonArray hooks = entry.getAsJsonArray("hooks");
        if (hooks.size() != 1 || !hooks.get(0).isJsonObject()) {
            return false;
        }
        JsonObject hook = hooks.get(0).getAsJsonObject();
        return hook.size() == 2 && hook.has("type") && hook.get("type").isJsonPrimitive()
                && hook.get("type").getAsJsonPrimitive().isString() && "http".equals(hook.get("type").getAsString())
                && hook.has("url") && hook.get("url").isJsonPrimitive()
                && hook.get("url").getAsJsonPrimitive().isString()
                && hook.get("url").getAsString().matches("http://(?:127\\.0\\.0\\.1|\\[::1\\]):[0-9]+/");
    }
}
