package kiwi.ingenuity.netbeans.plugin.aicoder;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class FeatureEnumTest {

    @Test
    void externalMcpToolsIsEnabledByDefault() {
        assertTrue(FeatureEnum.EXTERNAL_MCP_TOOLS.isEnabled());
    }
}
