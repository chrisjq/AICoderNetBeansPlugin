package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ExternalToolSpecTest {

    @Test
    void inputSchemaMapsTypesRequiredAndAdditionalPropertiesWithoutCredentials() {
        ExternalToolSpec spec = new ExternalToolSpec("ProposeNote", "Propose a note.", ExternalToolKind.WRITE, List.of(
                                                     new ExternalParamSpec("filePath", ExternalParamType.FILE_PATH, true, "Path to create."),
                                                     new ExternalParamSpec("content", ExternalParamType.STRING, true, "Full text."),
                                                     new ExternalParamSpec("tags", ExternalParamType.STRING_ARRAY, false, "Tags."),
                                                     new ExternalParamSpec("limit", ExternalParamType.INTEGER, false, "Limit.")));

        assertEquals("{\"type\":\"object\","
                + "\"properties\":{"
                + "\"filePath\":{\"type\":\"string\",\"description\":\"Path to create.\"},"
                + "\"content\":{\"type\":\"string\",\"description\":\"Full text.\"},"
                + "\"tags\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"description\":\"Tags.\"},"
                + "\"limit\":{\"type\":\"integer\",\"description\":\"Limit.\"}},"
                + "\"required\":[\"filePath\",\"content\"],"
                + "\"additionalProperties\":false}",
                     spec.inputSchema().toString());
    }

    @Test
    void inputSchemaOmitsRequiredWhenNothingIsRequired() {
        ExternalToolSpec spec = new ExternalToolSpec("ReadNote", "Read a note.", ExternalToolKind.READ, List.of(
                                                     new ExternalParamSpec("limit", ExternalParamType.INTEGER, false, "Limit.")));

        assertEquals("{\"type\":\"object\","
                + "\"properties\":{\"limit\":{\"type\":\"integer\",\"description\":\"Limit.\"}},"
                + "\"additionalProperties\":false}",
                     spec.inputSchema().toString());
    }

    @Test
    void inputSchemaForAToolWithNoParametersHasEmptyProperties() {
        ExternalToolSpec spec = new ExternalToolSpec("Ping", "Ping.", ExternalToolKind.READ, List.of());

        assertEquals("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}",
                     spec.inputSchema().toString());
    }

    @Test
    void semanticTypesAreSentAsStrings() {
        for (ExternalParamType type : List.of(ExternalParamType.FILE_PATH, ExternalParamType.DIRECTORY_PATH,
                                              ExternalParamType.PROJECT_PATH, ExternalParamType.URL)) {
            assertEquals("string", type.wireType(), type.jsonName());
            assertFalse(type.isArray(), type.jsonName());
        }
    }

    @Test
    void arrayTypesHaveTheirItemTypeOnTheWire() {
        assertTrue(ExternalParamType.STRING_ARRAY.isArray());
        assertEquals("string", ExternalParamType.STRING_ARRAY.wireType());
        assertEquals("integer", ExternalParamType.INTEGER_ARRAY.wireType());
        assertEquals("number", ExternalParamType.NUMBER_ARRAY.wireType());
        assertEquals("boolean", ExternalParamType.BOOLEAN_ARRAY.wireType());
    }

    @Test
    void everyParameterTypeNameRoundTrips() {
        for (ExternalParamType type : ExternalParamType.values()) {
            assertEquals(type, ExternalParamType.fromJsonName(type.jsonName()));
        }
        assertNull(ExternalParamType.fromJsonName("object"));
        assertNull(ExternalParamType.fromJsonName("Filepath"));
    }

    @Test
    void onlyReadAndWriteKindsExist() {
        assertEquals(ExternalToolKind.READ, ExternalToolKind.fromJsonName("read"));
        assertEquals(ExternalToolKind.WRITE, ExternalToolKind.fromJsonName("write"));
        assertNull(ExternalToolKind.fromJsonName("exec"));
        assertNull(ExternalToolKind.fromJsonName("Read"));
    }
}
