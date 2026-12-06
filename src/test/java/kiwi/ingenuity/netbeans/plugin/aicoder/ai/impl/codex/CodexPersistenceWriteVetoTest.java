package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.codex;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.ConfirmEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.MultiPermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.SessionPersistenceManager;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Codex is not on the ACP bridge. Its native file change is {@code item/fileChange/requestApproval}, and with
 * Auto-Accept that approval is a {@link PermissionEvent} the diff panel allows. A persistence path must be refused
 * before that event, with the shared access-denied text, which is the only channel Codex can show the model.
 */
class CodexPersistenceWriteVetoTest {

    private static final String SESSION = "codex-write-veto";

    @Test
    void anAddOfSessionsJsonIsRefusedBeforeAutoAccept() throws Exception {
        Path sessions = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");
        McpHookServer server = new McpHookServer(0);
        List<AiProcessEvent> fired = new ArrayList<>();
        CodexAppServerHandler handler = handler(fired, server);
        handler.onNotification(CodexAppServerHandler.METHOD_ITEM_STARTED,
                               started("add-sessions", List.of(change(sessions.toString(), "add", "[]"))));

        CompletableFuture<JsonObject> reply = handler.onServerRequest(
                CodexAppServerHandler.METHOD_FILE_CHANGE_APPROVAL, approval("add-sessions"));

        ExecutionException thrown = assertThrows(ExecutionException.class, () -> reply.get(2, TimeUnit.SECONDS));
        assertEquals(McpHookServer.fileAccessDeniedMessage(server, SESSION, sessions.toString()),
                     thrown.getCause().getMessage());
        assertFalse(fired.stream().anyMatch(e -> e instanceof PermissionEvent
                || e instanceof MultiPermissionEvent || e instanceof ConfirmEvent),
                    "Auto-Accept must not see a persistence write: " + fired);
    }

    @Test
    void aProjectFileAddStillReachesTheDiffAndAutoAcceptCanAllowIt(@TempDir Path projectDir) throws Exception {
        Path file = projectDir.resolve("Foo.java");
        Files.writeString(file, "class Foo {}\n");
        McpHookServer server = new McpHookServer(0);
        List<AiProcessEvent> fired = new ArrayList<>();
        CodexAppServerHandler handler = handler(fired, server);
        handler.onNotification(CodexAppServerHandler.METHOD_ITEM_STARTED,
                               started("add-project", List.of(change(file.toString(), "add", "class Foo {}\n"))));

        CompletableFuture<JsonObject> reply = handler.onServerRequest(
                CodexAppServerHandler.METHOD_FILE_CHANGE_APPROVAL, approval("add-project"));

        assertInstanceOf(PermissionEvent.class, fired.stream().filter(PermissionEvent.class::isInstance)
                         .findFirst().orElseThrow());
        assertEquals("accept", reply.get(2, TimeUnit.SECONDS).get("decision").getAsString());
    }

    @Test
    void aBatchThatIncludesSessionsJsonIsRefusedAsAWhole(@TempDir Path projectDir) throws Exception {
        Path file = projectDir.resolve("Foo.java");
        Path sessions = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");
        McpHookServer server = new McpHookServer(0);
        List<AiProcessEvent> fired = new ArrayList<>();
        CodexAppServerHandler handler = handler(fired, server);
        handler.onNotification(CodexAppServerHandler.METHOD_ITEM_STARTED,
                               started("mixed", List.of(
                                       change(file.toString(), "add", "class Foo {}\n"),
                                       change(sessions.toString(), "add", "[]"))));

        CompletableFuture<JsonObject> reply = handler.onServerRequest(
                CodexAppServerHandler.METHOD_FILE_CHANGE_APPROVAL, approval("mixed"));

        ExecutionException thrown = assertThrows(ExecutionException.class, () -> reply.get(2, TimeUnit.SECONDS));
        assertTrue(thrown.getCause().getMessage().contains(sessions.toString()), thrown.getCause().getMessage());
        assertFalse(fired.stream().anyMatch(e -> e instanceof PermissionEvent || e instanceof MultiPermissionEvent));
    }

    private static CodexAppServerHandler handler(List<AiProcessEvent> fired, McpHookServer server) {
        AiProcessEventListener listener = event -> {
            fired.add(event);
            if (event instanceof PermissionEvent permission) {
                permission.response().complete(PermissionDecision.allowed());
            }
            if (event instanceof MultiPermissionEvent multi) {
                multi.response().complete(PermissionDecision.allowed());
            }
            if (event instanceof ConfirmEvent confirm) {
                confirm.response().complete(PermissionDecision.allowed());
            }
        };
        return new CodexAppServerHandler(SESSION, listener, () -> {
                                 }, () -> server);
    }

    private static JsonObject change(String path, String kind, String diff) {
        JsonObject change = new JsonObject();
        change.addProperty("path", path);
        JsonObject changeKind = new JsonObject();
        changeKind.addProperty("type", kind);
        change.add("kind", changeKind);
        change.addProperty("diff", diff);
        return change;
    }

    private static JsonObject started(String itemId, List<JsonObject> changes) {
        JsonArray array = new JsonArray();
        changes.forEach(array::add);
        JsonObject item = new JsonObject();
        item.addProperty("id", itemId);
        item.addProperty("type", "fileChange");
        item.add("changes", array);
        JsonObject params = new JsonObject();
        params.add("item", item);
        return params;
    }

    private static JsonObject approval(String itemId) {
        JsonObject params = new JsonObject();
        params.addProperty("itemId", itemId);
        return params;
    }
}
