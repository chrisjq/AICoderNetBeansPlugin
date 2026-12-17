package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible;

import com.google.gson.JsonObject;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.AbstractMcpBridge;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpArgumentException;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpServerRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpToolInvoker;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolAccess;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolResult;

/**
 * MCP bridge used by the OpenAI-compatible backend. Tool results keep their images, which the turn loop sends to the
 * model when it can view them.
 */
public final class OpenAiCompatibleMcpBridge extends AbstractMcpBridge {

    private final AbstractAiSession session;

    public OpenAiCompatibleMcpBridge(AbstractAiSession session) {
        super(AiTypeEnum.OPENAI_COMPATIBLE);
        this.session = session;
    }

    @Override
    protected String executeTool(String toolName, JsonObject argsWithAuth) {
        return executeToolResult(toolName, argsWithAuth).text();
    }

    @Override
    protected McpToolResult executeToolResult(String toolName, JsonObject argsWithAuth) {
        McpToolEnum tool = McpToolEnum.of(toolName);
        if (tool == null) {
            return externalResult(toolName, argsWithAuth);
        }
        if (session == null) {
            return McpToolResult.text("Error: OpenAI Compatible session not bound");
        }
        McpToolInterface handler = session.getMcpToolHandlers().get(tool);
        if (handler == null) {
            return McpToolResult.text("Error: unhandled tool: " + toolName);
        }
        if (!McpToolAccess.isToolEnabled(session.getSettings(), tool, handler)) {
            return McpToolResult.text("Error: " + McpToolAccess.unavailableMessage(session.getSettings(), tool, handler));
        }
        try {
            return McpToolInvoker.invokeResult(tool, handler, argsWithAuth, session);
        }
        catch (McpArgumentException ex) {
            return McpToolResult.text("Error: " + ex.getMessage());
        }
    }

    /**
     * An external tool, found and run only through {@link ExternalToolCatalog}, which applies every gate. The session
     * credentials are removed first: an external handler never receives them.
     */
    private McpToolResult externalResult(String toolName, JsonObject argsWithAuth) {
        if (session == null || ExternalToolCatalog.find(session, toolName) == null) {
            String refusal = session == null ? null : ExternalToolCatalog.refusalMessage(toolName);
            return McpToolResult.text(refusal != null ? "Error: " + refusal : "Error: unknown tool: " + toolName);
        }
        McpHookServer server = McpServerRegistry.getServer();
        if (server == null) {
            return McpToolResult.text("Error: the plugin MCP server is not running");
        }
        argsWithAuth.remove(McpToolPropertyEnum.SESSION_ID.key());
        argsWithAuth.remove(McpToolPropertyEnum.SECRET_KEY.key());
        return McpToolResult.text(ExternalToolCatalog.call(server, session, toolName, argsWithAuth));
    }
}
