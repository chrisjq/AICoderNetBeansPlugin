package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.SessionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class McpHookServerExternalRefusalTest {

    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private McpHookServer server;
    private TestSession session;

    private static final class TestSession extends AbstractAiSession {

        private final String id;
        private final AiSession aiSession;

        TestSession(String id, AiSession aiSession) {
            super(aiSession);
            this.id = id;
            this.aiSession = aiSession;
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
            return new EnumMap<>(McpToolEnum.class);
        }

        @Override
        public AiProcessEventListener getAiProcessEventListener() {
            return null;
        }

        String secret() {
            return aiSession.secret();
        }
    }

    @BeforeEach
    void startServerAndSession() throws Exception {
        server = new McpHookServer(0);
        server.init();
        server.start();
        AiSessionSettings settings = new AiSessionSettings(null, null, true, null, true, null, null, null);
        AiSession aiSession = new AiSession("external-refusal-session", "external-refusal-session", null,
                                            AiTypeEnum.CLAUDE, null, settings, Instant.now(), Instant.now());
        aiSession.setInstructionsLoaded(true);
        session = new TestSession(aiSession.id(), aiSession);
        SessionRegistry.register(session);
    }

    @AfterEach
    void stopServerAndSession() {
        server.stop();
        SessionRegistry.unregister(session);
    }

    @Test
    void unknownExternalToolNameIsRefusedAsUnknown() throws Exception {
        JsonObject response = post("/mcp/claude",
                                   "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"notes_ReadNote\",\"arguments\":{\"sessionId\":\""
                                   + session.getId() + "\",\"secretKey\":\"" + session.secret() + "\"}}}");

        assertFalse(response.has("result"));
        assertEquals(-32601, response.getAsJsonObject("error").get("code").getAsInt());
        assertEquals("Unknown tool: notes_ReadNote", response.getAsJsonObject("error").get("message").getAsString());
    }

    private JsonObject post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(server.getBaseUrl() + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return GSON.fromJson(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body(), JsonObject.class);
    }
}
