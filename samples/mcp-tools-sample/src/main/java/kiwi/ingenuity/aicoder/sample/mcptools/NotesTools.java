package kiwi.ingenuity.aicoder.sample.mcptools;

import java.nio.file.Files;
import java.nio.file.Path;
import org.openide.modules.ModuleInfo;
import org.openide.modules.Modules;

/**
 * Demonstrates a read tool and a reviewed write proposal.
 */
public final class NotesTools extends AiCoderTools {

    public NotesTools() {
    }

    @Override
    protected ToolResponse call(ToolRequest request) throws Exception {
        Path path = request.path("filePath");
        return switch (request.tool()) {
            case "CountLines" -> {
                try (var lines = Files.lines(path)) {
                    yield ToolResponse.text(Long.toString(lines.count()));
                }
            }
            case "AddHeader" -> {
                String content = Files.readString(path);
                if (content.isEmpty()) {
                    yield ToolResponse.error("Cannot insert a header into an empty file using an edit.");
                }
                yield ToolResponse.edits(ToolResponse.edit(path, content,
                                                           request.string("text") + System.lineSeparator() + content, false));
            }
            default ->
                ToolResponse.error("Unknown tool: " + request.tool());
        };
    }

    /**
     * Lets an optional UI hide integrations when AI Coder is absent.
     */
    public static boolean isAiCoderEnabled() {
        ModuleInfo module = Modules.getDefault().findCodeNameBase("kiwi.ingenuity.aicoder.AiCoderNetbeansPlugin");
        return module != null && module.isEnabled();
    }
}
