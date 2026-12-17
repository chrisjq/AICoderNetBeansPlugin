package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.grok;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.util.NbPreferences;

class GrokAiMcpRegistrarTest {

    @TempDir
    Path tempDir;

    @BeforeEach
    void clearLegacyCleanupFlag() {
        NbPreferences.forModule(GrokAiMcpRegistrar.class).remove("legacyGrokMcpRemoved");
    }

    @Test
    void removeCleansLegacyGlobalMcpEntry() throws Exception {
        Path marker = tempDir.resolve("invocation.txt");
        Path executable = writeExecutable("grok.sh", "#!/bin/sh\nprintf '%s\\n' \"$*\" > \"" + marker + "\"\n");
        GrokAiMcpRegistrar registrar = new GrokAiMcpRegistrar("session-1", executable.toString());

        registrar.removeMcpEndpoint();

        assertTrue(Files.exists(marker), "removeMcpEndpoint must invoke Grok cleanup");
        String args = Files.readString(marker, StandardCharsets.UTF_8);
        assertTrue(args.contains("mcp remove"), args);
        assertTrue(args.contains("aicoder-nb-ki-plugin"), args);
    }

    @Test
    void twoSuccessfulRemovesInvokeTheCleanupOnlyOnce() throws Exception {
        Path marker = tempDir.resolve("invocations.txt");
        Path executable = writeExecutable("grok.sh",
                                          "#!/bin/sh\nprintf '%s\\n' \"$*\" >> \"" + marker + "\"\n");
        GrokAiMcpRegistrar registrar = new GrokAiMcpRegistrar("session-1", executable.toString());

        registrar.removeMcpEndpoint();
        registrar.removeMcpEndpoint();

        assertTrue(Files.exists(marker), "the first removeMcpEndpoint must invoke Grok cleanup");
        assertEquals(1, Files.readAllLines(marker, StandardCharsets.UTF_8).size(),
                     "the second removeMcpEndpoint must not repeat a cleanup that already succeeded");
    }

    @Test
    void aNonZeroCleanupExitIsTreatedAsCompleted() throws Exception {
        Path marker = tempDir.resolve("invocations.txt");
        Path executable = writeExecutable("grok.sh",
                                          "#!/bin/sh\nprintf '%s\\n' \"$*\" >> \"" + marker + "\"\nexit 1\n");
        GrokAiMcpRegistrar registrar = new GrokAiMcpRegistrar("session-1", executable.toString());

        registrar.removeMcpEndpoint();
        registrar.removeMcpEndpoint();

        assertEquals(1, Files.readAllLines(marker, StandardCharsets.UTF_8).size(),
                     "a non-zero exit code means the cleanup ran to completion and must not be retried");
    }

    @Test
    void aCleanupThatCouldNotRunIsRetried() throws Exception {
        Path missingExecutable = tempDir.resolve("missing-grok.sh");
        GrokAiMcpRegistrar failedRegistrar = new GrokAiMcpRegistrar("session-1", missingExecutable.toString());

        failedRegistrar.removeMcpEndpoint();

        Path marker = tempDir.resolve("invocations.txt");
        Path executable = writeExecutable("grok.sh",
                                          "#!/bin/sh\nprintf '%s\\n' \"$*\" >> \"" + marker + "\"\n");
        GrokAiMcpRegistrar retryRegistrar = new GrokAiMcpRegistrar("session-2", executable.toString());

        retryRegistrar.removeMcpEndpoint();

        assertTrue(Files.exists(marker), "a cleanup that could not run must be retried");
        assertEquals(1, Files.readAllLines(marker, StandardCharsets.UTF_8).size(),
                     "the retry must invoke the cleanup command");
    }

    private Path writeExecutable(String name, String content) throws Exception {
        Path executable = tempDir.resolve(name);
        Files.writeString(executable, content, StandardCharsets.UTF_8);
        assertTrue(executable.toFile().setExecutable(true), "test executable must be runnable");
        return executable;
    }
}
