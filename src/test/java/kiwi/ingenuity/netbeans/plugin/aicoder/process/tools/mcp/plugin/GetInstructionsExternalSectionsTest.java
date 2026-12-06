package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.plugin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpInstructionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamType;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog.ExternalToolEntry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptor;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolRequestArguments;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class GetInstructionsExternalSectionsTest {

    private static final String GUIDE = "GUIDE";

    private static final class FakeSession extends AbstractAiSession {

        private final Map<McpToolEnum, McpToolInterface> handlers;

        FakeSession(AiSession s, Map<McpToolEnum, McpToolInterface> handlers) {
            super(s);
            this.handlers = handlers;
        }

        @Override
        public String getId() {
            return getAiSession().id();
        }

        @Override
        public AiProcessEventListener getAiProcessEventListener() {
            return null;
        }

        @Override
        public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
            return handlers;
        }
    }

    @Test
    void noExternalToolsLeavesGuideByteForByteUnchanged() {
        FakeSession session = session(Map.of());
        String expected = McpInstructionRegistry.buildFullInstructions(AiTypeEnum.CLAUDE, Map.of(), session.getSettings());

        // Default gates: the feature is off, so the catalog offers nothing.
        String actual = new GetInstructionsTool().handle(new ToolRequestArguments(new JsonObject()), session);

        assertEquals(expected, actual);
    }

    @Test
    void emptyEntriesReturnTheSameGuideInstance() {
        assertSame(GUIDE, GetInstructionsTool.appendExternalSections(GUIDE, List.of()));
        assertSame(GUIDE, GetInstructionsTool.appendExternalSections(GUIDE, null));
    }

    @Test
    void unapprovedOrDisabledRegistrationGivesNoSection() {
        FakeSession session = session(Map.of());
        String expected = McpInstructionRegistry.buildFullInstructions(AiTypeEnum.CLAUDE, Map.of(), session.getSettings());

        // Catalog gating removes disabled and unapproved registrations, so the tool is offered no entries.
        String actual = new GetInstructionsTool(s -> List.of()).handle(new ToolRequestArguments(new JsonObject()), session);

        assertEquals(expected, actual);
    }

    @Test
    void oneRegistrationGivesItsSectionWithItsTools() {
        String actual = GetInstructionsTool.appendExternalSections(GUIDE, notesEntries("Search notes"));

        assertEquals("GUIDE\n"
                + "### Notes\n"
                + "Notes tools.\n"
                + "- notes_Search (read): Search notes. Parameters: query (string, required), limit (integer).\n"
                + "- notes_Rewrite (write): Rewrite a file. Parameters: file (string, required).\n"
                + "Changes open in the review diff; the user accepts or rejects them.", actual);
    }

    @Test
    void writeNoteIsOmittedForReadOnlySections() {
        List<ExternalToolEntry> readOnly = List.of(notesEntries("Search notes").get(0));

        String actual = GetInstructionsTool.appendExternalSections(GUIDE, readOnly);

        assertFalse(actual.contains("Changes open in the review diff"), actual);
    }

    @Test
    void sectionsAreAddedAfterTheHiddenToolFilterSoBuiltInNamesInsideThemSurvive() {
        // The description names a built-in tool this session does not have. The base guide's filter would drop a
        // sentence like this, but the external section is appended after filtering and must keep it.
        FakeSession session = session(Map.of());
        List<ExternalToolEntry> entries = notesEntries("Run SearchInFiles first");

        String actual = new GetInstructionsTool(s -> entries).handle(new ToolRequestArguments(new JsonObject()), session);

        assertTrue(actual.contains("- notes_Search (read): Run SearchInFiles first. Parameters: query (string, required), limit (integer)."),
                   actual);
    }

    @Test
    void propertyFormatIsShownInPlaceOfItsType() {
        JsonObject properties = new JsonObject();
        properties.add("path", formatted("string", "filePath"));
        properties.add("url", formatted("string", "uri"));
        properties.add("plain", typed("integer"));

        assertEquals("path (filePath, required), url (uri), plain (integer)",
                     GetInstructionsTool.parameters(objectSchema(properties, "path")));
    }

    @Test
    void parametersWithoutAnyPropertiesReadAsNone() {
        assertEquals("none", GetInstructionsTool.parameters(new JsonObject()));
    }

    private static FakeSession session(Map<McpToolEnum, McpToolInterface> handlers) {
        return new FakeSession(AiSession.create(null, AiTypeEnum.CLAUDE), handlers);
    }

    private static List<ExternalToolEntry> notesEntries(String searchDescription) {
        ExternalToolSpec search = new ExternalToolSpec("Search", searchDescription, ExternalToolKind.READ, List.of(
                                                       new ExternalParamSpec("query", ExternalParamType.STRING, true, "Text to find"),
                                                       new ExternalParamSpec("limit", ExternalParamType.INTEGER, false, "Maximum results")));
        ExternalToolSpec rewrite = new ExternalToolSpec("Rewrite", "Rewrite a file", ExternalToolKind.WRITE, List.of(
                                                        new ExternalParamSpec("file", ExternalParamType.STRING, true, "Target file")));
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(1, "notes", "Notes", "Notes tools.",
                                                                       List.of(search, rewrite));
        ExternalRegistrationSnapshot registration = new ExternalRegistrationSnapshot(
                "notes", "notes", "Notes", "Notes tools.", "kiwi.example.notes.Handler", descriptor, true, "");
        ExternalModuleSnapshot module = new ExternalModuleSnapshot(
                "kiwi.example.notes", "Notes", "1.0", "1.0.0", "fp", List.of(registration));
        return List.of(
                new ExternalToolEntry("notes_Search", searchDescription, searchSchema(), ExternalToolKind.READ,
                                      search, registration, descriptor, "Notes", module),
                new ExternalToolEntry("notes_Rewrite", "Rewrite a file", rewriteSchema(), ExternalToolKind.WRITE,
                                      rewrite, registration, descriptor, "Notes", module));
    }

    private static JsonObject searchSchema() {
        JsonObject properties = new JsonObject();
        properties.add("query", typed("string"));
        properties.add("limit", typed("integer"));
        return objectSchema(properties, "query");
    }

    private static JsonObject rewriteSchema() {
        JsonObject properties = new JsonObject();
        properties.add("file", typed("string"));
        return objectSchema(properties, "file");
    }

    private static JsonObject typed(String type) {
        JsonObject property = new JsonObject();
        property.addProperty("type", type);
        return property;
    }

    private static JsonObject formatted(String type, String format) {
        JsonObject property = typed(type);
        property.addProperty("format", format);
        return property;
    }

    private static JsonObject objectSchema(JsonObject properties, String required) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", properties);
        JsonArray requiredNames = new JsonArray();
        requiredNames.add(required);
        schema.add("required", requiredNames);
        return schema;
    }
}
