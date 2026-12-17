package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible.ui;

import java.time.Duration;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.debuglog.BackendDebugLogWriter;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible.settings.OpenAiCompatiblePluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.test.GuiTest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.ResourceLock;

@GuiTest
@ResourceLock("aicoder-debuglog")
class OpenAiCompatiblePluginAdvancedPanelDrainBoundTest {

    @Test
    @Timeout(10)
    void savingSetsTheShutdownDrainBoundFromTheSavedSeconds() {
        long savedSeconds = OpenAiCompatiblePluginSettings.getDebugLogDrainSeconds();
        Duration savedBound = BackendDebugLogWriter.shutdownDrainBound();
        try {
            OpenAiCompatiblePluginSettings.setDebugLogDrainSeconds(7);
            OpenAiCompatiblePluginAdvancedPanel panel = new OpenAiCompatiblePluginAdvancedPanel();
            panel.load();

            panel.store();

            assertEquals(Duration.ofSeconds(7), BackendDebugLogWriter.shutdownDrainBound());
        }
        finally {
            OpenAiCompatiblePluginSettings.setDebugLogDrainSeconds(savedSeconds);
            BackendDebugLogWriter.setShutdownDrainBound(savedBound);
        }
    }
}
