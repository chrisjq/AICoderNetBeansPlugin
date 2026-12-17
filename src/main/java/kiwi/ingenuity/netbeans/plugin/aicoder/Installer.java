package kiwi.ingenuity.netbeans.plugin.aicoder;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.MissingResourceException;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.SwingUtilities;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.BackendExecutors;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.debuglog.BackendDebugLogWriter;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.idlewatch.IdleWatcherRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude.ClaudeAiMcpRegistrar;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude.ClaudeExecutableLocator;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.claude.ClaudeLegacyHookCleanup;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.grok.GrokAiMcpRegistrar;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.grok.GrokExecutableLocator;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.pi.extension.PiExtensionFiles;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.mail.AiSessionInboxBroker;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ui.AiTopComponent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.locking.LockManager;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpServerRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tempfile.TempFileRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.build.BuildQueue;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.build.SessionBuildNotifier;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.ui.SessionPickerOperations;
import kiwi.ingenuity.netbeans.plugin.aicoder.ui.TemplatePanel;
import org.openide.modules.ModuleInstall;
import org.openide.util.NbBundle;
import org.openide.util.NbPreferences;
import org.openide.util.RequestProcessor;
import org.openide.windows.TopComponent;

public class Installer extends ModuleInstall {

    private static final Logger LOG = Logger.getLogger(Installer.class.getName());

    public static final String VERSION;

    /**
     * Project homepage, filtered in from the pom's {@code <url>} so it cannot drift from the one the built nbm
     * advertises. Blank rather than null if the resource is missing, so callers can test it without a null check.
     */
    public static final String HOMEPAGE;

    static {
        String v = "unknown";
        String home = "";
        try (InputStream is = Installer.class.getResourceAsStream(
                "/kiwi/ingenuity/netbeans/plugin/aicoder/version.properties")) {
            if (is != null) {
                Properties p = new Properties();
                p.load(is);
                v = p.getProperty("version", "unknown");
                home = p.getProperty("homepage", "");
            }
        }
        catch (Exception ignored) {
        }
        VERSION = v;
        HOMEPAGE = home;
    }

    /**
     * Release page for exactly this build, derived from {@link #HOMEPAGE} and {@link #VERSION} rather than stored, so a
     * version bump cannot leave it pointing at an older release.
     * <p>
     * Only a guess at a URL: the tag is created when a release is published, so a build made between releases - or any
     * build where the version could not be read - has no page to link to. Returns blank in that case, and callers
     * should say the link may not exist rather than promise it resolves.
     */
    public static String releaseUrl() {
        if (HOMEPAGE.isBlank() || VERSION.isBlank() || "unknown".equals(VERSION)) {
            return "";
        }
        String base = HOMEPAGE.endsWith("/") ? HOMEPAGE.substring(0, HOMEPAGE.length() - 1) : HOMEPAGE;
        return base + "/releases/tag/v" + VERSION;
    }

    /**
     * Source tree at this build's tag. Blank when the version is unavailable.
     */
    public static String versionTreeUrl() {
        if (HOMEPAGE.isBlank() || VERSION.isBlank() || "unknown".equals(VERSION)) {
            return "";
        }
        String base = HOMEPAGE.endsWith("/") ? HOMEPAGE.substring(0, HOMEPAGE.length() - 1) : HOMEPAGE;
        return base + "/tree/v" + VERSION;
    }

    /**
     * The plugin's display name, read from the same bundle key the Plugin Manager shows, so the two cannot disagree.
     * <p>
     * Falls back rather than propagating: {@link NbBundle} throws when a key is absent, and a build that dropped this
     * one would take out every panel that shows the name for the sake of a caption.
     */
    public static String displayName() {
        try {
            return NbBundle.getMessage(Installer.class, "OpenIDE-Module-Name");
        }
        catch (MissingResourceException ex) {
            LOG.log(Level.WARNING, "OpenIDE-Module-Name missing from the bundle; falling back to the short name", ex);
            return StringConst.PLUGIN_NAME;
        }
    }

    @Override
    public void restored() {
        LOG.log(Level.INFO, StringConst.PLUGIN_NAME + " plugin v{0} activated. Use Tools > AI Coder to open the panel.", VERSION);
        BuildQueue.getInstance().setCompletionListener(new SessionBuildNotifier());
        RequestProcessor.getDefault().post(() -> {
            ClaudeLegacyHookCleanup.runOnce();
            if (!NbPreferences.forModule(ClaudeAiMcpRegistrar.class).getBoolean("legacyClaudeMcpRemoved", false)) {
                new ClaudeAiMcpRegistrar(null, ClaudeExecutableLocator.locate()).removeMcpEndpoint();
            }
            if (!NbPreferences.forModule(GrokAiMcpRegistrar.class).getBoolean("legacyGrokMcpRemoved", false)) {
                new GrokAiMcpRegistrar(null, GrokExecutableLocator.locate()).removeMcpEndpoint();
            }
        });
        try {
            ExternalToolRegistry.getDefault().start();
        }
        catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not start the external MCP tool registry at startup", e);
        }
        // No pi session can be running yet at plugin startup, so any file here was left behind by a
        // crash or kill — see PiExtensionFiles' class javadoc.
        try {
            PiExtensionFiles.sweepAtStartup();
        }
        catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Error sweeping leftover pi extension files at startup", e);
        }
    }

    @Override
    public void uninstalled() {
        ClaudeLegacyHookCleanup.onUninstall();
        shutdownPluginState();
    }

    /**
     * Called when the IDE itself is shutting down (module stays installed) — as opposed to {@link #uninstalled()},
     * which fires only when the user disables/uninstalls the plugin via the Plugins manager and NEVER on a normal exit.
     * Runs the same teardown either way: closing every open AI session releases its live process/MCP-scope/listener
     * state (and, via {@code componentClosed}, sweeps its temp dir), and {@link TempFileRegistry#cleanupAll()} catches
     * anything not tied to a still-open session. Persisted session data (sessions.json, history) is untouched by either
     * path — only live state and registry-owned temp directories are cleaned up.
     */
    @Override
    public void close() {
        shutdownPluginState();
    }

    private void shutdownPluginState() {
        try {
            if (SwingUtilities.isEventDispatchThread()) {
                closeAiTopComponents();
            }
            else {
                SwingUtilities.invokeAndWait(this::closeAiTopComponents);
            }
        }
        catch (Exception ex) {
            LOG.log(Level.WARNING, "Error closing AI top components", ex);
        }
        finally {
            // Let queued history/session saves land inside a bounded window, then
            // release the persist threads so a disabled module's classloader can be
            // collected instead of being pinned by the idle pool.
            AiTopComponent.shutdownPersistExecutor();
            SessionPickerOperations.shutdownExecutor();
            TemplatePanel.shutdownStoreExecutor();
            // Force-stop the MCP server in case any session cleanup was incomplete.
            McpServerRegistry.stopAll();
            AiSessionInboxBroker.getInstance().shutdownNotifier();
            AiSessionInboxBroker.getInstance().shutdownSweeper();
            LockManager.getInstance().shutdown();
            BackendDebugLogWriter.drain(BackendDebugLogWriter.shutdownDrainBound());
            BackendExecutors.shutdown();
            // The AI tabs were closed above, so every TARGET_CLOSED notice has already gone out; now the idle-watcher
            // scheduler can be torn down explicitly so a disabled module's classloader is not pinned by its thread.
            try {
                IdleWatcherRegistry.getInstance().shutdown();
            }
            catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Error shutting down the idle watcher registry", e);
            }
            // Same reasoning as the idle-watcher shutdown above: every AI tab is closed by now, so no pi
            // session can still be using its extension file.
            try {
                PiExtensionFiles.deleteAll();
            }
            catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Error deleting pi extension files at shutdown", e);
            }
            AiTypeRegistry.shutdownLifecycles();
            TempFileRegistry.cleanupAll();
        }
    }

    private void closeAiTopComponents() {
        for (TopComponent tc : new ArrayList<>(TopComponent.getRegistry().getOpened())) {
            if (tc instanceof AiTopComponent && tc.isOpened()) {
                tc.close();
            }
        }
    }
}
