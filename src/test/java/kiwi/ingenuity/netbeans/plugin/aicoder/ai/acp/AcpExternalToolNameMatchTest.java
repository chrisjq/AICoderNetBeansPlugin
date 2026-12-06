package kiwi.ingenuity.netbeans.plugin.aicoder.ai.acp;

import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.StringConst;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link AbstractAcpClientHandler#matchesExternalTool}: an enabled external tool is ours only under the two
 * prefixes our own tools get, never by its bare wire name, and never when another server offers the same name.
 */
class AcpExternalToolNameMatchTest {

    private static final Set<String> ENABLED = Set.of("demo_read");

    @Test
    void anEnabledExternalToolMatchesUnderTheQualifiedMcpName() {
        assertTrue(AbstractAcpClientHandler.matchesExternalTool(
                McpToolEnum.mcpQualifiedName("demo_read"), ENABLED));
    }

    @Test
    void anEnabledExternalToolMatchesUnderGrokBareServerForm() {
        assertTrue(AbstractAcpClientHandler.matchesExternalTool(
                StringConst.PLUGIN_ID + "__demo_read", ENABLED));
    }

    @Test
    void aBareWireNameDoesNotMatch() {
        assertFalse(AbstractAcpClientHandler.matchesExternalTool("demo_read", ENABLED));
    }

    @Test
    void aForeignServerOfferingTheSameNameDoesNotMatch() {
        assertFalse(AbstractAcpClientHandler.matchesExternalTool("othersrv__demo_read", ENABLED));
    }

    @Test
    void aToolThatIsNotEnabledDoesNotMatch() {
        assertFalse(AbstractAcpClientHandler.matchesExternalTool(
                McpToolEnum.mcpQualifiedName("demo_write"), ENABLED));
    }

    @Test
    void withNoEnabledExternalToolsNothingExternalMatches() {
        assertFalse(AbstractAcpClientHandler.matchesExternalTool(
                McpToolEnum.mcpQualifiedName("demo_read"), Set.of()));
    }
}
