package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import java.util.List;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamType;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptor;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalToolSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class McpToolsDocumentationExternalTest {

    @Test
    void pluginSectionRequiresFeatureSwitchAndApproval() {
        ExternalToolSnapshot snapshot = snapshot("Description");
        assertFalse(McpToolsDocumentation.buildHtml(snapshot, module -> true, false, true).contains("<h2>Plugin tools</h2>"));
        assertFalse(McpToolsDocumentation.buildHtml(snapshot, module -> true, true, false).contains("<h2>Plugin tools</h2>"));
        assertFalse(McpToolsDocumentation.buildHtml(snapshot, module -> false, true, true).contains("<h2>Plugin tools</h2>"));
    }

    @Test
    void approvedRegistrationShowsToolsAndParameters() {
        String html = McpToolsDocumentation.buildHtml(snapshot("Registration details"), module -> true, true, true);
        assertTrue(html.contains("<h2>Plugin tools</h2>"));
        assertTrue(html.contains("Notes — Sample Module (test.module)"));
        assertTrue(html.contains("Registration details"));
        assertTrue(html.contains("notes_ReadNote (read)"));
        assertTrue(html.contains("notes_SaveNote (action)"));
        assertTrue(html.contains("Runs changes outside your files. AI Coder asks before each call (unless auto-accept is on) but cannot preview or undo it."));
        assertTrue(html.contains("Read a note"));
        assertTrue(html.contains("<b>filePath</b> - The file (filePath, required)"));
    }

    @Test
    void thirdPartyHtmlIsEscaped() {
        String html = McpToolsDocumentation.buildHtml(snapshot("<script>alert('x')</script>"),
                                                      module -> true, true, true);
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"));
        assertFalse(html.contains("<script>"));
    }

    private static ExternalToolSnapshot snapshot(String description) {
        ExternalParamSpec parameter = new ExternalParamSpec("filePath", ExternalParamType.FILE_PATH, true, "The file");
        ExternalToolSpec tool = new ExternalToolSpec("ReadNote", "Read a note", ExternalToolKind.READ, List.of(parameter));
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(
                ExternalToolDescriptor.CONTRACT_VERSION, "notes", "Notes", description,
                List.of(tool, new ExternalToolSpec("SaveNote", "Save a note", ExternalToolKind.ACTION, List.of())));
        ExternalRegistrationSnapshot registration = new ExternalRegistrationSnapshot(
                "notes", "notes", "Notes", description, "test.Handler", descriptor, true, null, "");
        ExternalModuleSnapshot module = new ExternalModuleSnapshot(
                "test.module", "Sample Module", "1.0", "1.0", "fp", List.of(registration));
        return new ExternalToolSnapshot(List.of(module));
    }
}
