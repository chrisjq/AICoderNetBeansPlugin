package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude;

import java.util.LinkedHashSet;
import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.StringConst;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link ClaudeAiProcessManager#externalAllowedTools}: the enabled external wire names go into
 * {@code --allowedTools} under the same MCP server prefix the built-in tools get.
 */
class ClaudeExternalAllowedToolsTest {

    @Test
    void anEnabledWireNameIsQualifiedWithThePluginMcpPrefix() {
        assertEquals(",mcp__" + StringConst.PLUGIN_ID + "__demo_read",
                     ClaudeAiProcessManager.externalAllowedTools(Set.of("demo_read")));
    }

    @Test
    void nothingEnabledAddsNothingToAllowedTools() {
        assertEquals("", ClaudeAiProcessManager.externalAllowedTools(Set.of()));
        assertEquals("", ClaudeAiProcessManager.externalAllowedTools(null));
    }

    @Test
    void onlyTheNamesThatWerePassedInAreAllowed() {
        Set<String> enabled = new LinkedHashSet<>();
        enabled.add("demo_read");

        String names = ClaudeAiProcessManager.externalAllowedTools(enabled);

        assertTrue(names.contains(",mcp__" + StringConst.PLUGIN_ID + "__demo_read"));
        assertFalse(names.contains("demo_write"));
    }
}
