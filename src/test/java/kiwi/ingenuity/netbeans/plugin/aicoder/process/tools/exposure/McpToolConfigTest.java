package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings.McpToolSelectionModel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class McpToolConfigTest {

    @Test
    void externalToolsRoundTripAndSurviveGroupChanges() {
        Set<ExternalToolKey> keys = Set.of(
                new ExternalToolKey("mod", "notes_Read", ExternalToolKind.READ),
                new ExternalToolKey("mod", "notes_Write", ExternalToolKind.WRITE),
                new ExternalToolKey("mod", "notes_Action", ExternalToolKind.ACTION));
        McpToolConfig config = McpToolConfig.of(Set.of(McpToolGroupEnum.WEB), keys);
        assertEquals(config, McpToolConfig.parseOrNull(config.toJson()));
        assertEquals(config.hashCode(), McpToolConfig.parseOrNull(config.toJson()).hashCode());
        assertFalse(config.equals(McpToolConfig.withDisabled(Set.of(McpToolGroupEnum.WEB))));
        assertEquals(keys, config.with(McpToolGroupEnum.WEB, false).enabledExternalTools());
        McpToolSelectionModel model = new McpToolSelectionModel(config);
        model.setGroupEnabled(McpToolGroupEnum.WEB, true);
        assertEquals(keys, model.config().enabledExternalTools());
        assertThrows(UnsupportedOperationException.class, () -> config.enabledExternalTools().clear());
        ExternalToolKey replacement = new ExternalToolKey("mod", "notes_Read", ExternalToolKind.WRITE);
        McpToolConfig changed = config.withExternalTool(replacement, true);
        assertEquals(3, changed.enabledExternalTools().size());
        assertTrue(changed.enabledExternalTools().contains(replacement));
        assertEquals(2, changed.withExternalTool(replacement, false).enabledExternalTools().size());
    }

    @Test
    void storedKindsOnlyPermitEqualOrLowerRisk() {
        ExternalToolKey read = new ExternalToolKey("mod", "notes_Read", ExternalToolKind.READ);
        ExternalToolKey action = new ExternalToolKey("mod", "notes_Read", ExternalToolKind.ACTION);
        assertTrue(read.permits(ExternalToolKind.READ));
        assertFalse(read.permits(ExternalToolKind.ACTION));
        assertTrue(action.permits(ExternalToolKind.READ));
        assertFalse(action.permits(null));
    }

    @Test
    void missingAndMalformedExternalToolsAreSkipped() {
        JsonObject json = McpToolConfig.ALL_ENABLED.toJson();
        json.remove("externalTools");
        assertTrue(McpToolConfig.parseOrNull(json).enabledExternalTools().isEmpty());
        json.addProperty("externalTools", "bad");
        assertTrue(McpToolConfig.parseOrNull(json).enabledExternalTools().isEmpty());
        JsonArray entries = new JsonArray();
        entries.add("bad");
        entries.add(new JsonObject());
        for (String text : List.of(
                "{\"tool\":\"notes_Read\",\"kind\":\"read\"}",
                "{\"module\":\"mod\",\"kind\":\"read\"}",
                "{\"module\":\"mod\",\"tool\":\"notes_Read\"}",
                "{\"module\":\"mod\",\"tool\":\"notes_Read\",\"kind\":\"future\"}",
                "{\"module\":\"mod\",\"tool\":\"invalid\",\"kind\":\"read\"}",
                "{\"module\":7,\"tool\":\"notes_Read\",\"kind\":\"read\"}")) {
            entries.add(JsonParser.parseString(text));
        }
        json.add("externalTools", entries);
        assertTrue(McpToolConfig.parseOrNull(json).enabledExternalTools().isEmpty());
    }

    @Test
    void externalToolsParsingIsCapped() {
        JsonObject json = McpToolConfig.ALL_ENABLED.toJson();
        JsonArray entries = new JsonArray();
        for (int i = 0; i < 501; i++) {
            JsonObject entry = new JsonObject();
            entry.addProperty("module", "module" + i);
            entry.addProperty("tool", "notes_Read");
            entry.addProperty("kind", "read");
            entries.add(entry);
        }
        json.add("externalTools", entries);
        assertEquals(500, McpToolConfig.parseOrNull(json).enabledExternalTools().size());
    }

    @Test
    void roundTripsDisabledGroupsAndIgnoresUnknownGroups() {
        McpToolConfig original = McpToolConfig.withDisabled(
                Set.of(McpToolGroupEnum.FILE_READING, McpToolGroupEnum.WEB));
        JsonObject json = original.toJson();
        json.getAsJsonArray("disabledGroups").add("FUTURE_GROUP");

        McpToolConfig loaded = McpToolConfig.fromJson(json);

        assertEquals(original, loaded);
        assertTrue(loaded.isDisabled(McpToolGroupEnum.FILE_READING));
        assertTrue(loaded.isDisabled(McpToolGroupEnum.WEB));
    }

    @Test
    void nonSwitchableGroupsCannotBeDisabled() {
        McpToolConfig config = McpToolConfig.withDisabled(
                Set.of(McpToolGroupEnum.ALWAYS_ON, McpToolGroupEnum.BUILD_QUEUE));

        assertEquals(McpToolConfig.ALL_ENABLED, config);
        assertEquals(McpToolConfig.ALL_ENABLED, config.with(McpToolGroupEnum.ALWAYS_ON, true));
        assertEquals(McpToolConfig.ALL_ENABLED, config.with(McpToolGroupEnum.BUILD_QUEUE, true));
    }

    @Test
    void withTogglesOnlyTheRequestedSwitchableGroup() {
        McpToolConfig disabled = McpToolConfig.ALL_ENABLED.with(McpToolGroupEnum.DATABASE, true);
        assertTrue(disabled.isDisabled(McpToolGroupEnum.DATABASE));

        McpToolConfig enabled = disabled.with(McpToolGroupEnum.DATABASE, false);
        assertFalse(enabled.isDisabled(McpToolGroupEnum.DATABASE));
    }

    @Test
    void parseOrNullReturnsNullForMissingOrMalformedGroups() {
        assertNull(McpToolConfig.parseOrNull(null));
        assertNull(McpToolConfig.parseOrNull(new JsonObject()));

        JsonObject notAnArray = new JsonObject();
        notAnArray.addProperty("disabledGroups", "WEB");
        assertNull(McpToolConfig.parseOrNull(notAnArray));
    }

    @Test
    void parseOrNullReadsGroupsAndSkipsUnknownOnes() {
        JsonObject json = McpToolConfig.withDisabled(Set.of(McpToolGroupEnum.WEB)).toJson();
        json.getAsJsonArray("disabledGroups").add("FUTURE_GROUP");

        McpToolConfig parsed = McpToolConfig.parseOrNull(json);

        assertNotNull(parsed);
        assertTrue(parsed.isDisabled(McpToolGroupEnum.WEB));
        assertFalse(parsed.isDisabled(McpToolGroupEnum.FILE_READING));
    }

    @Test
    void allEnabledHasNoDisabledGroups() {
        assertTrue(McpToolConfig.ALL_ENABLED.disabledGroups().isEmpty());
    }

    @Test
    void disabledGroupsIsUnmodifiable() {
        McpToolConfig config = McpToolConfig.withDisabled(Set.of(McpToolGroupEnum.WEB));

        assertThrows(UnsupportedOperationException.class,
                     () -> config.disabledGroups().add(McpToolGroupEnum.DATABASE));
    }

    @Test
    void withDoesNotMutateTheOriginal() {
        McpToolConfig original = McpToolConfig.withDisabled(Set.of(McpToolGroupEnum.WEB));

        McpToolConfig changed = original.with(McpToolGroupEnum.WEB, false);

        assertTrue(original.isDisabled(McpToolGroupEnum.WEB));
        assertFalse(changed.isDisabled(McpToolGroupEnum.WEB));
    }

    @Test
    void parseOrNullReturnsNullWhenDisabledGroupsIsJsonNull() {
        JsonObject json = new JsonObject();
        json.add("disabledGroups", JsonNull.INSTANCE);

        assertNull(McpToolConfig.parseOrNull(json));
    }

    @Test
    void parseOrNullReturnsAConfigWithNothingDisabledForAnEmptyArray() {
        JsonObject json = new JsonObject();
        json.add("disabledGroups", new JsonArray());

        McpToolConfig parsed = McpToolConfig.parseOrNull(json);

        assertNotNull(parsed);
        assertTrue(parsed.disabledGroups().isEmpty());
    }

    @Test
    void parseOrNullSkipsNumbersBooleansAndNestedArrays() {
        JsonArray groups = new JsonArray();
        groups.add(5);
        groups.add(true);
        JsonArray nested = new JsonArray();
        nested.add("FILE_READING");
        groups.add(nested);
        JsonObject json = new JsonObject();
        json.add("disabledGroups", groups);

        McpToolConfig parsed = McpToolConfig.parseOrNull(json);

        assertNotNull(parsed);
        assertTrue(parsed.disabledGroups().isEmpty());
    }

    @Test
    void parseOrNullDoesNotDisableAlwaysOn() {
        JsonObject json = new JsonObject();
        JsonArray groups = new JsonArray();
        groups.add("ALWAYS_ON");
        groups.add("WEB");
        json.add("disabledGroups", groups);

        McpToolConfig parsed = McpToolConfig.parseOrNull(json);

        assertNotNull(parsed);
        assertFalse(parsed.isDisabled(McpToolGroupEnum.ALWAYS_ON));
        assertTrue(parsed.isDisabled(McpToolGroupEnum.WEB));
    }

    @Test
    void fromJsonFallsBackToAllEnabledForNullOrEmptyJson() {
        assertEquals(McpToolConfig.ALL_ENABLED, McpToolConfig.fromJson(null));
        assertEquals(McpToolConfig.ALL_ENABLED, McpToolConfig.fromJson(new JsonObject()));
    }

    @Test
    void equalConfigsHaveEqualHashCodes() {
        McpToolConfig first = McpToolConfig.withDisabled(Set.of(McpToolGroupEnum.WEB, McpToolGroupEnum.FILE_READING));
        McpToolConfig second = McpToolConfig.withDisabled(List.of(McpToolGroupEnum.FILE_READING, McpToolGroupEnum.WEB));

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void equalsIsFalseForNull() {
        assertFalse(McpToolConfig.ALL_ENABLED.equals(null));
    }
}
