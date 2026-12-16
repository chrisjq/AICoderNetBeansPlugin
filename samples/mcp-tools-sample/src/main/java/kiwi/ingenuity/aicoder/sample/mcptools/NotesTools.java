package kiwi.ingenuity.aicoder.sample.mcptools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.prefs.Preferences;
import org.openide.modules.ModuleInfo;
import org.openide.modules.Modules;

/**
 * Demonstrates a read tool, a reviewed write proposal and a preferences action.
 */
public final class NotesTools extends AiCoderTools {

    private final Preferences preferences;

    public NotesTools() {
        this(null);
    }

    NotesTools(Preferences preferences) {
        this.preferences = preferences;
    }

    @Override
    protected ToolResponse call(ToolRequest request) throws Exception {
        return switch (request.tool()) {
            case "CountLines" -> {
                Path path = request.path("filePath");
                try (var lines = Files.lines(path)) {
                    yield ToolResponse.text(lines.count() + " lines in " + path + " (from the sample notes_CountLines tool)");
                }
            }
            case "AddHeader" -> {
                Path path = request.path("filePath");
                String content = Files.readString(path);
                if (content.isEmpty()) {
                    yield ToolResponse.error("Sample notes_AddHeader tool error: cannot insert a header into an empty file using an edit.");
                }
                yield ToolResponse.edits(ToolResponse.edit(path, content,
                                                           request.string("text") + System.lineSeparator() + content, false));
            }
            case "SaveNote" -> {
                Preferences store = preferences == null ? Preferences.userNodeForPackage(NotesTools.class) : preferences;
                int number = store.getInt("noteCount", 0) + 1;
                store.put("note." + number, request.string("note"));
                store.putInt("noteCount", number);
                yield ToolResponse.text("Saved note " + number + " (from the sample notes_SaveNote action tool)");
            }
            default ->
                ToolResponse.error("Sample NotesTools handler error: unknown tool: " + request.tool());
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
