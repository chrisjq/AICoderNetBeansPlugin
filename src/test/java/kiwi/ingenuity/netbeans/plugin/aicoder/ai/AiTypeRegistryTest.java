package kiwi.ingenuity.netbeans.plugin.aicoder.ai;

import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.pi.PiAiImplementation;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import org.junit.jupiter.api.Test;

class AiTypeRegistryTest {

    @Test
    void createsPiImplementation() {
        AiTypeRegistry registry = new AiTypeRegistry();
        AiImplementation impl = registry.create(AiTypeEnum.PI, event -> {
                                        }, null);
        assertInstanceOf(PiAiImplementation.class, impl);
    }
}
