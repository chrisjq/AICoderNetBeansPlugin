package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible;

import com.google.gson.JsonObject;
import java.util.Map;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolResult;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleMcpBridgeTest {

    @Test
    void aToolNameNoneOfTheBuiltInOrExternalToolsHasIsRefused() {
        OpenAiCompatibleMcpBridge bridge = new OpenAiCompatibleMcpBridge(null);
        bridge.setSessionCredentials("sid-1", "key-1");

        McpToolResult result = bridge.invokeToolResult("no_such_tool", new JsonObject());

        assertEquals("Error: unknown tool: no_such_tool", result.text());
    }

    @Test
    void anUnapprovedExternalToolNameIsRefusedAsUnknown() {
        OpenAiCompatibleMcpBridge bridge = new OpenAiCompatibleMcpBridge(new TestSession());
        bridge.setSessionCredentials("sid-1", "key-1");

        McpToolResult result = bridge.invokeToolResult("notes_ReadNote", new JsonObject());

        assertEquals("Error: unknown tool: notes_ReadNote", result.text());
    }

    private static final class TestSession extends AbstractAiSession {

        private final AiSessionSettings settings = new AiSessionSettings();

        private TestSession() {
            super(AiSession.create(null, AiTypeEnum.OPENAI_COMPATIBLE));
        }

        @Override
        public String getId() {
            return "bridge-test-session";
        }

        @Override
        public AiProcessEventListener getAiProcessEventListener() {
            return null;
        }

        @Override
        public AiSessionSettings getSettings() {
            return settings;
        }

        @Override
        public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
            return Map.of();
        }
    }
}
