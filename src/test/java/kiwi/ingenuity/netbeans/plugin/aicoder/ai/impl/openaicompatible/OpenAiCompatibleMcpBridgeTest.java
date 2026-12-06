package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible;

import com.google.gson.JsonObject;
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
}
