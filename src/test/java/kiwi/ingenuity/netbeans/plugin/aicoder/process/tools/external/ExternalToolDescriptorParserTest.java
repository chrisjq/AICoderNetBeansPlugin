package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import java.util.List;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptorParser.ParseResult;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ExternalToolDescriptorParserTest {

    /**
     * A single backslash, for writing JSON escapes without typing them literally.
     */
    private static final String BACKSLASH = String.valueOf((char) 92);

    private static final String VALID = """
            {
              "aicoderTools": 1,
              "id": "notes",
              "displayName": "Notes",
              "description": "Read and propose notes.",
              "tools": [
                {
                  "name": "ReadNote",
                  "description": "Read one note.",
                  "kind": "read",
                  "parameters": [
                    {"name": "filePath", "type": "filePath", "required": true, "description": "Note path."}
                  ]
                }
              ]
            }
            """;

    private static final String MULTI = """
            {
              "aicoderTools": 1,
              "id": "notes",
              "displayName": "Notes",
              "description": "Read and propose notes.",
              "tools": [
                {
                  "name": "ReadNote",
                  "description": "Read one note.",
                  "kind": "read",
                  "parameters": [
                    {"name": "filePath", "type": "filePath", "required": true, "description": "Note path."}
                  ]
                },
                {
                  "name": "ProposeNote",
                  "description": "Propose a note.",
                  "kind": "write",
                  "parameters": [
                    {"name": "filePath", "type": "filePath", "required": true, "description": "Path to create."},
                    {"name": "content", "type": "string", "required": true, "description": "Full text."}
                  ]
                }
              ]
            }
            """;

    @Test
    void validSingleToolDescriptorParses() {
        ParseResult result = parse(VALID);

        assertTrue(result.errors().isEmpty(), result.errors().toString());
        ExternalToolDescriptor descriptor = result.descriptorOrNull();
        assertNotNull(descriptor);
        assertEquals(1, descriptor.contractVersion());
        assertEquals("notes", descriptor.id());
        assertEquals("Notes", descriptor.displayName());
        assertEquals("Read and propose notes.", descriptor.description());
        assertEquals(1, descriptor.tools().size());
        ExternalToolSpec tool = descriptor.tools().get(0);
        assertEquals("ReadNote", tool.name());
        assertEquals("Read one note.", tool.description());
        assertEquals(ExternalToolKind.READ, tool.kind());
        ExternalParamSpec param = tool.parameters().get(0);
        assertEquals("filePath", param.name());
        assertEquals(ExternalParamType.FILE_PATH, param.type());
        assertTrue(param.required());
        assertEquals("Note path.", param.description());
    }

    @Test
    void multipleToolsKeepDeclaredOrderAndKindsAndMayShareParameterNames() {
        ParseResult result = parse(MULTI);

        assertTrue(result.errors().isEmpty(), result.errors().toString());
        List<ExternalToolSpec> tools = result.descriptorOrNull().tools();
        assertEquals(2, tools.size());
        assertEquals("ReadNote", tools.get(0).name());
        assertEquals(ExternalToolKind.READ, tools.get(0).kind());
        assertEquals("ProposeNote", tools.get(1).name());
        assertEquals(ExternalToolKind.WRITE, tools.get(1).kind());
        assertEquals("filePath", tools.get(0).parameters().get(0).name());
        assertEquals("filePath", tools.get(1).parameters().get(0).name());
    }

    @Test
    void actionKindParses() {
        ParseResult result = parse(VALID.replace("\"kind\": \"read\"", "\"kind\": \"action\""));
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertEquals(ExternalToolKind.ACTION, result.descriptorOrNull().tools().get(0).kind());
    }

    @Test
    void everyDeclaredParameterTypeIsAccepted() {
        for (ExternalParamType type : ExternalParamType.values()) {
            ParseResult result = parse(replaced("\"type\": \"filePath\"", "\"type\": \"" + type.jsonName() + "\""));

            assertTrue(result.errors().isEmpty(), type + ": " + result.errors());
            assertEquals(type, result.descriptorOrNull().tools().get(0).parameters().get(0).type());
        }
    }

    @Test
    void rawJsonKeepsOriginalTextAndIsACopy() {
        ParseResult result = parse(VALID);

        result.rawJson().addProperty("id", "changed");

        assertEquals("notes", result.rawJson().get("id").getAsString());
    }

    @Test
    void displayCopyStripsControlCharactersButRawJsonKeepsThem() {
        // The JSON text escapes the control character, as a real descriptor must.
        String escaped = "Read" + BACKSLASH + "u0007 notes.";

        ParseResult result = parse(replaced("Read and propose notes.", escaped));

        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertEquals("Read notes.", result.descriptorOrNull().description());
        assertEquals("Read" + (char) 7 + " notes.", result.rawJson().get("description").getAsString());
    }

    @Test
    void controlCharactersDoNotCountTowardTheLimit() {
        String atLimit = "x".repeat(300) + BACKSLASH + "u0007";

        ParseResult result = parse(replaced("Read and propose notes.", atLimit));

        assertTrue(result.errors().isEmpty(), result.errors().toString());
    }

    @Test
    void lengthLimitsCountCodePointsNotUtf16Units() {
        String emoji = "" + (char) 0xD83D + (char) 0xDE00;

        ParseResult result = parse(replaced("Read and propose notes.", emoji.repeat(300)));

        assertTrue(result.errors().isEmpty(), result.errors().toString());
    }

    @Test
    void aicoderToolsMustBeTheIntegerOne() {
        assertHasError(parse(replaced("\"aicoderTools\": 1,", "\"aicoderTools\": 2,")),
                       "\"aicoderTools\" must be the integer 1");
        assertHasError(parse(replaced("\"aicoderTools\": 1,", "\"aicoderTools\": \"1\",")),
                       "\"aicoderTools\" must be the integer 1");
        assertHasError(parse(replaced("\"aicoderTools\": 1,", "\"aicoderTools\": 1.0,")),
                       "\"aicoderTools\" must be the integer 1");
        assertHasError(parse(replaced("\"aicoderTools\": 1,", "")),
                       "descriptor is missing \"aicoderTools\"");
    }

    @Test
    void unknownFieldsAreRejectedAtEveryLevel() {
        assertHasError(parse(replaced("\"displayName\": \"Notes\",",
                                      "\"displayName\": \"Notes\", \"extra\": 1,")), "descriptor has unknown field \"extra\"");
        assertHasError(parse(replaced("\"kind\": \"read\",",
                                      "\"kind\": \"read\", \"handler\": \"x\",")), "tools[0] has unknown field \"handler\"");
        assertHasError(parse(replaced("\"required\": true,",
                                      "\"required\": true, \"default\": 1,")), "tools[0] parameters[0] has unknown field \"default\"");
    }

    @Test
    void idMustMatchPatternAndFolderName() {
        assertHasError(parse(replaced("\"id\": \"notes\"", "\"id\": \"Notes\""), "Notes"),
                       "id \"Notes\" must match");
        assertHasError(parse(replaced("\"id\": \"notes\"", "\"id\": \"abcdefghijk\""), "abcdefghijk"),
                       "id \"abcdefghijk\" must match");
        assertHasError(parse(VALID, "other"), "must equal the folder name \"other\"");
        assertTrue(parse(replaced("\"id\": \"notes\"", "\"id\": \"abcdefghij\""), "abcdefghij").isValid());
    }

    @Test
    void reservedIdPrefixesAreRefused() {
        for (String id : List.of("aitools", "nbtools", "mcptools")) {
            assertHasError(parse(replaced("\"id\": \"notes\"", "\"id\": \"" + id + "\""), id),
                           "uses the reserved prefix");
        }
    }

    @Test
    void toolNameMustMatchPattern() {
        assertHasError(parse(replaced("\"name\": \"ReadNote\"", "\"name\": \"readNote\"")),
                       "tools[0] name \"readNote\" must match");
        assertHasError(parse(replaced("\"name\": \"ReadNote\"", "\"name\": \"" + "A" + "b".repeat(20) + "\"")),
                       "must match [A-Z][A-Za-z0-9]{0,19}");
        assertTrue(parse(replaced("\"name\": \"ReadNote\"", "\"name\": \"A" + "b".repeat(19) + "\"")).isValid());
    }

    @Test
    void toolNamesAreUniqueIgnoringCase() {
        ParseResult result = parse(MULTI.replace("\"name\": \"ProposeNote\"", "\"name\": \"READNOTE\""));

        assertHasError(result, "duplicates another tool name in this plugin");
    }

    @Test
    void parameterNameMustMatchPattern() {
        assertHasError(parse(replaced("\"name\": \"filePath\"", "\"name\": \"FilePath\"")),
                       "name \"FilePath\" must match");
        assertHasError(parse(replaced("\"name\": \"filePath\"", "\"name\": \"file_path\"")),
                       "name \"file_path\" must match");
        assertHasError(parse(replaced("\"name\": \"filePath\"", "\"name\": \"a" + "b".repeat(32) + "\"")),
                       "must match [a-z][A-Za-z0-9]{0,31}");
        assertTrue(parse(replaced("\"name\": \"filePath\"", "\"name\": \"a" + "b".repeat(31) + "\"")).isValid());
    }

    @Test
    void sessionIdAndSecretKeyAreReservedParameterNamesIgnoringCase() {
        for (String name : List.of("sessionId", "secretKey", "sessionid")) {
            assertHasError(parse(replaced("\"name\": \"filePath\"", "\"name\": \"" + name + "\"")),
                           "is reserved: AI Coder adds sessionId and secretKey itself");
        }
    }

    @Test
    void parameterNamesMustBeUniqueWithinATool() {
        String duplicate = replaced("\"description\": \"Note path.\"}",
                                    "\"description\": \"Note path.\"}, {\"name\": \"filePath\", \"type\": \"string\", "
                                    + "\"description\": \"Again.\"}");

        assertHasError(parse(duplicate), "duplicates another parameter of this tool");
    }

    @Test
    void pluginDescriptionIsRequiredAndCapped() {
        assertHasError(parse(replaced("\"description\": \"Read and propose notes.\",", "")),
                       "descriptor is missing \"description\"");
        assertHasError(parse(replaced("Read and propose notes.", "   ")),
                       "\"description\" is required and must not be blank");
        assertTrue(parse(replaced("Read and propose notes.", "x".repeat(300))).isValid());
        assertHasError(parse(replaced("Read and propose notes.", "x".repeat(301))),
                       "\"description\" is 301 characters; the limit is 300");
    }

    @Test
    void toolDescriptionIsRequiredAndCapped() {
        assertHasError(parse(replaced("\"description\": \"Read one note.\",", "")),
                       "tools[0] is missing \"description\"");
        assertTrue(parse(replaced("Read one note.", "x".repeat(1000))).isValid());
        assertHasError(parse(replaced("Read one note.", "x".repeat(1001))),
                       "tools[0] \"description\" is 1001 characters; the limit is 1000");
    }

    @Test
    void parameterDescriptionIsRequiredAndCapped() {
        assertHasError(parse(replaced(", \"description\": \"Note path.\"", "")),
                       "tools[0] parameters[0] is missing \"description\"");
        assertTrue(parse(replaced("Note path.", "x".repeat(300))).isValid());
        assertHasError(parse(replaced("Note path.", "x".repeat(301))),
                       "tools[0] parameters[0] \"description\" is 301 characters; the limit is 300");
    }

    @Test
    void displayNameIsRequired() {
        assertHasError(parse(replaced("\"displayName\": \"Notes\",", "")), "descriptor is missing \"displayName\"");
        assertHasError(parse(replaced("\"displayName\": \"Notes\"", "\"displayName\": \" \"")),
                       "\"displayName\" is required and must not be blank");
    }

    @Test
    void kindIsRequiredAndOnlyReadWriteOrAction() {
        assertTrue(parse(replaced("\"kind\": \"read\"", "\"kind\": \"write\"")).isValid());
        assertHasError(parse(replaced("\"kind\": \"read\",", "")), "tools[0] is missing \"kind\"");
        assertHasError(parse(replaced("\"kind\": \"read\"", "\"kind\": \"exec\"")),
                       "kind \"exec\" is not allowed: external tools cannot run commands");
        assertHasError(parse(replaced("\"kind\": \"read\"", "\"kind\": \"Read\"")),
                       "kind \"Read\" is not allowed; kind must be \"read\", \"write\" or \"action\"");
    }

    @Test
    void requiredDefaultsToFalseAndMustBeBoolean() {
        ParseResult defaulted = parse(replaced("\"required\": true, ", ""));
        assertTrue(defaulted.errors().isEmpty(), defaulted.errors().toString());
        assertEquals(false, defaulted.descriptorOrNull().tools().get(0).parameters().get(0).required());

        assertHasError(parse(replaced("\"required\": true", "\"required\": \"yes\"")),
                       "tools[0] parameters[0] \"required\" must be true or false");
    }

    @Test
    void unknownTypeAndObjectTypeAreErrors() {
        assertHasError(parse(replaced("\"type\": \"filePath\"", "\"type\": \"fileName\"")),
                       "type \"fileName\" is not a known parameter type");
        assertHasError(parse(replaced("\"type\": \"filePath\"", "\"type\": \"object\"")),
                       "type \"object\" is not supported in v1");
    }

    @Test
    void parametersAreOptionalAndDefaultToNone() {
        ParseResult absent = parse("{\"aicoderTools\":1,\"id\":\"notes\",\"displayName\":\"Notes\","
                + "\"description\":\"d\",\"tools\":[{\"name\":\"Ping\",\"description\":\"Ping.\",\"kind\":\"read\"}]}");
        assertTrue(absent.errors().isEmpty(), absent.errors().toString());
        assertTrue(absent.descriptorOrNull().tools().get(0).parameters().isEmpty());

        ParseResult empty = parse(replaced("\"parameters\": [", "\"parameters\": [], \"ignored\": ["));
        assertHasError(empty, "has unknown field \"ignored\"");
    }

    @Test
    void toolsMustBeAnArrayWithAtLeastOneTool() {
        assertHasError(parse("{\"aicoderTools\":1,\"id\":\"notes\",\"displayName\":\"Notes\",\"description\":\"d\"}"),
                       "descriptor is missing \"tools\"");
        assertHasError(parse("{\"aicoderTools\":1,\"id\":\"notes\",\"displayName\":\"Notes\",\"description\":\"d\","
                + "\"tools\":[]}"), "must contain at least one tool");
    }

    @Test
    void invalidJsonAndNonObjectsProduceNoRawJson() {
        ParseResult invalid = parse("{ not json");
        assertNull(invalid.descriptorOrNull());
        assertNull(invalid.rawJson());
        assertHasError(invalid, "descriptor is not valid JSON");

        ParseResult array = parse("[]");
        assertNull(array.rawJson());
        assertHasError(array, "descriptor must be a JSON object");
    }

    @Test
    void everyProblemIsCollectedNotJustTheFirst() {
        String json = VALID
                .replace("\"aicoderTools\": 1", "\"aicoderTools\": 2")
                .replace("\"kind\": \"read\"", "\"kind\": \"exec\"")
                .replace("\"type\": \"filePath\"", "\"type\": \"object\"")
                .replace("\"displayName\": \"Notes\",", "\"displayName\": \"Notes\", \"extra\": 1,");

        ParseResult result = parse(json);

        assertNull(result.descriptorOrNull());
        assertEquals(4, result.errors().size(), result.errors().toString());
        assertHasError(result, "\"aicoderTools\" must be the integer 1");
        assertHasError(result, "kind \"exec\" is not allowed");
        assertHasError(result, "type \"object\" is not supported in v1");
        assertHasError(result, "descriptor has unknown field \"extra\"");
    }

    @Test
    void parsedDescriptorCarriesTheContractVersion() {
        assertEquals(ExternalToolDescriptor.CONTRACT_VERSION, parse(VALID).descriptorOrNull().contractVersion());
    }

    @Test
    void duplicateKeyAtTopLevelIsAnErrorNamingTheKey() {
        assertHasError(parse(replaced("\"id\": \"notes\",", "\"id\": \"notes\", \"id\": \"notes\",")),
                       "duplicate key \"id\" in descriptor");
    }

    @Test
    void duplicateKeyNestedIsAnErrorNamingTheKeyAndObjectPath() {
        assertHasError(parse(replaced("\"kind\": \"read\",", "\"kind\": \"read\", \"kind\": \"write\",")),
                       "duplicate key \"kind\" in descriptor.tools[0]");
    }

    @Test
    void duplicateKeyInsideAParameterIsAnError() {
        assertHasError(parse(replaced("\"type\": \"filePath\"", "\"type\": \"filePath\", \"type\": \"string\"")),
                       "duplicate key \"type\" in descriptor.tools[0].parameters[0]");
    }

    @Test
    void singleQuotedStringsAreRefused() {
        assertHasError(parse("{'aicoderTools': 1}"), "not valid JSON");
    }

    @Test
    void unquotedKeysAreRefused() {
        assertHasError(parse("{aicoderTools: 1}"), "not valid JSON");
    }

    @Test
    void trailingCommasAreRefused() {
        assertHasError(parse("{\"aicoderTools\": 1,}"), "not valid JSON");
        assertHasError(parse("{\"aicoderTools\": [1,]}"), "not valid JSON");
    }

    @Test
    void commentsAreRefused() {
        assertHasError(parse("{\"aicoderTools\": 1 /* version */}"), "not valid JSON");
        assertHasError(parse("// comment\n{\"aicoderTools\": 1}"), "not valid JSON");
    }

    @Test
    void trailingGarbageAfterTheRootIsRefused() {
        assertHasError(parse(VALID + " garbage"), "not valid JSON");
        assertHasError(parse(VALID + " {}"), "not valid JSON");
    }

    @Test
    void nonObjectRootsAreRefused() {
        assertHasError(parse("[]"), "descriptor must be a JSON object");
        assertHasError(parse("\"notes\""), "descriptor must be a JSON object");
        assertHasError(parse("42"), "descriptor must be a JSON object");
        assertHasError(parse("null"), "descriptor must be a JSON object");
    }

    private static ParseResult parse(String json) {
        return ExternalToolDescriptorParser.parse(json, "notes");
    }

    private static ParseResult parse(String json, String folderName) {
        return ExternalToolDescriptorParser.parse(json, folderName);
    }

    private static String replaced(String from, String to) {
        assertTrue(VALID.contains(from), "fixture does not contain: " + from);
        return VALID.replace(from, to);
    }

    private static void assertHasError(ParseResult result, String fragment) {
        assertNull(result.descriptorOrNull(), "an invalid descriptor must not produce a descriptor");
        assertTrue(result.errors().stream().anyMatch(error -> error.contains(fragment)),
                   "no error containing [" + fragment + "] in " + result.errors());
    }
}
