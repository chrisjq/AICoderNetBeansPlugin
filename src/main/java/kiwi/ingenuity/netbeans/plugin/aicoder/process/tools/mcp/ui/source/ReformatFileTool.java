package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ui.source;

import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpSectionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpServerRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpToolInvoker;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.AbstractFileTool;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.ToolRequestArguments;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.RefactoringProvider;

public class ReformatFileTool extends AbstractFileTool {

    public ReformatFileTool() {
        super(McpSectionEnum.UI_SOURCE,
              McpToolEnum.REFORMAT_FILE.toolName(),
              "Reformats the specified file using the project's code-style settings, then saves it. Does not open an editor tab.",
              "" + McpToolEnum.REFORMAT_FILE.toolName() + " -> INSTEAD OF manual formatting - applies project code style to a file",
              "" + McpToolEnum.REFORMAT_FILE.toolName() + " - applies project code style to a file");
    }

    @Override
    public boolean usesOwnFileLocking() {
        return true;
    }

    @Override
    public String handle(ToolRequestArguments args, AbstractAiSession session) {
        String fp = args.str(ReformatFileParamEnum.FILE_PATH.key());
        if (fp != null) {
            McpHookServer server = McpServerRegistry.getServer();
            String sessionId = session.getId();
            if (!McpHookServer.isFileWritable(server, sessionId, fp)) {
                return McpHookServer.fileAccessDeniedMessage(server, sessionId, fp);
            }
        }
        if (fp == null || fp.isBlank()) {
            return RefactoringProvider.reformatFile(fp);
        }
        return McpToolInvoker.withFileMutation(session.getId(), Set.of(fp),
                                               () -> RefactoringProvider.reformatFile(fp));
    }
}
