package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;

/**
 * Immutable per-session selection of disabled, switchable MCP tool groups.
 */
public final class McpToolConfig {

    /**
     * All groups on, no external tools.
     */
    public static final McpToolConfig ALL_ENABLED = new McpToolConfig(Set.of(), Set.of());

    private static final String DISABLED_GROUPS_KEY = "disabledGroups";
    private static final String KNOWN_GROUPS_KEY = "knownGroups";
    private static final String EXTERNAL_TOOLS_KEY = "externalTools";
    private static final int MAX_EXTERNAL_TOOLS = 500;

    /**
     * The groups added after configs were first stored, when only {@code disabledGroups} was written. A stored config
     * without a {@code knownGroups} list is taken to know every group except these. Add a group here only if configs
     * written before it existed must treat it as new; a group added from now on is covered by {@code knownGroups}.
     */
    private static final Set<McpToolGroupEnum> GROUPS_ADDED_AFTER_KNOWN_GROUPS_LIST = Set.of(McpToolGroupEnum.FILE_BINARY);

    private final Set<McpToolGroupEnum> disabledGroups;
    private final Set<ExternalToolKey> enabledExternalTools;

    private McpToolConfig(Collection<McpToolGroupEnum> disabledGroups, Collection<ExternalToolKey> externalTools) {
        EnumSet<McpToolGroupEnum> copy = EnumSet.noneOf(McpToolGroupEnum.class);
        for (McpToolGroupEnum group : disabledGroups) {
            if (group != null && group.switchable()) {
                copy.add(group);
            }
        }
        this.disabledGroups = Collections.unmodifiableSet(copy);
        this.enabledExternalTools = Set.copyOf(externalTools);
    }

    /**
     * Creates a configuration without any external tools enabled.
     */
    public static McpToolConfig withDisabled(Collection<McpToolGroupEnum> groups) {
        return new McpToolConfig(groups, Set.of());
    }

    public static McpToolConfig of(Collection<McpToolGroupEnum> groups, Collection<ExternalToolKey> externalTools) {
        return new McpToolConfig(groups, externalTools);
    }

    public Set<ExternalToolKey> enabledExternalTools() {
        return enabledExternalTools;
    }

    public McpToolConfig withExternalTool(ExternalToolKey key, boolean on) {
        Objects.requireNonNull(key);
        Set<ExternalToolKey> changed = new LinkedHashSet<>(enabledExternalTools);
        changed.removeIf(existing -> existing.module().equals(key.module()) && existing.wireName().equals(key.wireName()));
        if (on) {
            changed.add(key);
        }
        return new McpToolConfig(disabledGroups, changed);
    }

    public boolean isDisabled(McpToolGroupEnum group) {
        return disabledGroups.contains(group);
    }

    public Set<McpToolGroupEnum> disabledGroups() {
        return disabledGroups;
    }

    public McpToolConfig with(McpToolGroupEnum group, boolean disabled) {
        EnumSet<McpToolGroupEnum> changed = disabledGroups.isEmpty()
                                            ? EnumSet.noneOf(McpToolGroupEnum.class) : EnumSet.copyOf(disabledGroups);
        if (group != null && group.switchable()) {
            if (disabled) {
                changed.add(group);
            }
            else {
                changed.remove(group);
            }
        }
        return new McpToolConfig(changed, enabledExternalTools);
    }

    /**
     * Writes the disabled groups and, beside them, every switchable group that exists now. Only the disabled groups are
     * stored as a choice; the known groups let a later version tell a group the user left on from a group that did not
     * exist when this was saved.
     */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        JsonArray groups = new JsonArray();
        for (McpToolGroupEnum group : disabledGroups) {
            groups.add(group.name());
        }
        json.add(DISABLED_GROUPS_KEY, groups);
        JsonArray known = new JsonArray();
        for (McpToolGroupEnum group : McpToolGroupEnum.values()) {
            if (group.switchable()) {
                known.add(group.name());
            }
        }
        json.add(KNOWN_GROUPS_KEY, known);
        JsonArray tools = new JsonArray();
        for (ExternalToolKey key : enabledExternalTools) {
            JsonObject entry = new JsonObject();
            entry.addProperty("module", key.module());
            entry.addProperty("tool", key.wireName());
            entry.addProperty("kind", key.kind().jsonName());
            tools.add(entry);
        }
        json.add(EXTERNAL_TOOLS_KEY, tools);
        return json;
    }

    /**
     * Parses a configuration, in which a group the stored config did not know about is on.
     *
     * @see #parseOrNull(JsonObject, boolean)
     */
    public static McpToolConfig parseOrNull(JsonObject json) {
        return parseOrNull(json, false);
    }

    /**
     * Parses a configuration, returning {@code null} when {@code disabledGroups} is absent or not an array instead of
     * silently substituting the permissive {@link #ALL_ENABLED}. Callers use the null to fail closed — falling back to
     * legacy-derived values rather than granting every group. Unknown group names are still skipped, so a store written
     * by a newer version degrades gracefully rather than failing outright.
     *
     * <p>
     * A switchable group that the stored config does not list in {@code knownGroups} is new to it (see
     * {@link #groupsNewTo}). {@code newGroupsDisabled} says what such a group becomes: off for a config that starts
     * minimal, on for every other.
     */
    public static McpToolConfig parseOrNull(JsonObject json, boolean newGroupsDisabled) {
        if (json == null || !json.has(DISABLED_GROUPS_KEY) || !json.get(DISABLED_GROUPS_KEY).isJsonArray()) {
            return null;
        }
        EnumSet<McpToolGroupEnum> groups = EnumSet.noneOf(McpToolGroupEnum.class);
        groups.addAll(readGroups(json.getAsJsonArray(DISABLED_GROUPS_KEY)));
        if (newGroupsDisabled) {
            groups.addAll(groupsNewTo(json));
        }
        Set<ExternalToolKey> external = new LinkedHashSet<>();
        if (json.has(EXTERNAL_TOOLS_KEY) && json.get(EXTERNAL_TOOLS_KEY).isJsonArray()) {
            JsonArray entries = json.getAsJsonArray(EXTERNAL_TOOLS_KEY);
            for (int i = 0; i < Math.min(entries.size(), MAX_EXTERNAL_TOOLS); i++) {
                JsonElement element = entries.get(i);
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject entry = element.getAsJsonObject();
                if (!isString(entry.get("module")) || !isString(entry.get("tool")) || !isString(entry.get("kind"))) {
                    continue;
                }
                String module = entry.get("module").getAsString();
                String tool = entry.get("tool").getAsString();
                ExternalToolKind kind = ExternalToolKind.fromJsonName(entry.get("kind").getAsString());
                if (module.isBlank() || !tool.matches("[a-z][a-z0-9]{0,9}_[A-Z][A-Za-z0-9]{0,19}") || kind == null) {
                    continue;
                }
                ExternalToolKey key = new ExternalToolKey(module, tool, kind);
                ExternalToolKey previous = external.stream().filter(k -> k.module().equals(module)
                        && k.wireName().equals(tool)).findFirst().orElse(null);
                if (previous == null) {
                    external.add(key);
                }
                else if (kind.ordinal() < previous.kind().ordinal()) {
                    external.remove(previous);
                    external.add(key);
                }
            }
        }
        return new McpToolConfig(groups, external);
    }

    private static boolean isString(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    /**
     * The switchable groups the stored config did not know about when it was saved: those missing from its
     * {@code knownGroups} list. A config with no such list is an older one, and knows every group except
     * {@link #GROUPS_ADDED_AFTER_KNOWN_GROUPS_LIST}.
     */
    public static Set<McpToolGroupEnum> groupsNewTo(JsonObject json) {
        EnumSet<McpToolGroupEnum> known;
        if (json != null && json.has(KNOWN_GROUPS_KEY) && json.get(KNOWN_GROUPS_KEY).isJsonArray()) {
            known = readGroups(json.getAsJsonArray(KNOWN_GROUPS_KEY));
        }
        else {
            known = EnumSet.allOf(McpToolGroupEnum.class);
            known.removeAll(GROUPS_ADDED_AFTER_KNOWN_GROUPS_LIST);
        }
        EnumSet<McpToolGroupEnum> added = EnumSet.noneOf(McpToolGroupEnum.class);
        for (McpToolGroupEnum group : McpToolGroupEnum.values()) {
            if (group.switchable() && !known.contains(group)) {
                added.add(group);
            }
        }
        return added;
    }

    /**
     * Whether a stored config is missing its {@code knownGroups} list or lacks a group this version has, so that
     * writing it back would record what it now knows.
     */
    public static boolean needsKnownGroupsUpdate(JsonObject json) {
        return json == null || !json.has(KNOWN_GROUPS_KEY) || !json.get(KNOWN_GROUPS_KEY).isJsonArray()
                || !groupsNewTo(json).isEmpty();
    }

    private static EnumSet<McpToolGroupEnum> readGroups(JsonArray array) {
        EnumSet<McpToolGroupEnum> groups = EnumSet.noneOf(McpToolGroupEnum.class);
        for (JsonElement element : array) {
            if (!element.isJsonPrimitive()) {
                continue;
            }
            try {
                groups.add(McpToolGroupEnum.valueOf(element.getAsString()));
            }
            catch (IllegalArgumentException ex) {
                // Forward-compatible: an unknown group is simply unavailable in this version.
            }
        }
        return groups;
    }

    /**
     * Lenient parse that substitutes {@link #ALL_ENABLED} for a missing or malformed value. Prefer
     * {@link #parseOrNull(JsonObject)} wherever a malformed value must not silently widen access.
     */
    public static McpToolConfig fromJson(JsonObject json) {
        McpToolConfig parsed = parseOrNull(json);
        return parsed != null ? parsed : ALL_ENABLED;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof McpToolConfig config
                && disabledGroups.equals(config.disabledGroups)
                && enabledExternalTools.equals(config.enabledExternalTools);
    }

    @Override
    public int hashCode() {
        return Objects.hash(disabledGroups, enabledExternalTools);
    }
}
