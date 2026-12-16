package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible;

import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.AiMcpRegistrar;

public class OpenAiCompatibleMcpRegistrar extends AiMcpRegistrar {

    public OpenAiCompatibleMcpRegistrar(String sessionId) {
        this(sessionId, AiTypeEnum.OPENAI_COMPATIBLE);
    }

    public OpenAiCompatibleMcpRegistrar(String sessionId, AiTypeEnum type) {
        super(sessionId, type);
    }

    @Override
    public void removeMcpEndpoint() {
    }

    @Override
    public boolean registerHooks(String serverBaseUrl) {
        return true;
    }

    @Override
    public void unregisterHooks() {
    }
}
