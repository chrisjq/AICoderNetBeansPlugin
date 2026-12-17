package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.SessionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClaudeHookRouteTest {

    @Test
    void unknownClaudeRouteDeniesWritesButRootKeepsNoDecision() throws Exception {
        McpHookServer server = new McpHookServer(0);
        server.init();
        server.start();
        try {
            for (String tool : new String[]{"Edit", "Write", "NotebookEdit", "MultiEdit"}) {
                JsonObject routed = post(server.getBaseUrl() + "/claude-hook/missing-session", tool);
                assertEquals("deny", routed.getAsJsonObject("hookSpecificOutput")
                             .get("permissionDecision").getAsString());
                assertEquals(0, post(server.getBaseUrl() + "/", tool).size());
            }
            assertEquals(0, post(server.getBaseUrl() + "/claude-hook/missing-session", "Read").size());
        }
        finally {
            server.stop();
        }
    }

    @Test
    void knownClaudeRootIsIgnoredButSessionRouteRequestsReview(@TempDir Path project) throws Exception {
        McpHookServer server = new McpHookServer(0);
        server.init();
        server.start();
        String id = "claude-session-test";
        AtomicInteger reviews = new AtomicInteger();
        AiProcessEventListener listener = event -> {
            if (event instanceof PermissionEvent permission) {
                reviews.incrementAndGet();
                permission.response().complete(PermissionDecision.denied("test"));
            }
        };
        AbstractAiSession session = new AbstractAiSession(AiSession.create(null, AiTypeEnum.CLAUDE)) {
            @Override
            public String getId() {
                return id;
            }

            @Override
            public AiProcessEventListener getAiProcessEventListener() {
                return listener;
            }

            @Override
            public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
                return Map.of();
            }
        };
        Path file = project.resolve("file.txt");
        Files.writeString(file, "old");
        SessionRegistry.register(session);
        server.registerSession(id, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        try {
            JsonObject input = new JsonObject();
            input.addProperty("file_path", file.toString());
            input.addProperty("old_string", "old");
            input.addProperty("new_string", "new");
            assertEquals(0, post(server.getBaseUrl() + "/", "Edit", id, input).size());
            assertEquals(0, reviews.get());
            JsonObject routed = post(server.getBaseUrl() + "/claude-hook/" + id, "Edit", "different-native-id", input);
            assertEquals("deny", routed.getAsJsonObject("hookSpecificOutput").get("permissionDecision").getAsString());
            assertEquals(1, reviews.get());
            assertEquals("old", Files.readString(file));
            server.unregisterSession(id);
            JsonObject disposed = post(server.getBaseUrl() + "/claude-hook/" + id, "Edit", id, input);
            assertEquals("deny", disposed.getAsJsonObject("hookSpecificOutput").get("permissionDecision").getAsString());
            assertEquals(1, reviews.get());
        }
        finally {
            SessionRegistry.unregister(id);
            server.unregisterSession(id);
            server.stop();
        }
    }

    private static JsonObject post(String url, String tool) throws Exception {
        return post(url, tool, "unknown", new JsonObject());
    }

    private static JsonObject post(String url, String tool, String sessionId, JsonObject input) throws Exception {
        JsonObject request = new JsonObject();
        request.addProperty("hook_event_name", "PreToolUse");
        request.addProperty("session_id", sessionId);
        request.addProperty("tool_name", tool);
        request.add("tool_input", input);
        HttpRequest http = HttpRequest.newBuilder(URI.create(url))
                .POST(HttpRequest.BodyPublishers.ofString(request.toString())).build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(http, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
