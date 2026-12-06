package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import java.nio.file.Path;
import java.util.List;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.SessionPersistenceManager;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * The tools that modify a file (ReformatFile, OrganiseImports, FixImports, OrganiseMembers, RenameSymbol,
 * ChangeMethodSignature, InlineVariable and MoveClass) gate each file they change with
 * {@link McpHookServer#isFileWritable}. Running those tools needs the live IDE, so this test pins the gate decision
 * they now depend on: the session index at the root of the persistence directory is readable, and the write check still
 * refuses it.
 */
class WriteGateForFileToolsTest {

    private static final String SESSION = "write-gate-test";

    @Test
    void theWriteGateRefusesTheSessionIndexThatTheReadCheckAllows() {
        McpHookServer server = new McpHookServer(0);
        server.registerSession(SESSION, AiTypeEnum.CLAUDE, List.of(), false);
        Path sessionsIndex = SessionPersistenceManager.defaultBaseDir().resolve("sessions.json");

        assertTrue(McpHookServer.isFileAccessible(server, SESSION, sessionsIndex.toString()));
        assertFalse(McpHookServer.isFileWritable(server, SESSION, sessionsIndex.toString()));
    }
}
