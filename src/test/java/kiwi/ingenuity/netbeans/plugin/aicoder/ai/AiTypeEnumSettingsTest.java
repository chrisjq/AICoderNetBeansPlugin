package kiwi.ingenuity.netbeans.plugin.aicoder.ai;

import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude.settings.ClaudeSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.githubcopilot.settings.GithubCopilotSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.grok.settings.GrokSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.opencode.settings.OpenCodeSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiModelSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class AiTypeEnumSettingsTest {

    @Test
    void claudeCreatesClaudeSessionSettings() {
        assertTrue(AiTypeEnum.CLAUDE.createDefaultSettings() instanceof ClaudeSessionSettings);
    }

    @Test
    void grokCreatesGrokSessionSettings() {
        assertTrue(AiTypeEnum.GROK.createDefaultSettings() instanceof GrokSessionSettings);
    }

    @Test
    void githubCopilotCreatesGithubCopilotSessionSettings() {
        assertTrue(AiTypeEnum.GitHubCoPilot.createDefaultSettings() instanceof GithubCopilotSessionSettings);
    }

    @Test
    void everyTypeCreatesModelSettingsWithNoModelPicked() {
        for (AiTypeEnum type : AiTypeEnum.values()) {
            AiSessionSettings settings = type.createDefaultSettings();
            assertTrue(settings instanceof AiModelSessionSettings,
                       type + " should create model-capable settings");
            assertNull(((AiModelSessionSettings) settings).model(),
                       type + " default settings should not pre-pick a model");
        }
    }

    @Test
    void newSessionLeavesGenericValuesForConfigTemplate() {
        AiSession session = AiSession.create(null, AiTypeEnum.CLAUDE);
        AiSessionSettings settings = session.settings();

        assertNull(settings.maxHistory());
        assertNull(settings.saveHistory());
        assertNull(settings.restrictToProjectFiles());
        assertNull(settings.allowInterAiComms());
        assertNull(settings.autoNotifyInbox());
        assertNull(settings.allowImportantMessages());
        assertNull(settings.allowIdleWatcherTimer());
        assertNull(settings.mcpSteering());
        assertNull(settings.autoAccept());
        assertNull(settings.allowWebRequests());
        assertNull(settings.allowDatabaseAccess());
        assertNull(settings.allowGitAccess());
        assertNull(settings.databaseRowLimit());
        assertNull(settings.enableClipboardAccess());
    }

    @Test
    void eachCallCreatesAFreshInstance() {
        assertNotSame(AiTypeEnum.CLAUDE.createDefaultSettings(),
                      AiTypeEnum.CLAUDE.createDefaultSettings());
    }

    /**
     * Grok's mail interrupt delivers through the same shared AbstractAcpProcessManager.interruptMail() OpenCode uses —
     * session/cancel ends the turn to deliver it (live-confirmed: an important mail interrupts Grok mid-turn). A
     * regression back to AFTER_TURN would silently tell senders important=true does nothing for Grok, when it does.
     */
    @Test
    void grokReportsAbortsTurnMailDelivery() {
        assertEquals(MailDeliveryTimingEnum.ABORTS_TURN, AiTypeEnum.GROK.mailDeliveryTiming());
    }

    @Test
    void openCodeCreatesOpenCodeSessionSettings() {
        assertTrue(AiTypeEnum.OPENCODE.createDefaultSettings() instanceof OpenCodeSessionSettings);
    }

}
