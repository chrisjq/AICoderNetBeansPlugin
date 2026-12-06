package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.files;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpArgumentException;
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
 * Replaces an exact string in a file, routed through the NetBeans Accept/Reject diff panel (PermissionEvent) before
 * applying. Used so GitHub Copilot edits go through the same review UX — Copilot's native {@code edit} tool is excluded
 * via {@code GithubCopilotProcessManager.EXCLUDED_NATIVE_TOOLS}, so this is the only route its edits can take.
 *
 * <p>
 * Locks the target file (not a global lock — see usesOwnFileLocking()) only around the write itself, after the user's
 * Accept/Reject decision has already been made — never while the diff panel is open. A stale review is still caught:
 * oldString must match the file's exact current content, so a change made while the diff was open causes the write to
 * refuse rather than silently overwrite it. A different file being edited concurrently is unaffected.
 */
public class ApplyEditTool extends AbstractActionTool {

    public ApplyEditTool() {
        super(McpSectionEnum.UI_FILES,
              McpToolEnum.APPLY_EDIT.toolName(),
              "Replaces an exact string in a file, showing the change in the user's Accept/Reject diff panel. " + McpToolPropertyEnum.OLD_STRING.key() + " must match the source exactly, including indentation and without the line-number gutter that " + McpToolEnum.GET_FILE_CONTENT.toolName() + " adds.",
              McpToolEnum.APPLY_EDIT.toolName() + " -> replaces " + McpToolPropertyEnum.OLD_STRING.key() + " with " + McpToolPropertyEnum.NEW_STRING.key() + " in a file via the diff panel; " + McpToolPropertyEnum.OLD_STRING.key() + " must match exactly");
    }

    @Override
    public JsonObject schema(Set<McpInstructionOptionEnum> options) {
        JsonObject tool = new JsonObject();
        tool.addProperty(ToolSchemaKeyEnum.NAME.key(), McpToolEnum.APPLY_EDIT.toolName());
        tool.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "Replaces an exact string in a file, showing the change in the user's Accept/Reject diff panel. " + McpToolPropertyEnum.OLD_STRING.key() + " must match the source exactly, including indentation and without the line-number gutter that " + McpToolEnum.GET_FILE_CONTENT.toolName() + " adds.");
        JsonObject schema = new JsonObject();
        schema.addProperty(ToolSchemaKeyEnum.TYPE.key(), "object");
        JsonObject props = new JsonObject();
        JsonObject fp = new JsonObject();
        fp.addProperty(ToolSchemaKeyEnum.TYPE.key(), "string");
        fp.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "Absolute path of the file to edit.");
        props.add(McpToolPropertyEnum.FILE_PATH.key(), fp);
        JsonObject os = new JsonObject();
        os.addProperty(ToolSchemaKeyEnum.TYPE.key(), "string");
        os.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "The exact text to replace, matched byte-for-byte. Strip the line-number gutter if copied from " + McpToolEnum.GET_FILE_CONTENT.toolName() + ".");
        props.add(McpToolPropertyEnum.OLD_STRING.key(), os);
        JsonObject ns = new JsonObject();
        ns.addProperty(ToolSchemaKeyEnum.TYPE.key(), "string");
        ns.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "The replacement text.");
        props.add(McpToolPropertyEnum.NEW_STRING.key(), ns);
        JsonObject ra = new JsonObject();
        ra.addProperty(ToolSchemaKeyEnum.TYPE.key(), "boolean");
        ra.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "Replace every occurrence of " + McpToolPropertyEnum.OLD_STRING.key()
                       + " rather than only the first. Default false.");
        props.add(McpToolPropertyEnum.REPLACE_ALL.key(), ra);
        JsonObject ec = new JsonObject();
        ec.addProperty(ToolSchemaKeyEnum.TYPE.key(), "integer");
        ec.addProperty(ToolSchemaKeyEnum.MINIMUM.key(), 0);
        ec.addProperty(ToolSchemaKeyEnum.DESCRIPTION.key(), "Assert that " + McpToolPropertyEnum.OLD_STRING.key()
                       + " occurs exactly this many times; if not, nothing is changed and the actual count is reported. Omit for no assertion.");
        props.add(McpToolPropertyEnum.EXPECTED_COUNT.key(), ec);
        schema.add(ToolSchemaKeyEnum.PROPERTIES.key(), props);
        JsonArray req = new JsonArray();
        req.add(McpToolPropertyEnum.FILE_PATH.key());
        req.add(McpToolPropertyEnum.OLD_STRING.key());
        req.add(McpToolPropertyEnum.NEW_STRING.key());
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
    public String handle(ToolRequestArguments args, AbstractAiSession session) throws McpArgumentException {
        String filePath = args.str(McpToolPropertyEnum.FILE_PATH.key());
        String oldString = args.str(McpToolPropertyEnum.OLD_STRING.key());
        String newString = args.str(McpToolPropertyEnum.NEW_STRING.key());
        boolean replaceAll = args.bool(McpToolPropertyEnum.REPLACE_ALL.key());
        // -1 is the internal "omitted" sentinel RefactoringProvider.applyEdit reads as "no assertion" — kept
        // distinct from anything the caller actually supplied, so a caller passing -1 cannot use it to disable
        // the assertion it just asked for.
        boolean expectedCountGiven = args.has(McpToolPropertyEnum.EXPECTED_COUNT.key());
        int expectedCountArg = expectedCountGiven ? args.intOr(McpToolPropertyEnum.EXPECTED_COUNT.key(), 0) : -1;
        if (expectedCountGiven && expectedCountArg < 0) {
            return "Error: " + McpToolPropertyEnum.EXPECTED_COUNT.key() + " must be 0 or greater, got " + expectedCountArg;
        }
        int expectedCount = expectedCountArg;
        return ReviewedWrite.edit(McpServerRegistry.getServer(), session, filePath,
                                  oldString, newString, replaceAll, expectedCount, true, false);
    }
}
