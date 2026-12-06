package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.files;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpInstructionOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpSectionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpServerRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.AbstractActionTool;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolSchemas;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolRequestArguments;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolSchemaKeyEnum;

/**
 * Writes full file content (creating or overwriting), routed through the NetBeans Accept/Reject diff panel
 * (PermissionEvent) before applying. Used so GitHub Copilot file creation goes through the review UX — Copilot's native
 * {@code create} tool is excluded via {@code GithubCopilotProcessManager.EXCLUDED_NATIVE_TOOLS}, so this is the only
 * route its file creation can take.
 *
 * <p>
 * Locks the target file (not a global lock — see usesOwnFileLocking()) only around the write itself, after the user's
 * Accept/Reject decision has already been made — never while the diff panel is open. A snapshot of the target
 * (existence, size, modified time), taken right after flushing any pending editor change, is rechecked under the lock,
 * so a change made while the diff was open is refused rather than silently overwritten. A different file being edited
 * concurrently is unaffected.
 */
public class WriteFileTool extends AbstractActionTool {

    public WriteFileTool() {
        super(McpSectionEnum.UI_FILES,
              McpToolEnum.WRITE_FILE.toolName(),
              "Create or overwrite a file with the given content. The user approves the change in the NetBeans Accept/Reject diff panel before it is applied.",
              McpToolEnum.WRITE_FILE.toolName() + " -> create/overwrite a file with content; user approves via the NetBeans diff panel");
    }

    @Override
    public JsonObject schema(Set<McpInstructionOptionEnum> options) {
        JsonObject tool = new JsonObject();
        tool.addProperty(ToolSchemaKeyEnum.NAME.key(), McpToolEnum.WRITE_FILE.toolName());
        tool.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "Create or overwrite a file with the given content, showing the change in the user's Accept/Reject diff panel.");
        JsonObject schema = new JsonObject();
        schema.addProperty(ToolSchemaKeyEnum.TYPE.key(), "object");
        JsonObject props = new JsonObject();
        JsonObject fp = new JsonObject();
        fp.addProperty(ToolSchemaKeyEnum.TYPE.key(), "string");
        fp.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "Absolute path of the file to write.");
        props.add(McpToolPropertyEnum.FILE_PATH.key(), fp);
        JsonObject content = new JsonObject();
        content.addProperty(ToolSchemaKeyEnum.TYPE.key(), "string");
        content.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "The full content to write to the file.");
        props.add(McpToolPropertyEnum.CONTENT.key(), content);
        schema.add(ToolSchemaKeyEnum.PROPERTIES.key(), props);
        JsonArray req = new JsonArray();
        req.add(McpToolPropertyEnum.FILE_PATH.key());
        req.add(McpToolPropertyEnum.CONTENT.key());
        schema.add(ToolSchemaKeyEnum.REQUIRED.key(), req);
        tool.add(ToolSchemaKeyEnum.INPUT_SCHEMA.key(), schema);
        return McpToolSchemas.applyCredentialsIfRequested(tool, options);
    }

    @Override
    public boolean isMutating() {
        return true;
    }

    @Override
    public boolean usesOwnFileLocking() {
        return true;
    }

    @Override
    public String handle(ToolRequestArguments args, AbstractAiSession session) {
        String filePath = args.str(McpToolPropertyEnum.FILE_PATH.key());
        String content = args.str(McpToolPropertyEnum.CONTENT.key());
        return ReviewedWrite.write(McpServerRegistry.getServer(), session, filePath, content, true, false);
    }
}
