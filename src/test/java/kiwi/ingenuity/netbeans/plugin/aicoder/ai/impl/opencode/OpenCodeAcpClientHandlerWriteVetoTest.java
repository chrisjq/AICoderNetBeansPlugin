package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.opencode;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.acp.AbstractAcpClientHandler;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PolicyRefusalEvent.Refusal;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.SessionPersistenceManager;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A native ACP write (OpenCode's edit, and Grok's {@code rawInput} write shape, which travels through the same
 * {@link AbstractAcpClientHandler#handlePermissionRequest}) is refused when any path is in the session-persistence
 * tree, even if a listener would Auto-Accept the diff. A normal project file is unaffected.
 *
 * <p>
 * Grok's handler is not constructed here: {@code GrokAcpClientHandler.onRequestPermission} calls the same method, so a
 * Grok-shaped request sent through OpenCode exercises the shared check.
 */
class OpenCodeAcpClientHandlerWriteVetoTest {

    @Test
    void aPersistenceWriteIsDeniedEvenWhenAutoAcceptWouldAllowIt(@TempDir Path projectDir) throws Exception {
        String sessionId = "write-veto-" + UUID.randomUUID();
        Path sessions = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");
        Path history = new SessionPersistenceManager().historyPath(sessionId);
        McpHookServer server = new McpHookServer(0);
        AbstractAcpClientHandler.SessionFileScope scope
                = AbstractAcpClientHandler.sessionFileScope(() -> server, sessionId);
        String sessionsReason = McpHookServer.fileAccessDeniedMessage(server, sessionId, sessions.toString());
        String historyReason = McpHookServer.fileAccessDeniedMessage(server, sessionId, history.toString());

        for (Path vetoed : List.of(sessions, history)) {
            List<AiProcessEvent> fired = new ArrayList<>();
            OpenCodeAcpClientHandler handler = handler(fired, scope);
            JsonObject reply = handler.onRequestPermission(params(edit(vetoed.toString()))).get();

            assertEquals("reject", optionId(reply), vetoed.toString());
            assertTrue(fired.stream().noneMatch(e -> e instanceof PermissionEvent),
                       "Auto-Accept must not be asked about " + vetoed);
        }

        OpenCodeAcpClientHandler remembered = handler(new ArrayList<>(), scope);
        remembered.onRequestPermission(params(edit(sessions.toString()))).get();
        remembered.onRequestPermission(params(edit(history.toString()))).get();
        assertEquals(List.of(new Refusal(sessions.toString(), sessionsReason),
                             new Refusal(history.toString(), historyReason)),
                     remembered.consumeTurnRefusals());
    }

    @Test
    void aGrokShapedWriteOfSessionsJsonIsDeniedByTheSameCheck() throws Exception {
        String sessionId = "write-veto-" + UUID.randomUUID();
        Path sessions = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");
        McpHookServer server = new McpHookServer(0);
        List<AiProcessEvent> fired = new ArrayList<>();
        OpenCodeAcpClientHandler handler = handler(fired,
                                                   AbstractAcpClientHandler.sessionFileScope(() -> server, sessionId));

        JsonObject rawInput = new JsonObject();
        rawInput.addProperty("variant", "Write");
        rawInput.addProperty("file_path", sessions.toString());
        rawInput.addProperty("content", "[]");
        JsonObject toolCall = new JsonObject();
        toolCall.addProperty("kind", "other");
        toolCall.addProperty("title", "Write " + sessions);
        toolCall.add("rawInput", rawInput);

        JsonObject reply = handler.onRequestPermission(params(toolCall)).get();

        assertEquals("reject", optionId(reply));
        assertTrue(fired.stream().noneMatch(e -> e instanceof PermissionEvent));
    }

    @Test
    void aProjectFileWriteStillReachesTheDiffAndAutoAcceptCanAllowIt(@TempDir Path projectDir) throws Exception {
        Path file = Files.writeString(projectDir.resolve("Foo.java"), "class Foo {}");
        String sessionId = "write-veto-" + UUID.randomUUID();
        McpHookServer server = new McpHookServer(0);
        List<AiProcessEvent> fired = new ArrayList<>();
        OpenCodeAcpClientHandler handler = handler(fired,
                                                   AbstractAcpClientHandler.sessionFileScope(() -> server, sessionId));

        CompletableFuture<JsonObject> reply = handler.onRequestPermission(params(edit(file.toString())));

        assertEquals(1, fired.size());
        PermissionEvent event = assertInstanceOf(PermissionEvent.class, fired.get(0));
        assertEquals(file.toString(), event.filePath());
        assertEquals("once", optionId(reply.get()));
        assertTrue(handler.consumeTurnRefusals().isEmpty());
    }

    @Test
    void aMutationNamingAProjectFileAndSessionsJsonIsDeniedOnThePersistencePath(@TempDir Path projectDir)
            throws Exception {
        Path file = Files.writeString(projectDir.resolve("Foo.java"), "class Foo {}");
        Path sessions = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");
        String sessionId = "write-veto-" + UUID.randomUUID();
        McpHookServer server = new McpHookServer(0);
        List<AiProcessEvent> fired = new ArrayList<>();
        OpenCodeAcpClientHandler handler = handler(fired,
                                                   AbstractAcpClientHandler.sessionFileScope(() -> server, sessionId));

        JsonObject reply = handler.onRequestPermission(params(edit(file.toString(), sessions.toString()))).get();

        assertEquals("reject", optionId(reply),
                     "the safe path is named first, so a first-only check would have let the vetoed path through");
        assertTrue(fired.stream().noneMatch(e -> e instanceof PermissionEvent));
        assertEquals(sessions.toString(), handler.consumeTurnRefusals().get(0).path());
    }

    @Test
    void aScopeWithNoWriteVetoStillReviewsAPersistenceWrite() throws Exception {
        Path sessions = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");
        List<AiProcessEvent> fired = new ArrayList<>();
        OpenCodeAcpClientHandler handler = new OpenCodeAcpClientHandler(autoAccept(fired), () -> {
                                                                }, null, new AbstractAcpClientHandler.SessionFileScope(p -> false, p -> true));

        JsonObject reply = handler.onRequestPermission(params(edit(sessions.toString()))).get();

        assertEquals("once", optionId(reply));
        assertInstanceOf(PermissionEvent.class, fired.get(0));
    }

    private static OpenCodeAcpClientHandler handler(List<AiProcessEvent> fired,
                                                    AbstractAcpClientHandler.SessionFileScope scope) {
        return new OpenCodeAcpClientHandler(autoAccept(fired), () -> {
                                    }, null, scope);
    }

    /**
     * Stands in for Auto-Accept: any diff the handler raises is allowed at once. A vetoed write must already have been
     * rejected, so this listener must not be what decides it.
     */
    private static AiProcessEventListener autoAccept(List<AiProcessEvent> fired) {
        return event -> {
            fired.add(event);
            if (event instanceof PermissionEvent permission) {
                permission.response().complete(PermissionDecision.allowed());
            }
        };
    }

    private static JsonObject edit(String... paths) {
        JsonObject toolCall = new JsonObject();
        toolCall.addProperty("kind", "edit");
        toolCall.addProperty("title", paths[0]);
        JsonArray locations = new JsonArray();
        for (String path : paths) {
            JsonObject location = new JsonObject();
            location.addProperty("path", path);
            locations.add(location);
        }
        toolCall.add("locations", locations);
        return toolCall;
    }

    private static JsonObject params(JsonObject toolCall) {
        JsonObject params = new JsonObject();
        params.addProperty("sessionId", "ses_abc");
        params.add("toolCall", toolCall);
        return params;
    }

    private static String optionId(JsonObject result) {
        JsonObject outcome = result.getAsJsonObject("outcome");
        assertEquals("selected", outcome.get("outcome").getAsString());
        return outcome.get("optionId").getAsString();
    }
}
