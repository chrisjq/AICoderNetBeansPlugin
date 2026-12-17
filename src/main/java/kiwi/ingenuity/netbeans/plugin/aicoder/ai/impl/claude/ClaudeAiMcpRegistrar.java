package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.prefs.Preferences;
import kiwi.ingenuity.netbeans.plugin.aicoder.StringConst;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.AiMcpRegistrar;
import org.openide.util.NbPreferences;

/**
 * Claude receives its MCP endpoint and permission hook through per-process arguments.
 */
public class ClaudeAiMcpRegistrar extends AiMcpRegistrar {

    private static final Logger LOG = Logger.getLogger(ClaudeAiMcpRegistrar.class.getName());
    private final String executablePath;

    public ClaudeAiMcpRegistrar(String sessionId, String executablePath) {
        super(sessionId, AiTypeEnum.CLAUDE);
        this.executablePath = executablePath;
    }

    @Override
    public void removeMcpEndpoint() {
        if (executablePath == null || executablePath.isBlank()) {
            return;
        }
        synchronized (ClaudeAiMcpRegistrar.class) {
            Preferences prefs = NbPreferences.forModule(ClaudeAiMcpRegistrar.class);
            if (!prefs.getBoolean("legacyClaudeMcpRemoved", false)) {
                if (runCommand(3, "mcp", "remove", "--scope", "user", StringConst.PLUGIN_ID) >= 0) {
                    prefs.putBoolean("legacyClaudeMcpRemoved", true);
                }
            }
        }
    }

    @Override
    public boolean registerHooks(String serverBaseUrl) {
        return true;
    }

    @Override
    public void unregisterHooks() {
        // The hook is configured per process.
    }

    private int runCommand(int timeoutSeconds, String... args) {
        if (executablePath == null) {
            return -1;
        }
        Process process = null;
        try {
            List<String> cmd = ClaudeExecutableLocator.buildHostCommand(executablePath, args);
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = pb.start();
            boolean done = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!done) {
                return -1;
            }
            return process.exitValue();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
        catch (Exception e) {
            LOG.log(Level.FINE, "MCP command error", e);
            return -1;
        }
        finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

}
