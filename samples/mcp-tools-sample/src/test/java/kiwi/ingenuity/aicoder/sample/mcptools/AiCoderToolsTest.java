package kiwi.ingenuity.aicoder.sample.mcptools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AiCoderToolsTest {

    @TempDir
    Path temporary;

    @Test
    void parsesEnvelopeAndIgnoresFutureExtension() {
        ToolRequest request = ToolRequest.parse("{\"aicoderTools\":1,\"tool\":\"CountLines\","
                + "\"arguments\":{\"filePath\":\"/tmp/note\"},\"projectRoots\":[\"/tmp\"],"
                + "\"ext\":{\"future\":{\"new\":true}},\"futureRoot\":0}");
        assertEquals("CountLines", request.tool());
        assertEquals(Path.of("/tmp/note"), request.path("filePath"));
        assertEquals(List.of("/tmp"), request.projectRoots());
        assertTrue(request.ext().containsKey("future"));
    }

    @Test
    void replyShapesAreStrictJson() {
        assertTrue(Json.read(ToolResponse.text("a\nb").json()) instanceof Map);
        assertTrue(Json.read(ToolResponse.error("error").json()) instanceof Map);
        assertTrue(Json.read(ToolResponse.create(Path.of("/tmp/n"), "content").json()) instanceof Map);
        assertTrue(Json.read(ToolResponse.edits(ToolResponse.edit(Path.of("/tmp/n"), "old", "new", false)).json()) instanceof Map);
        assertThrows(IllegalArgumentException.class, () -> Json.read("{\"x\":1,\"x\":2}"));
        assertThrows(IllegalArgumentException.class, () -> Json.read("[1,]"));
    }

    @Test
    void sampleAnswersBothTools() throws Exception {
        Path note = temporary.resolve("note.txt");
        Files.writeString(note, "one\ntwo\n");
        NotesTools tools = new NotesTools();
        String path = Json.write(note.toString());
        String prefix = "{\"aicoderTools\":1,\"projectRoots\":[],\"ext\":{},\"arguments\":{\"filePath\":";
        Map<?, ?> count = (Map<?, ?>) Json.read(tools.apply(prefix + path + "},\"tool\":\"CountLines\"}"));
        assertEquals("2", count.get("text"));
        Map<?, ?> result = (Map<?, ?>) Json.read(tools.apply(prefix + path
                + ",\"text\":\"Heading\"},\"tool\":\"AddHeader\"}"));
        Map<?, ?> proposal = (Map<?, ?>) result.get("proposal");
        Map<?, ?> edit = (Map<?, ?>) ((List<?>) proposal.get("edits")).get(0);
        assertEquals("one\ntwo\n", edit.get("oldString"));
        assertEquals("Heading" + System.lineSeparator() + "one\ntwo\n", edit.get("newString"));
        assertEquals("one\ntwo\n", Files.readString(note));
    }
}
