package kiwi.ingenuity.netbeans.plugin.aicoder.ai.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Window;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.filechooser.FileFilter;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiImplementation;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiSessionHost;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypePropertyBus;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ContextProvider;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ExecutablePrompter;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.MailDeliveryTimingEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.TerminalLaunch;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.AiInboxMessageEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.AiPropertyEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.AiPropertyListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.AskUserQuestionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.ConfirmEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.McpSteeringRefusalEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.MultiPermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.MultiPermissionItem;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PolicyRefusalEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.StatusEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.SystemNotificationEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.TextDeltaEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.ToolUseEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.TurnCompleteEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.TurnEndReason;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.idlewatch.IdleWatcherRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.mail.AiSessionInboxBroker;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.notification.AbstractNotification;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.notification.DeliverIncomingMessageNotification;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.notification.NotificationTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.permission.MultiPermissionReview;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSessionCallback;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.InterruptTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.PolicyRefusalBudget;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.SessionInstructionsDeliveryEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ui.events.AiInfoBarListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ui.events.DiffDecisionListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.events.GlobalPropertyBus;
import kiwi.ingenuity.netbeans.plugin.aicoder.events.SessionLifecycleListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.events.SessionLifecycleSource;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.PromptHistory;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.SessionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessImplEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpInstructionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tempfile.TempFileRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tempfile.TmpMarkerExpander;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.TimeoutEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.build.BuildQueue;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.HiddenToolTextFilter;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolAccess;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolFirstStartConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolRestartFlow;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.FileUtils;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.RefactoringProvider;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.HistoryPersistenceManager;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.HistoryPersistenceManager.LoadedHistory;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.SessionPersistenceManager;
import kiwi.ingenuity.netbeans.plugin.aicoder.ui.DialogPlacement;
import kiwi.ingenuity.netbeans.plugin.aicoder.utils.NotificationUtil;
import kiwi.ingenuity.netbeans.plugin.aicoder.utils.ProjectPathUtil;
import kiwi.ingenuity.netbeans.plugin.aicoder.utils.TerminalUtil;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ui.OpenProjects;
import org.openide.filesystems.FileObject;
import org.openide.util.RequestProcessor;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

@TopComponent.Description(preferredID = "AiTopComponent", persistenceType = TopComponent.PERSISTENCE_NEVER)

public final class AiTopComponent extends TopComponent implements AiProcessEventListener, SessionLifecycleSource, AiSessionHost, ExecutablePrompter {

    private static final Logger LOG = Logger.getLogger(AiTopComponent.class.getName());
    // Shared across every open tab. Was single-threaded until start() moved onto
    // it in full (including its up-to-2-minute MCP registration wait) — a fixed
    // pool lets several tabs' start()/loadHistory() chains run concurrently again.
    // Safe to parallelize because ordering *within* one tab's own chain is now
    // enforced explicitly, not by relying on single-thread submission order — see
    // the CompletableFuture threaded through startAiProcess()/loadHistory().
    // Volatile, not final: shutdownPersistExecutor() retires it at plugin shutdown
    // and resetPersistExecutorForTests() swaps in a fresh pool between tests.
    private static volatile ExecutorService PERSIST_EXECUTOR = newPersistExecutor();

    // Tab status circle:
    //   green  = ready / idle (AI is running and waiting for user input),
    //   orange = AI is thinking (a turn is in flight),
    //   white  = blocked waiting on user (confirm / question / diff panel on screen),
    //   red    = not running — the plugin/tab just started, or a fatal error
    //            occurred (auth failure, abnormal process exit).
    // The HTML tab-name dot is driven from setTabStatus() via tabStatusColor().
    // Each status has exactly one Color constant below; the hex string is
    // derived from it so the two can never go out of sync.
    private static final Color STATUS_COLOR_GREEN = new Color(0x4C, 0xAF, 0x50);
    private static final Color STATUS_COLOR_ORANGE = new Color(0xFF, 0x98, 0x00);
    private static final Color STATUS_COLOR_RED = new Color(0xF4, 0x43, 0x36);
    // White for "blocked waiting on user" (confirm / question / diff panel).
    // If this renders badly on a light theme (invisible or off-white), change
    // only this one constant — the hex string below derives from it.
    private static final Color STATUS_COLOR_WHITE = new Color(0xFF, 0xFF, 0xFF);
    // Briefly shown in place of orange each time AI output arrives while the
    // tab is THINKING. See flashThinking(). A paler gold (0xFFC855) rendered
    // black in the tab strip in testing — magenta is confirmed to render
    // correctly, so it's used here even though it's a more assertive colour
    // than the other status dots.
    private static final Color THINKING_FLASH_COLOR = new Color(0xFF, 0x00, 0xFF);

    private static final String STATUS_HEX_GREEN = toHex(STATUS_COLOR_GREEN);
    private static final String STATUS_HEX_ORANGE = toHex(STATUS_COLOR_ORANGE);
    private static final String STATUS_HEX_RED = toHex(STATUS_COLOR_RED);
    private static final String STATUS_HEX_WHITE = toHex(STATUS_COLOR_WHITE);
    private static final String STATUS_HEX_ORANGE_LIGHT = toHex(THINKING_FLASH_COLOR);

    /**
     * Duration of the "AI output received" flash pulse, in milliseconds.
     */
    private static final int THINKING_FLASH_MS = (int) TimeoutEnum.THINKING_FLASH_MILLIS.millis();

    // Height (px) of the resizable input region below the infobar — used as both
    // its minimum and its initial size, so the window always opens at the
    // minimum. Set here in one place to adjust the input area size.
    private static final int INPUT_AREA_HEIGHT = 80;
    /**
     * The one explanation of a mail interrupt, shared by both delivery paths so their wording cannot drift.
     *
     * <p>
     * Deliberately says nothing about whether the assistant has already read the message: the empty-queue path runs
     * because it read the mail itself, the flush path runs with the mail appended after this text, and this sentence
     * has to be true in both.</p>
     *
     * <p>
     * Claude and OpenCode now HOLD a Mail interrupt while a tool call is in flight and deliver it once the call returns
     * — a 180 s safety valve backstops a call that never reports a terminal status — live-verified for both. A
     * completed call with a real result is therefore the NORMAL case, not the exception, and the notice leads with
     * that. An abort can still happen (the safety valve, or the host's own cancellation), so the second paragraph keeps
     * the outcome as UNKNOWN for that residual case rather than dropping it.</p>
     *
     * <p>
     * "May already have taken effect" is deliberate, not hedging for its own sake: observed twice in one day, a
     * PeerMessageSend reported as rejected WAS delivered, and the session told the user it had never been sent, which
     * cost a round trip to undo. "Rejected" reads as "it did not happen", so the notice has to say outright that it may
     * have.</p>
     */
    private static final String INBOX_INTERRUPT_EXPLANATION
            = "Your turn was interrupted by the plugin so an inbox message or build result could reach you — NOT by the "
            + "user. Do not tell the user they declined, rejected or cancelled anything.\n\n"
            + "A tool call that was running when the message arrived is normally allowed to finish first, so a result "
            + "you received is real. If a tool call is instead reported to you as rejected, cancelled or \"the user "
            + "doesn't want to proceed\", it was aborted by this incoming message and its outcome is UNKNOWN: it may "
            + "already have taken effect. ";

    static String interruptExplanation(Set<McpToolEnum> hidden) {
        StringBuilder checkWith = new StringBuilder("re-read the file");
        for (McpToolEnum tool : List.of(McpToolEnum.LIST_BUILDS, McpToolEnum.PEER_MESSAGE_LIST,
                                        McpToolEnum.GET_GIT_STATUS)) {
            if (!hidden.contains(tool)) {
                checkWith.append(", ").append(tool.toolName());
            }
        }
        return INBOX_INTERRUPT_EXPLANATION + "Check its effect (" + checkWith + "…) "
                + "before repeating it. Then read your inbox and resume your work.";
    }
    /**
     * @param userInitiated false when the plugin submits a turn on the user's behalf — currently the
     * queued-inbox-notification flush at turn end. Only the auto-scroll decision depends on it: a turn the user did not
     * ask for must not drag their view to the bottom.
     */
    /**
     * DELIMITS the agent-only block inside a prompt the PLUGIN composed, so what the assistant sees is marked by
     * WRAPPING rather than by position.
     *
     * <p>
     * A positional cut was the earlier design and it had a real bug: whether text was visible was decided before
     * deferred inbox notifications were appended, so a notice-only turn that arrived with mail queued dropped that mail
     * from the prompt AND from the transcript. Repairing that flag would have fixed the instance and left the shape
     * fragile — anyone appending to the visible text afterwards would silently have to know the cut was positional. A
     * delimited block cannot be broken by appending, wherever the appending happens.</p>
     *
     * <p>
     * THE UI NEVER SEARCHES FOR THESE TAGS, and nothing is ever stripped. The split is by PROVENANCE: agent-only text
     * arrives as a separate parameter to {@link #handleSubmit(String, boolean, String)}, the transcript is rendered
     * from the visible variable, and the two are never the same string. The tags exist only in the AGENT-FACING prompt,
     * to tell the model where its system block begins and ends.</p>
     *
     * <p>
     * That is why a collision is harmless, and why MALFORMED IS NOT A CASE THAT CAN ARISE. A user who types
     * "&lt;SYSTEM&gt;" has their message rendered in full — their text is never the {@code agentOnlyText} parameter. An
     * assistant that writes it while discussing this feature — which this session has done repeatedly today — is
     * rendered in full too, because assistant output travels a different path and is not subject to this at all. An
     * unclosed or nested tag cannot hide anything either: the user's view is BUILT from the visible text, never DERIVED
     * by removing a block from a combined string, so there is no parse to go wrong. This fails toward showing by
     * construction rather than by a rule someone has to remember.</p>
     */
    /**
     * The delimiter PREFIXES. Each is completed at composition time with {@code ":" + nonce + ">"}, so the tags a turn
     * actually carries are {@code <SYSTEM:a93f7c2e>} and {@code </SYSTEM:a93f7c2e>} with a value the payload provably
     * does not contain. Kept as prefixes rather than whole tags because the nonce differs per block.
     */
    static final String SYSTEM_BLOCK_OPEN = "<SYSTEM";
    static final String SYSTEM_BLOCK_CLOSE = "</SYSTEM";

    private static ExecutorService newPersistExecutor() {
        return Executors.newFixedThreadPool(4, r -> {
                                        Thread t = new Thread(r, "ai-session-persist");
                                        t.setDaemon(true);
                                        return t;
                                    });
    }

    /**
     * Retires the shared persist pool at plugin shutdown: lets already-queued history/session saves finish inside a
     * bounded window ({@link TimeoutEnum#PERSIST_EXECUTOR_SHUTDOWN_WAIT_MILLIS}) rather than discarding them, then
     * releases the worker threads. Without this the four core threads never terminate, and after a disable/uninstall
     * without an IDE restart they pin the module's classloader for the rest of the IDE run. Called only by the module
     * installer's shutdown path.
     */
    public static void shutdownPersistExecutor() {
        ExecutorService pool = PERSIST_EXECUTOR;
        pool.shutdown();
        try {
            if (!pool.awaitTermination(TimeoutEnum.PERSIST_EXECUTOR_SHUTDOWN_WAIT_MILLIS.millis(), TimeUnit.MILLISECONDS)) {
                LOG.warning("Session-persist tasks still running at plugin shutdown; abandoning the bounded wait");
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * The live shared pool (test aid).
     */
    static ExecutorService persistExecutor() {
        return PERSIST_EXECUTOR;
    }

    /**
     * Replaces a retired pool with a fresh one so later tests sharing this JVM still have a working executor (test aid
     * — production shuts down exactly once, at plugin shutdown).
     */
    static void resetPersistExecutorForTests() {
        PERSIST_EXECUTOR = newPersistExecutor();
    }

    private static String toHex(Color color) {
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }

    // --- end AiSessionHost ---
    private static String appendDecisionMessage(String base, String message) {
        if (message == null || message.isBlank()) {
            return base;
        }
        return base + "\n\nUser note: " + message.trim();
    }

    /**
     * Pure form of {@link #confirmLabel(ConfirmEvent)}, with path shortening already applied, so the fallback rule can
     * be tested without a running IDE.
     *
     * @param shortSrc shortened source path, or null for a non-file confirm
     * @param shortTgt shortened target path, or null when there is no target
     * @param displayText the event's own description of what is being approved
     */
    static String buildConfirmLabel(String shortSrc, String shortTgt, String displayText) {
        if (shortSrc == null || shortSrc.isBlank()) {
            return displayText != null && !displayText.isBlank() ? displayText : "(no details)";
        }
        return shortTgt != null ? shortSrc + " → " + shortTgt : shortSrc;
    }

    /**
     * Whether auto-accept may answer this confirmation on the user's behalf.
     *
     * <p>
     * Auto-accept means "approve things I can see", never "approve things nobody could identify": a request that
     * arrives without an identifiable subject, or one whose consequences warrant a human every time, sets
     * {@link ConfirmEvent#requireExplicitApproval()} and is prompted regardless of the setting. Copilot's shell path
     * sets it — the alternative was a command being run unseen, as happened when an unclassified kind was approved
     * silently and wrote an arbitrary script to /tmp.
     *
     * <p>
     * Pure so the rule can be tested without a running IDE.
     */
    static boolean shouldAutoAccept(ConfirmEvent event, boolean autoAccept) {
        return autoAccept && !event.requireExplicitApproval();
    }

    /**
     * Tooltip for the auto-scroll toggle, reporting the state it is currently IN rather than the one clicking would
     * move it to. Both readings are common in toolbars, so the wording says which it means outright.
     */
    private static String autoScrollTooltip(boolean enabled) {
        return "Auto Scroll - " + (enabled ? "Enabled" : "Disabled");
    }

    /**
     * Pure colour mapping for the tab status dot — the single source of truth, delegated to by
     * {@link #tabStatusColor()}. Package-private and static so it can be unit-tested without the NetBeans window
     * system.
     *
     * <p>
     * Takes the enum rather than its name so the switch stays exhaustive: adding a {@code TabStatus} without a colour
     * is then a compile error rather than a runtime one. Do not add a {@code default} branch — it would defeat exactly
     * that check.
     */
    static String resolvedTabStatusColor(TabStatus status, boolean flashActive) {
        return switch (status) {
            case READY ->
                STATUS_HEX_GREEN;
            case THINKING ->
                flashActive ? STATUS_HEX_ORANGE_LIGHT : STATUS_HEX_ORANGE;
            case FATAL ->
                STATUS_HEX_RED;
            case AWAITING_USER ->
                STATUS_HEX_WHITE;
        };
    }

    private final ConversationPanel conversationPanel;
    private final AssistantStreamSequencer assistantStream;
    /**
     * Inbox ids already rendered in this tab. Both the synchronous bus event and the asynchronous agent notification
     * may announce the same mail, so this EDT-only bounded set keeps the visible transcript to one row per message.
     */
    private final Set<String> drawnInboxIds = new LinkedHashSet<>();
    private static final int MAX_DRAWN_INBOX_IDS = 500;
    /**
     * Set when an inbox message lands while a turn is in flight, so the interruption it causes can be explained
     * afterwards even if the assistant reads the message itself and leaves the pending-notification queue empty. See
     * {@code explainInboxInterruptIfNeeded}.
     */
    private volatile boolean mailArrivedDuringTurn;
    /**
     * Reads the backend's read policy refused during the turn that just ended, reported by a {@link PolicyRefusalEvent}
     * posted just before that turn's completion event. Consumed once, when the completion is handled, into the
     * agent-only notice that resumes the agent. Touched only on the EDT, like every event handler.
     */
    private final List<PolicyRefusalEvent.Refusal> pendingPolicyRefusals = new ArrayList<>();
    /**
     * Native tool calls automatically denied by MCP steering during the current turn.
     */
    private final List<McpSteeringRefusalEvent.Refusal> pendingMcpSteerings = new ArrayList<>();
    /**
     * Wall-clock time of the most recent automatic MCP steering denial, used when a backend does not provide a
     * structural turn-ended marker.
     */
    /**
     * How many more times the plugin may resume the agent by itself after a policy refusal. The bound on the loop the
     * agent could otherwise cause by being refused, resumed and refused again; refilled only by a message from the
     * user, in {@code handleSubmit}.
     */
    private final PolicyRefusalBudget policyRefusalBudget = new PolicyRefusalBudget();
    private final PolicyRefusalBudget mcpSteeringBudget = new PolicyRefusalBudget();
    private final AiInfoBar infoBar;
    private final AiInputField inputField;
    private final JButton sendButton;
    private final PromptHistory promptHistory;
    private final JLabel contextLabel;
    private volatile AiImplementation aiBackend;
    private final InfoBarExtensionGate infoBarGate = new InfoBarExtensionGate();
    private ContextProvider contextProvider;
    private HistoryPersistenceManager historyManager;
    private File chosenSessionDir;
    private PropertyChangeListener openProjectsListener;

    /**
     * Set when the user clicks Stop. Suppresses any buffered TextDeltaEvent or ToolUseEvent that arrive via invokeLater
     * after cancellation. Cleared when the cancelled turn is officially done (STOPPED status or TurnCompleteEvent).
     */
    private boolean cancelledThisTurn = false;
    private boolean cancelledTurnJustCompleted = false;

    /**
     * Busy/ready: set when the user starts work (Send) or the backend reports BUSY; cleared only when the backend
     * closes the work — TurnComplete for a turn; READY, FAILED, EXITED or STOPPED otherwise. The UI never decides by
     * itself that the backend has finished: Stop only asks it to.
     */
    private boolean backendBusy = false;

    /**
     * The backend start that is still running, if any. A second {@link #startAiProcess()} while it is incomplete joins
     * it rather than launching another start, which would race the first one's history load and — for a backend whose
     * start() stops the previous process — kill the process carrying the conversation. A tool-change restart also waits
     * for it, since stopping a backend that is only just starting would leave nothing to start it again.
     */
    private final StartInFlight startFlight = new StartInFlight();

    /**
     * Bumped when the tab closes. A start launched earlier checks it before it spawns and again before it reports back,
     * so a tab closed while its backend was starting (or restarting) cannot leave a process and an MCP route behind.
     */
    private volatile int lifecycleGeneration = 0;

    /**
     * Applies a tool-set change that needs the backend process restarted, but never mid-turn: asked while busy, it
     * waits and runs from the first idle point after the turn (or other work) ends. See
     * {@link #restartBackendForToolChange}.
     */
    private final DeferredRestart toolRestart = new DeferredRestart(
            () -> backendBusy || startFlight.isInFlight() || (aiBackend != null && aiBackend.isBusy()),
            this::restartBackendForToolChange);

    /**
     * The session clock starts on the FIRST READY only. READY also closes non-turn work (a compaction) — and pi used to
     * send it after every turn — so restarting the clock on every READY reset it mid-session.
     */
    private boolean sessionClockStarted = false;

    /**
     * Pre-prompt snapshot of the active file — used to show a diff after the AI edits it. The stream-json format does
     * not emit tool_use events for internally-executed tools, so we detect edits by comparing disk content before/after
     * each turn.
     */
    private String preEditFilePath = null;
    private String preEditFileContent = null;
    private boolean diffShownForCurrentTurn = false;

    private AiPropertyListener aiTypePropertyListener;
    private AiPropertyListener globalPropertyListener;

    private final List<SessionLifecycleListener> lifecycleListeners = new CopyOnWriteArrayList<>();

    /**
     * Queued text to send once AI finishes starting up after an auto-restart.
     */
    private String pendingSubmitText = null;

    /**
     * The AGENT-ONLY half of a submit that arrived while the backend was down, held until it restarts.
     * <p>
     * Stashing only the visible half used to be harmless, because everything a notification had to say was visible. It
     * is not any more: a build result and an arriving message now render as system entries and carry ALL of their
     * content — the build report, the message ids, the instruction to call PeerMessageRead — in the agent-only half. A
     * build finishing while the backend was stopped therefore composed an empty visible string and a full agent-only
     * payload, and the restart path kept the empty one and dropped the payload entirely.
     */
    private String pendingSubmitAgentOnlyText = null;

    /**
     * False until the first startup attempt resolves to READY or a fatal startup error. While false, the visible chat
     * input/send controls stay disabled so the user cannot submit a prompt against a still-loading backend.
     */
    private boolean startupResolved = false;

    /**
     * Outstanding AskUserQuestion/Permission cancellers and open diff windows. Multiple can be in flight at once (e.g.
     * AskUserQuestion overlapping a Permission), so track all and complete/close every one on teardown. EDT-confined —
     * all access is on the event dispatch thread.
     */
    private final Set<Runnable> pendingResponseCancellers = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<AiDiffTopComponent> openDiffs = Collections.newSetFromMap(new IdentityHashMap<>());

    private final AiSession session;
    private final List<AbstractNotification> pendingNotifications = new ArrayList<>();
    private final List<AbstractNotification> deferredNotifications = new ArrayList<>();
    private final SessionPersistenceManager sessionPersistenceManager;
    private final SessionSettingsSaver settingsSaver;

    // Starts red: nothing is running until the AI process reports READY. Moves to
    // green/orange via setSendEnabled(), and back to red on a fatal error.
    private volatile TabStatus tabStatus = TabStatus.FATAL;

    // Set while the THINKING dot is showing its brief yellow "flash" pulse
    // (see flashThinking()). Only ever read/written on the EDT.
    private boolean thinkingFlashActive = false;
    // Single-shot timer backing the flash pulse; lazily created, reused, and
    // restarted to the latest requested deadline so a burst of AI output just
    // extends the pulse instead of stacking work or flickering.
    private Timer thinkingFlashTimer;
    // Monotonic deadline for when the current flash should end. Updated from
    // any thread; the EDT reads it when (re)arming thinkingFlashTimer.
    private volatile long thinkingFlashDeadlineNanos = 0L;
    // Guards the single coalesced invokeLater used when non-EDT callers request
    // a flash extension while one EDT update is already pending.
    private final AtomicBoolean thinkingFlashRequestQueued = new AtomicBoolean(false);

    private volatile boolean skipClosePrompt = false;
    /**
     * Last tab label actually pushed to the window system, so {@link #updateTabHtmlName()} can skip identical re-sets.
     * EDT-only, like the tab state it mirrors — no synchronisation needed.
     */
    private String lastTabHtml = null;

    public AiTopComponent(AiSession session, SessionPersistenceManager sessionPersistenceManager) {
        this.session = session;
        this.sessionPersistenceManager = sessionPersistenceManager;
        this.settingsSaver = new SessionSettingsSaver(sessionPersistenceManager, session, () -> PERSIST_EXECUTOR);
        setName(session.name());
        setDisplayName(session.name());
        updateTabTooltip();
        setLayout(new BorderLayout());

        conversationPanel = new ConversationPanel();
        assistantStream = new AssistantStreamSequencer(new AssistantStreamSink() {
            @Override
            public void beginAssistantMessage() {
                conversationPanel.beginAssistantMessage();
            }

            @Override
            public void appendDelta(String text) {
                conversationPanel.appendDelta(text);
            }

            @Override
            public void finaliseAssistantMessage() {
                conversationPanel.finaliseAssistantMessage();
            }

            @Override
            public void addSystemMessage(String text) {
                conversationPanel.addSystemMessage(text);
            }
        }, SplitScheduler.swing(), AssistantStreamSequencer.DEFAULT_SPLIT_CAP_MILLIS);
        conversationPanel.setAssistantMessageClosedListener(assistantStream::onAssistantMessageClosedExternally);
        // The transcript is capped by THIS session's Max history (session setting, else the legacy global fallback), read
        // per message so a change in the session dialog applies without reopening the tab.
        conversationPanel.setHistoryCap(() -> session.settings() != null
                                              ? session.settings().effectiveMaxHistory() : PluginSettings.getMaxHistory());
        promptHistory = new PromptHistory();
        infoBar = new AiInfoBar();
        inputField = new AiInputField(promptHistory, session);
        contextLabel = new JLabel("No file open");
        contextLabel.setFont(contextLabel.getFont().deriveFont(11f));
        contextLabel.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));

        sendButton = new JButton("Send");
        sendButton.addActionListener(e -> {
            String text = inputField.getPromptText();
            if (!text.isEmpty()) {
                inputField.clear();
                handleSubmit(text);
            }
        });

        inputField.setSubmitCallback(this::handleSubmit);
        inputField.setPasteErrorCallback(conversationPanel::addSystemMessage);
        inputField.setEnabled(false);
        inputField.setCanSend(false);
        sendButton.setEnabled(false);
        infoBar.setSaveHistory(session.settings() != null ? session.settings().effectiveSaveHistory() : PluginSettings.isSaveHistory());
        infoBar.setAutoAccept(session.settings() != null ? session.settings().effectiveAutoAccept() : PluginSettings.isAutoAccept());
        infoBar.addListener(new AiInfoBarListener() {
            @Override
            public void onStopRequested() {
                cancelCurrentRequest();
            }

            @Override
            public void onSettingsRequested() {
                openSessionConfig();
            }

            @Override
            public void onAutoAcceptChanged(boolean autoAccept) {
                session.settings().setAutoAccept(autoAccept);
                updateSessionSettings(session.settings());
            }

            @Override
            public void onSaveHistoryChanged(boolean saveHistory) {
                session.settings().setSaveHistory(saveHistory);
                updateSessionSettings(session.settings());
            }
        });

        add(contextLabel, BorderLayout.NORTH);

        JPanel bottom = new JPanel(new BorderLayout());
        Color sepColor = UIManager.getColor("Separator.foreground");
        if (sepColor == null) {
            sepColor = UIManager.getColor("controlShadow");
        }
        if (sepColor == null) {
            sepColor = new Color(0x45, 0x47, 0x5a);
        }
        bottom.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, sepColor));
        bottom.add(infoBar, BorderLayout.NORTH);
        // Minimum and initial height come from INPUT_AREA_HEIGHT (preferred ==
        // minimum), so the window always opens at the minimum size.
        JScrollPane inputScrollPane = new JScrollPane(inputField, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        inputScrollPane.setMinimumSize(new Dimension(0, INPUT_AREA_HEIGHT));
        inputScrollPane.setPreferredSize(new Dimension(0, INPUT_AREA_HEIGHT));

        JButton configButton = new JButton("⚙");
        configButton.setToolTipText("Session configuration");
        configButton.setMargin(new Insets(0, 4, 0, 4));
        configButton.addActionListener(e -> openSessionConfig());

        JButton terminalButton = new JButton(">_");
        terminalButton.setMargin(new Insets(0, 4, 0, 4));
        terminalButton.setFocusable(false);
        terminalButton.addActionListener(e -> launchInTerminal());
        // On by default for a freshly opened session, which is what it has always done — the
        // toggle exists to let the user stop it, not to change the starting behaviour.
        //
        // The initial state is READ FROM the panel rather than hardcoded here. Two independent
        // "true"s would be two defaults that merely happen to agree; change one and the button
        // silently misreports what the panel is actually doing.
        JToggleButton autoScrollButton = new JToggleButton("⬇", conversationPanel.isAutoScrollToLatest());
        autoScrollButton.setToolTipText(autoScrollTooltip(autoScrollButton.isSelected()));
        autoScrollButton.setMargin(new Insets(0, 4, 0, 4));
        autoScrollButton.setFocusable(false);
        autoScrollButton.addActionListener(e -> {
            boolean enabled = autoScrollButton.isSelected();
            conversationPanel.setAutoScrollToLatest(enabled);
            autoScrollButton.setToolTipText(autoScrollTooltip(enabled));
        });

        JPanel inputRow = new JPanel(new BorderLayout(4, 0));
        inputRow.add(inputScrollPane, BorderLayout.CENTER);
        JPanel eastPanel = new JPanel(new BorderLayout());
        // BorderLayout rather than FlowLayout so the two buttons sit at OPPOSITE ends of the
        // strip instead of bunching together. The strip is added to eastPanel's NORTH, so it
        // spans the full width of the Send button below it — which makes ⚙ line up with Send's
        // left edge and the auto-scroll toggle with its right.
        JPanel buttonStrip = new JPanel(new BorderLayout(0, 0));
        buttonStrip.add(configButton, BorderLayout.WEST);
        buttonStrip.add(autoScrollButton, BorderLayout.EAST);
        eastPanel.add(buttonStrip, BorderLayout.NORTH);
        eastPanel.add(sendButton, BorderLayout.CENTER);
        inputRow.add(eastPanel, BorderLayout.EAST);
        bottom.add(inputRow, BorderLayout.CENTER);
        // Minimum keeps the infobar fully visible and the stacked ⚙/Send column
        // usable — dragging the divider down must not crush the buttons, so the
        // floor is the taller of one input row and the east button column.
        bottom.setMinimumSize(new Dimension(0, infoBar.getPreferredSize().height + Math.max(INPUT_AREA_HEIGHT, eastPanel.getPreferredSize().height)));

        JSplitPane splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, conversationPanel, bottom);
        splitPane.setResizeWeight(1.0);
        splitPane.setContinuousLayout(true);
        splitPane.setOneTouchExpandable(false);
        add(splitPane, BorderLayout.CENTER);

        this.aiBackend = createBackend();
        aiBackend.terminalExecutableName().ifPresent(name -> {
            terminalButton.setToolTipText("Launch new " + name + " session in terminal");
            buttonStrip.add(terminalButton, BorderLayout.CENTER);
        });
        installInfoBarExtension();

        session.setAiSessionCallback(new AiSessionCallback() {
            @Override
            public boolean isRunning() {
                return aiBackend != null && aiBackend.isProcessing();
            }

            @Override
            public void requestGracefulInterrupt(InterruptTypeEnum type) {
                if (type == InterruptTypeEnum.Mail) {
                    mailArrivedDuringTurn = true;
                }
                if (aiBackend != null) {
                    aiBackend.interrupt(type);
                }
            }

            @Override
            public void deliverIncomingMessage(String fromSessionId, AbstractNotification notification) {
                synchronized (AiTopComponent.this) {
                    boolean autoNotify = session.settings() != null && session.settings().effectiveAutoNotifyInbox();
                    // A build result the AI is specifically waiting on must not be silently parked until whatever
                    // unrelated turn happens to come next — unlike ordinary inbox mail, which the auto-notify
                    // setting is allowed to defer.
                    if (autoNotify || notification.skipAutoNotifyDeferral()) {
                        pendingNotifications.add(notification);
                    }
                    else {
                        deferredNotifications.add(notification);
                    }
                }
                SwingUtilities.invokeLater(() -> {
                    if (notification instanceof DeliverIncomingMessageNotification incoming) {
                        drawInboxMessageIfNew(incoming.messageId(), incoming.text());
                    }
                    else if (notification.type() == NotificationTypeEnum.BUILD_COMPLETE
                            || notification.type() == NotificationTypeEnum.IDLE_WATCHER) {
                        assistantStream.showSystemNotice(notification.text());
                    }
                    flushPendingNotifications();
                });
            }

            @Override
            public void applyDescriptionUpdate(String description) {
                SwingUtilities.invokeLater(() -> {
                    session.setDescription(description);
                    settingsSaver.requestSave();
                });
            }
        });
    }

    /**
     * Shortens a path for display in system messages. Delegates to the shared utility so notifications, confirm prompts
     * and diff messages all render a path the same way — including the project directory name, which says which project
     * a file belongs to when several are open.
     */
    private String shortPath(String fp) {
        return ProjectPathUtil.shortPath(fp);
    }

    /**
     * Label for a confirm notification. Not every confirm is about a file: a shell command has no path at all, and
     * rendering the absent one printed the literal string "null" to the user ("Execute: null — auto-accepted"), which
     * says nothing about what was approved. Those events carry the subject in their display text instead — the command
     * itself — so fall back to it.
     */
    private String confirmLabel(ConfirmEvent ce) {
        return buildConfirmLabel(shortPath(ce.filePath()),
                                 ce.targetPath() != null ? shortPath(ce.targetPath()) : null,
                                 ce.displayText());
    }

    @Override
    public void componentActivated() {
        settingsSaver.requestSave();
        if (aiBackend != null) {
            aiBackend.onTabActivated();
        }
    }

    /**
     * Drains queued notifications into a single new turn.
     *
     * @return whether a turn was actually submitted. Callers finishing a turn use this to decide whether to show the
     * session as idle: a queued notification means the session carries straight on, and announcing idle first is what
     * let a green tab and a live input field appear mid-conversation. A non-empty queue is NOT the same answer - every
     * entry can be filtered out below and nothing sent - so the decision has to come from here, after filtering, or the
     * UI would be left permanently busy with no turn running.
     */
    private boolean flushPendingNotifications(AbstractNotification... extra) {
        assert SwingUtilities.isEventDispatchThread();
        // If the backend is busy — a turn in flight, or non-turn work such as a compaction — aiBackend.sendPrompt()
        // would no-op (or start a turn in the middle of the compaction) and the notifications would be lost. Don't
        // drain now — stash any new ones and leave the queue intact to be flushed when the work closes: the next
        // TurnComplete, or the READY that closes the compaction. isBusy(), not isProcessing(): the latter is false
        // for a compaction, which is how mail arriving mid-compaction used to start a turn during it.
        if (aiBackend != null && aiBackend.isBusy()) {
            if (extra != null && extra.length > 0) {
                synchronized (this) {
                    pendingNotifications.addAll(Arrays.asList(extra));
                }
            }
            return false;
        }
        List<AbstractNotification> all;
        synchronized (this) {
            all = new ArrayList<>(pendingNotifications);
            if (extra != null) {
                all.addAll(Arrays.asList(extra));
            }
            pendingNotifications.clear();
        }
        List<AbstractNotification> deliverable = all.stream()
                .filter(AbstractNotification::shouldDeliver)
                .collect(Collectors.toList());
        // Arrival publishers render build, idle-watch and inbox rows before this method runs. This queue is only the
        // gate for sending their agent-only text once the backend is no longer busy; it never controls visible timing.
        String systemText = systemMessageText(deliverable);
        if (!systemText.isEmpty()) {
            assistantStream.showSystemNotice(systemText);
        }
        String text = groupedVisibleText(deliverable);
        // Tested WITHOUT the interrupt explanation, because asking for it consumes it. A batch that submits nothing
        // must leave the explanation for the empty-queue path, exactly as the old text-only guard did.
        boolean hasAgentText = combinedAgentOnlyText(deliverable, null) != null;
        if (text.isEmpty() && !hasAgentText) {
            return false;
        }
        // A build-only batch reaches here with NO prompt text and only its agent-only report. That must still submit:
        // the report is how the calling AI learns its async build finished, and returning early here would deliver the
        // user a system line while silently never telling the assistant anything at all.
        //
        // If a mail interrupt aborted the turn, say so IN THIS TURN rather than leaving it to the arriving mail to
        // imply. The message explains why new mail exists; it says nothing about the tool call that just died, and a
        // session read that silence as a user rejection while the mail sat in front of it. Passed as AGENT-ONLY text so
        // the assistant gets it and the user's transcript keeps only the inbox lines. Consumed here so the empty-queue
        // path cannot repeat it.
        String interrupt = consumeInboxInterruptExplanation();
        // A policy refusal that ended the turn rides the same agent-only text, in front of the mail explanation.
        interrupt = joinAgentNotices(consumePolicyRefusalNotice(), interrupt);
        interrupt = joinAgentNotices(consumeMcpSteeringNotice(), interrupt);
        // Combine into a SINGLE turn — handleSubmit/sendPrompt runs one turn at a
        // time, so submitting in a loop would drop all but the first.
        submitNotificationTurn(NotificationTypeEnum.NEW_INBOX_MESSAGE, text, combinedAgentOnlyText(deliverable, interrupt));
        return true;
    }

    /**
     * The visible chat text for an already-{@link AbstractNotification#shouldDeliver}-filtered batch — the part that
     * rides in the PROMPT, as though the user had typed it. Entries are grouped by {@link NotificationTypeEnum} so a
     * type's prefix is applied once per GROUP rather than once per entry, groups in first-seen order, entries within a
     * group in arrival order.
     * <p>
     * IN PRACTICE THIS NOW ALWAYS RETURNS "". Every type that carries visible text renders as a system message instead
     * ({@link NotificationTypeEnum#rendersAsSystemMessage}), and the one type that does not —
     * {@link NotificationTypeEnum#INBOX_INTERRUPT_NOTICE} — is only ever submitted with null visible text. The grouping
     * and prefixing below are therefore unreachable today, and kept only so that a future notification type meant for
     * the prompt has somewhere to land. Nothing should be added here without deciding, deliberately, that it belongs in
     * the user's own message.
     *
     * @return "" when every notification's text is blank or renders as a system message
     */
    static String groupedVisibleText(List<AbstractNotification> notifications) {
        Map<NotificationTypeEnum, List<String>> byType = new LinkedHashMap<>();
        for (AbstractNotification n : notifications) {
            String text = n.text();
            // A type that renders as a system message is not part of the prompt at all — see systemMessageText.
            if (text == null || text.isBlank() || n.type().rendersAsSystemMessage()) {
                continue;
            }
            byType.computeIfAbsent(n.type(), t -> new ArrayList<>()).add(text);
        }
        List<String> groups = new ArrayList<>();
        for (Map.Entry<NotificationTypeEnum, List<String>> entry : byType.entrySet()) {
            String joined = String.join("\n\n", entry.getValue());
            String prefix = entry.getKey().prefix();
            groups.add(prefix == null || prefix.isBlank() ? joined : prefix + " " + joined);
        }
        return String.join("\n\n", groups);
    }

    /**
     * The visible text of the entries that render as SYSTEM messages rather than as part of the prompt
     * ({@link NotificationTypeEnum#rendersAsSystemMessage}) AND are not already on screen. Entries keep their arrival
     * order and are joined the same way groups are, so two builds finishing while the session was busy read as two
     * lines.
     * <p>
     * No prefix is applied: each line is already complete and self-identifying — a build summary, or "New message from
     * [X]: Subject" — which is why {@link NotificationTypeEnum#BUILD_COMPLETE}'s prefix is blank and why
     * {@link NotificationTypeEnum#NEW_INBOX_MESSAGE}'s is no longer used.
     * <p>
     * ARRIVING NOTICES ARE SKIPPED, because each one is drawn the moment it is delivered: mail by
     * {@code handleGlobalProperty}, and build and idle-watch lines by the delivery callback — see
     * {@link NotificationTypeEnum#announcedOnArrival}. Composing it here too gave every message a second, identical
     * entry. Mail never showed the duplicate on default settings, where it is deferred and never reaches this batch,
     * but the session templates enable {@code autoNotifyInbox} and would have shown it on every arrival.
     * <p>
     * Only the VISIBLE line comes from here. Everything such a notification has to tell the assistant travels in its
     * {@code agentOnlyText()} instead, since nothing that renders as a system message reaches the prompt at all — and
     * skipping a line here therefore costs the assistant NOTHING: the mail's agent-only block is still submitted with
     * the turn, it is only the duplicate drawing that stops.
     *
     * @return "" when the batch has nothing left to render as a system message
     */
    static String systemMessageText(List<AbstractNotification> notifications) {
        List<String> lines = new ArrayList<>();
        for (AbstractNotification n : notifications) {
            String text = n.text();
            if (text == null || text.isBlank() || !n.type().rendersAsSystemMessage() || n.type().announcedOnArrival()) {
                continue;
            }
            lines.add(text);
        }
        return String.join("\n\n", lines);
    }

    /**
     * The agent-only SYSTEM-block text for the same batch: the inbox-interrupt explanation first, if the turn was cut
     * short to deliver it, then every notification's own {@link AbstractNotification#agentOnlyText}, in arrival order.
     * <p>
     * FALLS BACK to {@link AbstractNotification#text} for a notification that has no agent-only text of its own. Once a
     * type renders as a system message its visible text no longer reaches the prompt, so without this fallback such a
     * notification reached the user and never the assistant at all — which is how the delivery-failure notices stopped
     * telling a sender that its message had not arrived. The deferred-mail drain in {@code handleSubmit} has always had
     * this fallback; the two paths disagreeing is what hid the hole, since whichever one worked masked the other.
     *
     * @return null when there is nothing to tell the agent
     */
    static String combinedAgentOnlyText(List<AbstractNotification> notifications, String interruptExplanation) {
        List<String> parts = new ArrayList<>();
        if (interruptExplanation != null && !interruptExplanation.isBlank()) {
            parts.add(interruptExplanation);
        }
        for (AbstractNotification n : notifications) {
            // Blank counts as absent, not as content. A producer returning "  " leaves the assistant exactly as
            // uninformed as one returning null, so both fall back to the visible text.
            String agentOnly = n.agentOnlyText() == null || n.agentOnlyText().isBlank() ? n.text() : n.agentOnlyText();
            if (agentOnly != null && !agentOnly.isBlank()) {
                parts.add(agentOnly);
            }
        }
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }

    /**
     * Defuses a block delimiter appearing INSIDE a payload, so content cannot forge the wrapper that surrounds it.
     * <p>
     * A delimiter the payload PROVABLY does not contain, rather than one merely unlikely to. The same answer MIME
     * multipart boundaries and heredocs use, and for the same reason: payload text genuinely does contain the literal
     * tag — a build log quoting it, or a peer message discussing this very mechanism, one of which arrived during the
     * review that produced this method.
     * <p>
     * Chosen over escaping the payload, which would alter content the assistant is asked to read closely, and over
     * invisible control-character delimiters, which three reviewers independently rejected: they carry almost no
     * training signal as a boundary, gateways are known to strip the C0 range, and a stripped delimiter would leave an
     * UNDELIMITED block with no visible residue — a silent failure on every turn in place of a rare one.
     * <p>
     * Nothing is stripped, replaced or searched for in the composed prompt, so the payload reaches the model
     * byte-for-byte and a message containing the tags cannot be mangled on its way to the user.
     */
    private static String systemBlockNonce(String... payloads) {
        String nonce = randomNonce();
        while (containedInAny(payloads, nonce)) {
            nonce = randomNonce();
        }
        return nonce;
    }

    /**
     * A FIXED-WIDTH 16 lowercase hex digits, zero-padded, rather than {@code Long.toHexString}'s variable width.
     * <p>
     * That produced a nonce as short as one character for a small random value — {@code <SYSTEM:5>} — which a payload
     * can contain by sheer chance, forcing regeneration, and which reads as a typo rather than as a boundary. Padding
     * keeps every delimiter the same shape, so the full 64 bits of unpredictability is actually spent.
     */
    private static String randomNonce() {
        return String.format(Locale.ROOT, "%016x", ThreadLocalRandom.current().nextLong());
    }

    /**
     * Whether any payload that will share the composed prompt already contains {@code nonce}.
     * <p>
     * EVERY payload, not just the agent-only one. The visible text is concatenated into the same string, so a nonce
     * absent from the block's own body but present in the user's text still produces a delimiter that appears twice —
     * and the visible half is the one an outsider can actually choose the contents of.
     */
    private static boolean containedInAny(String[] payloads, String nonce) {
        for (String payload : payloads) {
            if (payload != null && payload.contains(nonce)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The exact string the agent receives: the visible text, then the agent-only text wrapped in a nonce-carrying
     * SYSTEM block. Returns the visible text alone when there is nothing hidden to send.
     * <p>
     * EXTRACTED SO THE NONCE GUARANTEE IS TESTABLE ON REAL OUTPUT. While this was inline in {@code handleSubmit} —
     * which cannot be instantiated in a unit test — every assertion about the nonce had to be made against the SOURCE
     * TEXT of the composition. Those assertions could not tell a working nonce from a broken one: passing the wrong
     * argument to {@code systemBlockNonce} would leave the collision check dead while every one of them still passed. A
     * test can now compose a block whose payload contains the tags and check the property itself.
     */
    static String composeAgentBlock(String visibleForAgent, String agentOnlyText) {
        String visible = visibleForAgent == null ? "" : visibleForAgent;
        if (agentOnlyText == null || agentOnlyText.isBlank()) {
            return visible;
        }
        String nonce = systemBlockNonce(visible, agentOnlyText);
        return (visible.isBlank() ? "" : visible + "\n\n") + SYSTEM_BLOCK_OPEN + ":" + nonce + ">" + "\n"
                + agentOnlyText + "\n"
                + SYSTEM_BLOCK_CLOSE + ":" + nonce + ">";
    }

    /**
     * The explanation if a mail interrupt aborted this turn and the assistant should be told, or null if not.
     *
     * <p>
     * CONSUMES the flag, which is what stops the notice being sent twice for one interrupt. Whichever delivery path
     * asks first gets the text and clears the flag; the other then gets null and stays silent. A session told twice
     * that it was interrupted starts narrating the interruption to the user, which is its own noise.</p>
     *
     * <p>
     * Only for backends whose mail delivery actually aborts the turn. Codex steers, Copilot injects, Ollama drops it —
     * none of those abort anything, so telling those sessions their turn was interrupted would be a plain falsehood
     * about their own history, which is precisely the failure this notice exists to prevent. Grok's mail interrupt DOES
     * abort the turn (the same shared session/cancel OpenCode's does), so it gets this explanation too — the flag is
     * cleared for the non-aborting backends too: the interrupt they did not have must not be reported on some later
     * turn either.</p>
     *
     * <p>
     * Also null whenever {@code cancelledTurnJustCompleted} — the USER pressed Stop to end this turn. Reads it rather
     * than clearing it: {@link #consumeMcpSteeringNotice}, called moments later for the same TurnCompleteEvent, owns
     * clearing it and must still see the real value. Review finding: a mail interrupt earlier in the SAME turn that the
     * user then separately stopped would otherwise still produce this explanation, wrongly telling the assistant mail
     * is why its turn ended when the user's own Stop is what actually closed it.
     */
    private String consumeInboxInterruptExplanation() {
        if (!mailArrivedDuringTurn) {
            return null;
        }
        mailArrivedDuringTurn = false;
        if (cancelledTurnJustCompleted) {
            return null;
        }
        var liveSession = SessionRegistry.get(session.id());
        if (liveSession == null || liveSession.getMailDeliveryTiming() != MailDeliveryTimingEnum.ABORTS_TURN) {
            return null;
        }
        Map<McpToolEnum, McpToolInterface> all = liveSession.getMcpToolHandlers();
        Set<McpToolEnum> hidden = HiddenToolTextFilter.hiddenFrom(
                all, McpToolAccess.effectiveTools(liveSession.getSettings(), all));
        return HiddenToolTextFilter.omitSentencesReferencing(interruptExplanation(hidden), hidden);
    }

    /**
     * Tells the assistant that its turn was cut short to deliver mail, when the inbox flush had nothing left to say.
     * Returns true if a turn was submitted.
     * <p>
     * This closes a gap that produces a FALSE BELIEF ABOUT THE USER. A mail interrupt aborts whatever tool call is in
     * flight, and every backend reports a mid-turn abort as a user cancellation — Claude sends the same
     * {@code control_request(interrupt)} for mail as for the Stop button, so the two are indistinguishable on the wire.
     * The assistant therefore reads "the user rejected this call".
     * <p>
     * This path covers the case where the assistant READ the message itself during the interrupted turn: the queue is
     * empty, the flush has nothing to deliver, and the INTERRUPTED status has already been deliberately suppressed, so
     * the assistant is left with an aborted tool call and no explanation at all.
     * <p>
     * The other case — mail IS waiting — is handled inside {@code flushPendingNotifications}, which carries the same
     * explanation into the turn that delivers it. That used to be left implicit, on the reasoning that arriving mail
     * explains the interruption by itself. It does not: the message says why new mail exists, not why the tool call
     * died, and a session in this IDE read the abort as a user rejection while the mail was sitting right there in
     * front of it.
     * <p>
     * Observed, not theoretical: a session in this IDE reported to the user that they had rejected a command they never
     * saw, and separately reported a message as rejected that had in fact been delivered.
     */
    private boolean explainInboxInterruptIfNeeded() {
        String explanation = consumeInboxInterruptExplanation();
        // The other reason a turn can end with nothing else to say: a policy refusal ended it. Same turn, same
        // agent-only channel, in front of the mail explanation when both apply.
        explanation = joinAgentNotices(consumePolicyRefusalNotice(), explanation);
        explanation = joinAgentNotices(consumeMcpSteeringNotice(), explanation);
        if (explanation == null) {
            return false;
        }
        // Agent-only, and there is nothing else in this turn — the session already read the mail, so the explanation IS
        // the whole content. With no visible text handleSubmit renders nothing at all rather than an empty bubble.
        submitNotificationTurn(NotificationTypeEnum.INBOX_INTERRUPT_NOTICE, null, explanation);
        return true;
    }

    /**
     * The agent-only notice for the reads the policy refused during the turn that just ended, or null when there is
     * nothing to say — no refusal ended it, or the agent has already been resumed as often as it may be without the
     * user saying anything.
     *
     * <p>
     * ONE-SHOT, like the mail flag: the pending refusals are read and cleared together and BEFORE the budget is asked,
     * so a refusal is never reported on a later turn, spent budget or not.
     *
     * <p>
     * Unlike that flag it also needs a budget. The mail flag is armed by a peer's message and the cancel notice by the
     * user pressing Stop, so nothing the model does can re-arm them. A refusal is armed by the agent itself, and the
     * turn this notice starts is what runs the agent again: told to carry on, it can read another path it may not, be
     * refused, be resumed, and so on with no person in the loop. Each notice therefore spends one unit of
     * {@link #policyRefusalBudget}, refilled only by the user's own message in {@code handleSubmit}, so the number of
     * automatic turns per message is bounded whatever the agent does.
     *
     * <p>
     * When the budget is spent nothing is sent and NOTHING IS SHOWN, at the user's request; the only trace is a log
     * line, gated by the JSON-debug setting like the diagnostics elsewhere.
     */
    private String consumePolicyRefusalNotice() {
        if (pendingPolicyRefusals.isEmpty()) {
            return null;
        }
        List<PolicyRefusalEvent.Refusal> refusals = new ArrayList<>(pendingPolicyRefusals);
        pendingPolicyRefusals.clear();
        if (!policyRefusalBudget.tryAcquire()) {
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "Policy refusal ended the turn: wake-up budget spent, NOT resuming the agent until "
                        + "the user sends a message (session={0}, refusals={1})",
                        new Object[]{session.id(), refusals.size()});
            }
            return null;
        }
        return PolicyRefusalEvent.compose(refusals);
    }

    /**
     * Consumes the steering refusals for the completed turn. The configured window is a staleness guard: a denial is
     * delivered regardless of whether it ended the turn, but an old denial is discarded.
     */
    private String consumeMcpSteeringNotice() {
        List<McpSteeringRefusalEvent.Refusal> refusals = new ArrayList<>(pendingMcpSteerings);
        pendingMcpSteerings.clear();
        boolean cancelled = cancelledTurnJustCompleted;
        cancelledTurnJustCompleted = false;
        if (cancelled || refusals.isEmpty()) {
            return null;
        }
        if (!mcpSteeringBudget.tryAcquire()) {
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.INFO, "MCP steering follow-up budget spent; not resuming the agent until the user sends a message "
                        + "(session={0})", session.id());
            }
            return null;
        }
        return McpSteeringRefusalEvent.compose(refusals);
    }

    /**
     * Joins two agent-only notices, {@code first} ahead of {@code second}, skipping one that is null or blank.
     *
     * @return null when neither has anything to say
     */
    static String joinAgentNotices(String first, String second) {
        boolean hasFirst = first != null && !first.isBlank();
        boolean hasSecond = second != null && !second.isBlank();
        if (hasFirst && hasSecond) {
            return first + "\n\n" + second;
        }
        return hasFirst ? first : hasSecond ? second : null;
    }

    /**
     * A normal backend crash invalidates a queued payload, but a replacement backend crash during a tool-change restart
     * must preserve it until the restart flow has reported that the conversation could not be resumed.
     */
    static boolean shouldClearPendingSubmitAfterBackendExit(boolean restartInFlight) {
        return !restartInFlight;
    }

    private void submitNotificationTurn(NotificationTypeEnum type, String notificationText) {
        submitNotificationTurn(type, notificationText, null);
    }

    /**
     * @param notificationText what the user sees, already fully composed by the caller — {@link #groupedVisibleText}
     * for the flush path, which applies each entry's own type prefix itself, so this no longer prefixes again; blank
     * submits nothing visible
     * @param agentOnlyText what only the assistant sees
     */
    private void submitNotificationTurn(NotificationTypeEnum type, String notificationText, String agentOnlyText) {
        // userInitiated=false: this fires from flushPendingNotifications at turn end because
        // mail is waiting, not because anyone clicked Send. It renders as a user message, but
        // the user did not ask for it, so it must respect the auto-scroll setting.
        String visible = notificationText == null || notificationText.isBlank() ? "" : notificationText;
        if (PluginSettings.isDebugJson()) {
            LOG.log(Level.INFO, "Submitting {0} notification turn (visible={1} chars, agentOnly={2} chars)",
                    new Object[]{type, visible.length(), agentOnlyText != null ? agentOnlyText.length() : 0});
        }
        handleSubmit(visible, false, agentOnlyText);
    }

    public void rename(String newName) {
        if (newName == null || newName.isBlank()) {
            return;
        }
        setDisplayName(newName);
        setName(newName);
        session.setName(newName);
        updateTabTooltip();
        settingsSaver.requestSave();
        refreshSessionIdentity();
    }

    private void refreshSessionIdentity() {
        if (contextProvider == null) {
            return;
        }
        // Always hand the session to the ContextProvider so the identity block is
        // emitted on every turn. Whether that block carries sessionId/secretKey is
        // decided inside buildPreamble() by the AI type's CREDENTIALS option: types
        // that call tools through a bridge get credentials injected server-side and
        // so are never shown them. The inter-AI capability blurb is gated separately.
        contextProvider.setSession(session);
    }

    /**
     * The enabled external wire names of this session, or none when the session is not an abstract session. The catalog
     * owns every gate; this only reads its answer.
     */
    private Set<String> enabledExternalWireNames() {
        AbstractAiSession registered = SessionRegistry.get(session.id());
        return registered == null ? Set.of() : ExternalToolCatalog.wireNamesFor(registered);
    }

    private void openSessionConfig() {
        // The tools the AI can see, computed before the dialog: it applies its values to session.settings() in place on
        // OK, and the inter-AI comms and idle-timer settings change the visible tools as well as the group switches.
        Map<McpToolEnum, McpToolInterface> toolHandlers = McpInstructionRegistry.getHandlers(session.aiType());
        Set<McpToolEnum> toolsBefore = McpToolRestartFlow.exposedTools(session.settings(), toolHandlers);
        // The enabled external tools, before the dialog for the same reason. Enabling one needs a restart like a built-in group.
        Set<String> externalBefore = enabledExternalWireNames();
        AiSessionSettingsDialog dlg = AiSessionSettingsDialog.show(session);
        if (dlg.getResultConfig() == null) {
            return;
        }
        if (dlg.getResultName() != null && !dlg.getResultName().isBlank()) {
            setDisplayName(dlg.getResultName());
            setName(dlg.getResultName());
            session.setName(dlg.getResultName());
            updateTabTooltip();
        }
        if (dlg.getResultDescription() != null) {
            session.setDescription(dlg.getResultDescription().isBlank() ? null : dlg.getResultDescription());
        }
        settingsSaver.requestSave();
        // Update broker registration based on the inter-AI comms setting WITHOUT
        // routing through unregister() unnecessarily. unregister() is the
        // session-EXIT path: it drains this session's inbox and falsely notifies
        // peers the session exited. register() is idempotent and preserves the
        // existing inbox, so only unregister when actually turning comms OFF.
        boolean interAiOn = session.allowsInterAiComms();
        AiSessionInboxBroker broker = AiSessionInboxBroker.getInstance();
        if (interAiOn) {
            broker.register(session);
        }
        else {
            if (broker.isActive(session.id())) {
                broker.unregister(session.id());
            }
        }
        // Keep the session set on the ContextProvider either way — credentials
        // must keep flowing even with inter-AI comms off. buildPreamble() gates
        // the inter-AI capability blurb on the live comms setting on its own.
        refreshSessionIdentity();
        infoBar.setSaveHistory(session.settings().effectiveSaveHistory());
        infoBar.setAutoAccept(session.settings().effectiveAutoAccept());
        if (aiBackend != null) {
            aiBackend.applySessionSettings(session.settings());
        }
        infoBarGate.deliver(ext -> ext.onSessionSettingsChanged(session.settings()));
        // Immediately propagate restrictToProjectFiles to the MCP hook server's
        // scope map so file-tool permission changes take effect on the next tool
        // call, not only after the next user submit.
        refreshMcpSessionScope();
        // Switching a group off is already enforced; switching one on only reaches the AI after a restart. Prompted here,
        // once the dialog has closed and the settings are saved. Every non-Ollama backend resumes its conversation.
        McpToolRestartFlow.onConfigChanged(session.aiType(), aiBackend != null && aiBackend.isRunning(), toolsBefore,
                                           McpToolRestartFlow.exposedTools(session.settings(), toolHandlers), externalBefore,
                                           enabledExternalWireNames(),
                                           toolRestart::request);
    }

    /**
     * Closes this tab without asking and permanently deletes its session. Returns at once; the future completes when
     * the stored session has been removed.
     */
    public CompletableFuture<Void> closeAndDelete() {
        historyManager = null;
        CompletableFuture<Void> deleted = settingsSaver.deleteAndAbandon();
        skipClosePrompt = true;
        close();
        return deleted;
    }

    @Override
    public boolean canClose() {
        if (skipClosePrompt) {
            return true;
        }
        if (PluginSettings.isSaveSessionOnCloseIfTicked()) {
            if (!isSaveHistoryEnabled()) {
                deleteSessionOnClose();
            }
            return true;
        }
        Object[] options = {"Delete session", "Keep for later", "Cancel"};
        int choice = DialogPlacement.showOptionDialog(
                this,
                "Close \"" + session.name() + "\"?\n\nDelete removes the session and its history permanently.",
                "Close Session",
                JOptionPane.YES_NO_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                options,
                options[1]);
        if (choice == 2 || choice < 0) {
            return false;
        }
        if (choice == 0) {
            deleteSessionOnClose();
        }
        return true;
    }

    private void deleteSessionOnClose() {
        historyManager = null; // prevent componentHidden/componentClosed from recreating deleted dir
        settingsSaver.deleteAndAbandon();
    }

    @Override
    public CompletableFuture<String> promptForExecutable(String dialogTitle, String executableName) {
        CompletableFuture<String> future = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle(dialogTitle);
            fc.setFileSelectionMode(JFileChooser.FILES_ONLY);
            fc.setFileFilter(new FileFilter() {
                @Override
                public boolean accept(File f) {
                    return f.isDirectory() || f.getName().equals(executableName) || f.getName().startsWith(executableName + ".");
                }

                @Override
                public String getDescription() {
                    return executableName + " executable";
                }
            });
            fc.setAcceptAllFileFilterUsed(true);
            File startDir = new File("/usr/bin");
            if (!startDir.isDirectory()) {
                startDir = new File(System.getProperty("user.home"));
            }
            fc.setCurrentDirectory(startDir);
            int result = fc.showOpenDialog(this);
            future.complete(result == JFileChooser.APPROVE_OPTION ? fc.getSelectedFile().getAbsolutePath() : null);
        });
        return future;
    }

    /**
     * Creates the backend and has it tell us when a send stops counting as busy. A turn's closing event can be handled
     * before the send has returned from the backend, while {@code isBusy()} still reports it, and
     * {@link #refreshInputEnabled()} would then leave the input locked with nothing left to unlock it.
     */
    private AiImplementation createBackend() {
        AiImplementation backend = new AiTypeRegistry().create(session.aiType(), this, this);
        backend.setBusyStateListener(() -> SwingUtilities.invokeLater(() -> {
            if (aiBackend == backend) {
                refreshInputEnabled();
            }
        }));
        return backend;
    }

    @Override
    public void componentOpened() {
        // Red until the AI process reports READY (or stays red on a startup failure).
        setTabStatus(TabStatus.FATAL);

        initializeSessionComponents();

        if (aiBackend == null) {
            aiBackend = createBackend();
            installInfoBarExtension();
        }

        if (openProjectsListener == null) {
            openProjectsListener = evt -> {
                if (!OpenProjects.PROPERTY_OPEN_PROJECTS.equals(evt.getPropertyName())) {
                    return;
                }
                refreshMcpSessionScope();
                File sessionDir = aiBackend != null ? aiBackend.getSessionWorkingDir() : null;
                if (sessionDir == null) {
                    sessionDir = chosenSessionDir;
                }
                if (sessionDir == null) {
                    return;
                }
                String sessionPath = sessionDir.getPath();
                boolean stillOpen = Arrays.stream(OpenProjects.getDefault().getOpenProjects())
                        .anyMatch(p -> sessionPath.startsWith(p.getProjectDirectory().getPath()));
                if (!stillOpen) {
                    SwingUtilities.invokeLater(()
                            -> infoBar.setStatusMessage("Session project closed — ↻ New to switch projects"));
                }
            };
            OpenProjects.getDefault().addPropertyChangeListener(openProjectsListener);
        }
        // loadHistory() now loads/parses off the EDT and resolves the session dir
        // itself once it (asynchronously) finishes — see loadHistory() below.
        loadHistory(startAiProcess());
        if (aiBackend != null && lifecycleListeners.isEmpty()) {
            // registerLifecycleListeners() (Claude) synchronously stats/reads
            // ~/.claude/.credentials.json via AnthropicApiClient.refreshCredentialsState()
            // before kicking off its own async model/usage fetches. lifecycleListeners
            // is a CopyOnWriteArrayList so it's safe to populate off the EDT.
            AiImplementation backendForListeners = aiBackend;
            PERSIST_EXECUTOR.execute(() -> backendForListeners.registerLifecycleListeners(this));
        }
        SwingUtilities.invokeLater(() -> fireListenerEvent(SessionLifecycleListener::onSessionStarted));
        if (session.allowsInterAiComms()) {
            AiSessionInboxBroker.getInstance().register(session);
        }
        refreshSessionIdentity();
        // Register session file scope with MCP server when it is already available.
        // startAiProcess() refreshes it again after async backend startup completes,
        // which closes the null-server race during session open.
        refreshMcpSessionScope();
        if (aiTypePropertyListener == null) {
            aiTypePropertyListener = this::handleAiTypeProperty;
            AiTypePropertyBus.getInstance().addListener(session.aiType(), aiTypePropertyListener);
        }
        if (globalPropertyListener == null) {
            globalPropertyListener = this::handleGlobalProperty;
            GlobalPropertyBus.getInstance().addListener(globalPropertyListener);
        }
    }

    @Override
    public void addListener(SessionLifecycleListener listener) {
        lifecycleListeners.add(listener);
    }

    private void fireListenerEvent(Consumer<SessionLifecycleListener> event) {
        lifecycleListeners.forEach(event);
    }

    private void handleAiTypeProperty(AiPropertyEvent event) {
        infoBarGate.deliver(ext -> ext.onPropertyEvent(event));
    }

    private void handleGlobalProperty(AiPropertyEvent event) {
        if (event instanceof AiInboxMessageEvent ime && session.id().equals(ime.targetSessionId())) {
            SwingUtilities.invokeLater(() -> handleInboxMessageOnEdt(ime));
        }
    }

    private void handleInboxMessageOnEdt(AiInboxMessageEvent message) {
        drawInboxMessageIfNew(message.messageId(),
                              NotificationUtil.formatInboxMessage(message.fromName(), message.subject()));
    }

    private void drawInboxMessageIfNew(String messageId, String text) {
        if (messageId == null || messageId.isBlank() || !drawnInboxIds.add(messageId)) {
            return;
        }
        if (drawnInboxIds.size() > MAX_DRAWN_INBOX_IDS) {
            drawnInboxIds.remove(drawnInboxIds.iterator().next());
        }
        assistantStream.showSystemNotice(text);
    }

    private void initializeSessionComponents() {
        if (contextProvider == null) {
            contextProvider = new ContextProvider(fo -> updateContextLabel());
            contextProvider.start();
        }
        if (historyManager == null) {
            historyManager = new HistoryPersistenceManager(
                    sessionPersistenceManager.historyPath(session.id()));
        }
        updateContextLabel(); // initial
    }

    private void refreshMcpSessionScope() {
        List<File> dirs = contextProvider != null ? contextProvider.getAllOpenProjectDirs() : List.of();
        refreshMcpSessionScope(dirs);
    }

    private void refreshMcpSessionScope(List<File> dirs) {
        Object mcpObj = aiBackend != null ? aiBackend.getMcpServer() : null;
        if (mcpObj instanceof McpHookServer mcp) {
            boolean restrict = session.settings() != null
                    && session.settings().effectiveRestrictToProjectFiles();
            mcp.updateSessionScope(session.id(), session.aiType(), dirs != null ? dirs : List.of(), restrict);
        }
    }

    /**
     * Restarts the backend process so it picks up a changed tool set, resuming the same conversation. Reuses the
     * open-from-history sequence: stop, start, then resume the stored session id once the start has completed. Only
     * called through {@link #toolRestart}, so never mid-turn. A backend that is not running needs nothing — its next
     * start already carries the new tools. EDT only.
     */
    private void restartBackendForToolChange() {
        AiImplementation backend = aiBackend;
        if (backend == null || !backend.isRunning()) {
            return;
        }
        String resumeId = backend.getSessionId();
        // From here until finishToolRestart the process is being replaced and the conversation is not yet resumed:
        // input stays disabled and any submit is stashed, so nothing reaches the new process as a fresh conversation.
        toolRestart.restartStarted();
        refreshInputEnabled();
        infoBar.setStatusMessage("Restarting " + session.aiType().displayName() + " to apply tool changes...");
        try {
            backend.stop();
            startAiProcess().whenComplete((ignored, ex) -> SwingUtilities.invokeLater(
                    () -> finishToolRestart(backend, resumeId, ex != null || !backend.isRunning())));
        }
        catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Restarting the backend for a tool change failed", e);
            finishToolRestart(backend, null, true);
        }
    }

    /**
     * Second half of {@link #restartBackendForToolChange}, once the new process is up: resume the conversation FIRST,
     * then replay whatever was stashed while the process was down. The order matters — a prompt sent before the resume
     * goes out as a brand-new conversation and the history is lost.
     * <p>
     * When the restart {@code failed} there is no conversation to resume into, so nothing stashed is replayed: that
     * would put the user's text into a fresh conversation. It stays stashed, and the user is told.
     */
    private void finishToolRestart(AiImplementation backend, String resumeId, boolean failed) {
        try {
            boolean restarted = failed ? toolRestart.restartFailed() : toolRestart.restartFinished(() -> {
                if (aiBackend != backend) {
                    return; // the tab was closed while restarting
                }
                if (resumeId == null || resumeId.isBlank()) {
                    throw new IllegalStateException("No conversation id is available to resume after a tool-change restart");
                }
                backend.resumeSession(resumeId);
                if (contextProvider != null) {
                    contextProvider.resetSentContext();
                }
            }, () -> {
                                                                                           });
            if (aiBackend != backend) {
                return;
            }
            refreshInputEnabled();
            if (!restarted) {
                boolean kept = pendingSubmitText != null || pendingSubmitAgentOnlyText != null;
                String notice = "Restarting " + session.aiType().displayName() + " to apply tool changes failed."
                        + (kept ? " Your message is kept and is sent when the session starts again." : "");
                infoBar.setStatusMessage(notice);
                assistantStream.showSystemNotice(notice);
            }
            else if (pendingSubmitText != null || pendingSubmitAgentOnlyText != null) {
                replayPendingSubmit();
            }
            else {
                flushPendingNotifications();
            }
        }
        finally {
            // A tool change requested while this restart was in flight was only remembered; the restart counted as busy
            // until now, so nothing else would run it before the next turn ends.
            maybeRunDeferredToolRestart();
        }
    }

    /**
     * Sends what was stashed while the backend was down or restarting. Both halves are replayed: the one-argument form
     * would drop a stashed build report or inbox block.
     */
    private void replayPendingSubmit() {
        if (pendingSubmitText == null && pendingSubmitAgentOnlyText == null) {
            return;
        }
        String queued = pendingSubmitText != null ? pendingSubmitText : "";
        String queuedAgentOnly = pendingSubmitAgentOnlyText;
        pendingSubmitText = null;
        pendingSubmitAgentOnlyText = null;
        handleSubmit(queued, false, queuedAgentOnly);
    }

    /**
     * Gives a deferred tool restart its chances to run. Called wherever the session may have just gone idle; once now
     * and once after the current event has finished, because a backend may clear its busy state only after it has
     * emitted the event that brought us here.
     */
    private void maybeRunDeferredToolRestart() {
        toolRestart.onMaybeIdle();
        SwingUtilities.invokeLater(toolRestart::onMaybeIdle);
    }

    /**
     * Gives {@code session} an MCP routing id that no other live session of the same type owns, generating one if it
     * has none. The MCP server resolves a session endpoint by routing id, so two sessions sharing one would be served
     * each other's tools. A clash can only come from duplicated session files or settings; the later session to start
     * gets a fresh id. Sessions are compared by identity, so the session's own wrappers in {@code live} do not count.
     *
     * @return true if the session's settings changed and must be saved
     */
    static boolean claimUniqueMcpRoutingId(AiSession session, Collection<AbstractAiSession> live) {
        AiSessionSettings settings = session.settings();
        boolean generated = settings.mcpRoutingId() == null;
        String id = settings.ensureMcpRoutingId();
        boolean ownedByAnother = live.stream().anyMatch(other -> other.getAiSession() != session
                && other.getType() == session.aiType()
                && other.getSettings() != null
                && id.equals(other.getSettings().mcpRoutingId()));
        if (ownedByAnother) {
            settings.setMcpRoutingId(UUID.randomUUID().toString());
            return true;
        }
        return generated;
    }

    /**
     * Starts the backend, or joins the start that is already running: see {@link #startFlight}. EDT only.
     */
    private CompletableFuture<Void> startAiProcess() {
        return startFlight.start(this::launchAiProcess);
    }

    static boolean shouldRefuseDisabledType(AiTypeEnum type, boolean enabled) {
        return !enabled;
    }

    private CompletableFuture<Void> launchAiProcess() {
        CompletableFuture<Void> ret = new CompletableFuture<>();
        if (shouldRefuseDisabledType(session.aiType(), new AiTypeRegistry().getSettings(session.aiType()).enabled())) {
            String msg = session.aiType().displayName() + " is disabled — enable it in Tools > Options > Advanced > " + session.aiType().displayName();
            if (infoBar != null) {
                infoBar.setStatusMessage(msg);
            }
            if (conversationPanel != null) {
                conversationPanel.addSystemMessage(msg);
            }
            startupResolved = true;
            refreshInputEnabled();
            ret.complete(null);
            return ret;
        }
        if (aiBackend != null) {
            boolean settingsChanged = McpToolFirstStartConfig.initialize(session.settings());
            // Before the backend is handed its endpoint URL: the routing id must exist, be unique among the live
            // sessions of this type, and be saved with the rest of the settings.
            settingsChanged |= claimUniqueMcpRoutingId(session, SessionRegistry.allSessions());
            if (settingsChanged) {
                updateSessionSettings(session.settings());
            }
            AiImplementation backend = aiBackend;
            backend.setCurrentSession(session);
            // startWithDiscovery() itself locates the CLI executable (PATH scan +
            // well-known-location stat calls) and, if missing, blocks on the
            // ExecutablePrompter dialog — all on the calling thread. Run the whole
            // call off the EDT so opening/creating a session never blocks the UI.
            final int generation = lifecycleGeneration;
            AtomicReference<Throwable> startupFailure = new AtomicReference<>();
            try {
                PERSIST_EXECUTOR.execute(() -> {
                    try {
                        // A tab closed while this task was queued must not spawn a process nobody owns.
                        if (generation == lifecycleGeneration) {
                            backend.startWithDiscovery(null);
                        }
                    }
                    catch (RuntimeException | Error e) {
                        startupFailure.set(e);
                    }
                    finally {
                        // Must run even if startWithDiscovery() throws — otherwise `ret`
                        // never completes and loadHistoryInBackground()'s future.get()
                        // blocks its PERSIST_EXECUTOR thread forever (pool is bounded and
                        // shared with history load/save, so repeated failures exhaust it).
                        SwingUtilities.invokeLater(() -> {
                            if (generation != lifecycleGeneration) {
                                // Closed while starting: componentClosed has already stopped and dropped the backend it
                                // knew about, but this start may have finished after that. Stop what it left running.
                                stopAbandonedBackend(backend);
                                ret.complete(null);
                                return;
                            }
                            Throwable failure = startupFailure.get();
                            if (failure != null) {
                                ret.completeExceptionally(failure);
                                return;
                            }
                            refreshMcpSessionScope();
                            backend.onStarted(AiTopComponent.this);
                            ret.complete(null);
                            // A tool change asked for during the start was only remembered; nothing else would run it.
                            maybeRunDeferredToolRestart();
                        });
                    }
                });
            }
            catch (RejectedExecutionException e) {
                ret.completeExceptionally(e);
            }

            return ret;
        }
        ret.complete(null);
        return ret;
    }

    private static void stopAbandonedBackend(AiImplementation backend) {
        try {
            backend.stop();
        }
        catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Error stopping a backend that finished starting after its tab was closed", e);
        }
    }

    /**
     * Resolve (or prompt the user to choose) the working directory for this session. No-op if already set. Must be
     * called on the EDT.
     */
    private void resolveSessionDir() {
        if (chosenSessionDir != null) {
            return;
        }
        // Honour the project the session was created for before falling back to ambiguity resolution
        if (session.projectPath() != null) {
            File dir = new File(session.projectPath());
            if (dir.isDirectory()) {
                chosenSessionDir = dir;
                return;
            }
        }
        if (contextProvider == null) {
            return;
        }

        if (!contextProvider.isWorkingDirectoryAmbiguous()) {
            chosenSessionDir = contextProvider.resolveWorkingDirectory();
            return;
        }

        Project[] candidates = contextProvider.getProjectCandidates();
        switch (candidates.length) {
            case 0 ->
                chosenSessionDir = new File(System.getProperty("user.home"));
            case 1 ->
                chosenSessionDir = new File(candidates[0].getProjectDirectory().getPath());
            default -> {
                String[] names = new String[candidates.length];
                for (int i = 0; i < candidates.length; i++) {
                    names[i] = candidates[i].getProjectDirectory().getName();
                }
                Window dialogParent = SwingUtilities.getWindowAncestor(this);
                if (dialogParent == null) {
                    dialogParent = WindowManager.getDefault().getMainWindow();
                }
                String chosen = (String) DialogPlacement.showInputDialog(
                        dialogParent,
                        "Multiple projects are open.\nWhich should " + session.aiType().displayName() + " use as its working directory?",
                        "Select Working Project",
                        JOptionPane.QUESTION_MESSAGE,
                        null,
                        names,
                        names[0]);
                if (chosen == null) {
                    chosen = names[0]; // cancelled — fall back to first
                }
                final String finalChosen = chosen;
                int idx = 0;
                for (int i = 0; i < names.length; i++) {
                    if (names[i].equals(finalChosen)) {
                        idx = i;
                        break;
                    }
                }
                chosenSessionDir = new File(candidates[idx].getProjectDirectory().getPath());
            }
        }
    }

    private void updateContextLabel() {
        if (contextLabel == null) {
            return;
        }
        if (contextProvider == null) {
            contextLabel.setText("No file open");
            return;
        }
        // getContextHeaderText is safe to call from any thread; UI update on EDT
        String text = contextProvider.getContextHeaderText();
        SwingUtilities.invokeLater(() -> contextLabel.setText(text));
    }

    @Override
    public void componentHidden() {
        saveHistory();
    }

    @Override
    public void componentClosed() {
        // First, so a start or restart still running on the executor sees the tab is gone before it spawns or reports.
        lifecycleGeneration++;
        // A tool change waiting for the turn to end has no tab left to apply to.
        toolRestart.cancel();
        drainPendingInteractions();
        try {
            BuildQueue.getInstance().cancelForSession(session.id());
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error cancelling queued/running builds during session close", e);
        }
        try {
            IdleWatcherRegistry.getInstance().onSessionClosed(session.id());
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error notifying idle watcher registry during session close", e);
        }
        AiSessionInboxBroker.getInstance().unregister(session.id());
        // Remove the open-projects listener BEFORE unregistering the session, so it can
        // never re-register (resurrect) the session via updateSessionScope. Once removed,
        // no queued property-change event can fire, making the ordering self-evidently safe
        // rather than relying on componentClosed and the listener both running on the EDT.
        try {
            if (openProjectsListener != null) {
                OpenProjects.getDefault().removePropertyChangeListener(openProjectsListener);
                openProjectsListener = null;
            }
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error removing openProjectsListener during session close", e);
        }
        // Unregister session file scope from MCP server
        Object mcpObj = aiBackend != null ? aiBackend.getMcpServer() : null;
        if (mcpObj instanceof McpHookServer mcpServer) {
            mcpServer.unregisterSession(session.id());
        }
        // The tab is closing — NOT necessarily the session being deleted (the user may have
        // chosen "Keep for later" in canClose(), which runs before this). Its pasted-image
        // temp files are working data for the CURRENT tab, not part of what "keep for later"
        // promises to preserve, so they are swept here regardless of that choice. Async: a
        // recursive directory delete must not stall the EDT while other sessions are mid-turn.
        // A no-op if the session was instead permanently deleted (deleteSessionOnClose already
        // removed everything, tmp/ included, moments before this runs).
        try {
            TempFileRegistry.cleanupSessionAsync(session.id());
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error sweeping temp dir during session close", e);
        }
        try {
            if (aiTypePropertyListener != null) {
                AiTypePropertyBus.getInstance().removeListener(session.aiType(), aiTypePropertyListener);
                aiTypePropertyListener = null;
            }
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error removing aiTypePropertyListener during session close", e);
        }
        try {
            if (globalPropertyListener != null) {
                GlobalPropertyBus.getInstance().removeListener(globalPropertyListener);
                globalPropertyListener = null;
            }
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error removing globalPropertyListener during session close", e);
        }
        // Close the open bubble and draw queued rows first, so they reach the saved transcript; reset() below drops any left.
        assistantStream.endTurn();
        saveHistory();
        try {
            if (contextProvider != null) {
                contextProvider.setSession(null);
                contextProvider.stop();
                contextProvider = null;
            }
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error stopping contextProvider during session close", e);
        }
        infoBarGate.dispose();
        lifecycleListeners.clear();
        infoBar.resetSessionClock();
        sessionClockStarted = false;
        try {
            if (aiBackend != null) {
                aiBackend.stop();
                aiBackend = null;
            }
        }
        catch (Exception e) {
            LOG.log(Level.WARNING, "Error stopping aiBackend during session close", e);
        }
        assistantStream.reset();
        cancelledThisTurn = false;
    }

    @Override
    public int getPersistenceType() {
        return TopComponent.PERSISTENCE_NEVER;
    }

    @Override
    public void setDisplayName(String name) {
        super.setDisplayName(name + " - AI");
        updateTabHtmlName();
    }

    @Override
    public String getHtmlDisplayName() {
        return buildTabHtml();
    }

    /**
     * The tab label: a status-coloured bullet followed by the escaped display name. One source of truth, so what
     * {@link #getHtmlDisplayName()} returns and what {@link #updateTabHtmlName()} pushes cannot drift apart.
     */
    private String buildTabHtml() {
        String safeName = getDisplayName().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<html><font color='" + tabStatusColor() + "'>&#9679;</font> " + safeName + "</html>";
    }

    /**
     * Pushes the tab label to the window system, but only when it actually changed.
     *
     * <p>
     * setHtmlDisplayName fires a property change and NetBeans re-parses this HTML to repaint the tab strip, so a
     * redundant call is real work for no visible difference — and most calls ARE redundant. setSendEnabled routes
     * through setTabStatus on every refreshInputEnabled, and during a turn the status is already THINKING, so a
     * streaming session repainted its tab continuously to render a byte-identical string. Genuine state changes still
     * repaint; only the no-ops are dropped.
     */
    private void updateTabHtmlName() {
        String html = buildTabHtml();
        if (html.equals(lastTabHtml)) {
            return;
        }
        lastTabHtml = html;
        setHtmlDisplayName(html);
    }

    /**
     * Tab tooltip: "&lt;name&gt; - &lt;AiType&gt; - Ai Coder".
     */
    private void updateTabTooltip() {
        setToolTipText(session.name() + " - " + session.aiType().displayName() + " - Ai Coder");
    }

    private String tabStatusColor() {
        return resolvedTabStatusColor(tabStatus, thinkingFlashActive);
    }

    /**
     * Single source of truth for the tab status circle (the HTML dot in the tab name — NetBeans's tab strip doesn't
     * reliably honour setIcon() here).
     */
    private void setTabStatus(TabStatus status) {
        tabStatus = status;
        if (status != TabStatus.THINKING) {
            // Leaving THINKING entirely cancels any in-flight flash pulse so it
            // can't fire later and stomp on the new (non-orange) status.
            thinkingFlashActive = false;
            if (thinkingFlashTimer != null) {
                thinkingFlashTimer.stop();
            }
        }
        updateTabHtmlName();
        // Idle-watcher hooks live here because setTabStatus is the single source of truth for busy/idle: the turn
        // lifecycle, connect/disconnect and error paths all converge on it, so watching it — not each of its call sites — is
        // what guarantees the idle clock starts and stops exactly when a turn does.
        IdleWatcherRegistry registry = IdleWatcherRegistry.getInstance();
        switch (status) {
            case THINKING ->
                registry.onSessionBusy(session.id());
            case READY, FATAL ->
                registry.onSessionIdle(session.id());
            case AWAITING_USER -> {
                // Mid-turn approval is not idle: the target is still inside its turn, waiting on the user.
            }
        }
    }

    /**
     * Enter the "blocked waiting on user" state: mark the diff as pending, disable input, and switch the tab dot to
     * white ({@code AWAITING_USER}). Called from all four panels that block on user interaction (question, confirm,
     * non-MCP diff, permission diff).
     * <p>
     * Do NOT collapse this into {@code refreshInputEnabled()} — when {@code aiBackend == null} that method takes the
     * early-return branch and would ENABLE the input while a panel is on screen. The direct disables here are
     * intentional.
     */
    private void enterAwaitingUserState() {
        if (aiBackend != null) {
            aiBackend.setPendingDiff(true);
        }
        inputField.setEnabled(false);
        sendButton.setEnabled(false);
        setTabStatus(TabStatus.AWAITING_USER);
    }

    /**
     * Records a THINKING-flash request. Non-EDT callers coalesce to at most one pending invokeLater; repeated requests
     * while that runnable or the timer is already active just push the deadline out.
     */
    private void requestThinkingFlash() {
        thinkingFlashDeadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(THINKING_FLASH_MS);
        if (SwingUtilities.isEventDispatchThread()) {
            thinkingFlashRequestQueued.set(false);
            flashThinking();
            return;
        }
        if (thinkingFlashRequestQueued.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(() -> {
                thinkingFlashRequestQueued.set(false);
                flashThinking();
            });
        }
    }

    /**
     * Briefly flashes the THINKING (orange) status dot yellow for {@link #THINKING_FLASH_MS} whenever AI output arrives
     * while a turn is in flight, then reverts to plain orange. EDT-only: callers must use requestThinkingFlash()
     * off-thread.
     */
    private void flashThinking() {
        if (tabStatus != TabStatus.THINKING) {
            return;
        }
        if (!thinkingFlashActive) {
            thinkingFlashActive = true;
            updateTabHtmlName();
        }
        if (thinkingFlashTimer == null) {
            thinkingFlashTimer = new Timer(THINKING_FLASH_MS, e -> {
                                       thinkingFlashActive = false;
                                       if (tabStatus == TabStatus.THINKING) {
                                           updateTabHtmlName();
                                       }
                                   });
            thinkingFlashTimer.setRepeats(false);
        }
        long remainingNanos = Math.max(0L, thinkingFlashDeadlineNanos - System.nanoTime());
        long delayMillis = TimeUnit.NANOSECONDS.toMillis(remainingNanos);
        if (TimeUnit.MILLISECONDS.toNanos(delayMillis) < remainingNanos) {
            delayMillis++;
        }
        int delay = (int) Math.max(1L, delayMillis);
        thinkingFlashTimer.setInitialDelay(delay);
        thinkingFlashTimer.setDelay(delay);
        thinkingFlashTimer.restart();
    }

    /**
     * Called from the backend event thread — coalesce the flash pulse request, then dispatch full event handling to the
     * EDT.
     */
    @Override
    public void onAiProcessEvent(AiProcessEvent event) {
        if (tabStatus == TabStatus.THINKING && isVisibleChatOutput(event)) {
            requestThinkingFlash();
        }
        SwingUtilities.invokeLater(() -> handleEvent(event));
    }

    /**
     * True for events that actually render new AI-generated content in the chat panel. Internal/plumbing events (status
     * updates, impl events, turn boundaries) must not trigger the THINKING flash pulse — only output the user can
     * actually see arriving should. Mirrors handleEvent()'s own rendering conditions: an empty TextDeltaEvent renders
     * nothing, and a ToolUseEvent only renders a diff when it's a file modification AND MCP isn't active (MCP-active
     * sessions render file edits via PermissionEvent instead) — otherwise every Read/Bash/Grep/MCP tool call would
     * flash the tab despite adding nothing visible to the chat.
     */
    private boolean isVisibleChatOutput(AiProcessEvent event) {
        if (event instanceof TextDeltaEvent td) {
            return td.text() != null && !td.text().isEmpty();
        }
        if (event instanceof ToolUseEvent tu) {
            return tu.isFileModification() && (aiBackend == null || !aiBackend.isMcpActive());
        }
        return event instanceof PermissionEvent || event instanceof MultiPermissionEvent
                || event instanceof AskUserQuestionEvent || event instanceof ConfirmEvent;
    }

    private void handleEvent(AiProcessEvent event) {
        if (aiBackend == null) {
            return; // stale invokeLater fired after close
        }
        // The flash pulse is requested in onAiProcessEvent() before this event
        // is dispatched; handleEvent() only does the full per-event UI work.
        if (event instanceof TextDeltaEvent td) {
            if (cancelledThisTurn) {
                return;
            }
            assistantStream.onTextDelta(td.text());
        }
        else if (event instanceof TurnCompleteEvent) {
            cancelledTurnJustCompleted = cancelledThisTurn;
            cancelledThisTurn = false;
            assistantStream.endTurn();
            // The backend formats the reason text and sends it on the event. ANSWERED has no chat message.
            TurnCompleteEvent turnComplete = (TurnCompleteEvent) event;
            String turnEndMessage = turnComplete.message();
            if (turnComplete.reason() != null && turnComplete.reason() != TurnEndReason.ANSWERED
                    && turnEndMessage != null && !turnEndMessage.isBlank()) {
                assistantStream.showSystemNotice(turnEndMessage);
            }
            // The AI has returned to a non-thinking state. If a question or
            // permission request is still open, the AI has stopped waiting for it
            // — e.g. its own tool-call timeout fired before our 300s one — so it is
            // orphaned. Resolve each: this unblocks the still-waiting tool, greys
            // the panel, and records the outcome, rather than leaving a live-looking
            // question the AI will never receive an answer to.
            for (Runnable c : new ArrayList<>(pendingResponseCancellers)) {
                c.run();
            }
            pendingResponseCancellers.clear();
            checkForFileChanges();
            saveHistory();
            fireListenerEvent(SessionLifecycleListener::onTurnComplete);
            // Only report idle if nothing is queued to run next - see
            // flushPendingNotifications. A mail interrupt ends the Claude turn and
            // the queued message immediately starts another, so announcing idle
            // first showed a green tab and an enabled input between the two.
            //
            // The empty-queue explanation is offered here because that is the case where the session read the mail
            // itself during the interrupted turn and nothing else is left to tell it the abort was not a user
            // rejection.
            if (aiBackend == null || !aiBackend.isWorkInFlight()) {
                if (!flushPendingNotifications() && !explainInboxInterruptIfNeeded()) {
                    leaveBusy();
                    infoBar.setStatusMessage("Ready...");
                    refreshInputEnabled();
                    // A submit stashed while the backend was starting is replayed by READY, but a stash can also be
                    // left behind here (e.g. it was made after that READY). Only when the session is truly idle and
                    // not mid-restart, which has its own replay once the conversation is resumed.
                    if (!toolRestart.isRestartInFlight() && aiBackend != null && aiBackend.isRunning()
                            && (pendingSubmitText != null || pendingSubmitAgentOnlyText != null)) {
                        replayPendingSubmit();
                    }
                }
            }
            // Idle only if nothing queued took the session straight into another turn — backendBusy says so.
            maybeRunDeferredToolRestart();
        }
        else if (event instanceof PolicyRefusalEvent refusalEvent) {
            // RECORDED, NEVER SHOWN: nothing is drawn, no status is set, nothing is added to history. It is consumed a
            // moment later, when this turn's completion event arrives, into an agent-only notice — see
            // consumePolicyRefusalNotice.
            pendingPolicyRefusals.addAll(refusalEvent.refusals());
        }
        else if (event instanceof McpSteeringRefusalEvent steeringEvent) {
            // RECORDED, NEVER SHOWN: the steering text is delivered only in the agent-only follow-up turn.
            pendingMcpSteerings.addAll(steeringEvent.refusals());

        }
        else if (event instanceof AskUserQuestionEvent aqe) {
            assistantStream.splitNow();
            enterAwaitingUserState();
            Runnable aqeCanceller = () -> aqe.response().complete(null);
            pendingResponseCancellers.add(aqeCanceller);
            conversationPanel.showQuestion(aqe);
            aqe.response().whenComplete((answer, ex) -> SwingUtilities.invokeLater(() -> {
                pendingResponseCancellers.remove(aqeCanceller);
                if (aiBackend != null) {
                    aiBackend.setPendingDiff(false);
                }
                if (answer != null && !answer.isBlank()) {
                    assistantStream.showSystemNotice(NotificationUtil.formatAnswer(answer));
                }
                else {
                    // No answer — timed out or the turn was cancelled. Record it in
                    // history so the conversation shows the question was asked and
                    // never submitted; the live QuestionPanel is transient and gone
                    // after a save/restore.
                    assistantStream.showSystemNotice(
                            NotificationUtil.formatUnansweredQuestion(aqe.questions()));
                }
                refreshInputEnabled();
            }));
        }
        else if (event instanceof ConfirmEvent ce) {
            if (shouldAutoAccept(ce, infoBar.isAutoAccept())) {
                assistantStream.closeAndDrawNow();
                assistantStream.showSystemNotice(
                        NotificationUtil.formatAutoAccepted(ce.toolName(), confirmLabel(ce)));
                ce.response().complete(PermissionDecision.allowed());
                return;
            }
            assistantStream.splitNow();
            enterAwaitingUserState();
            awaitApproval(ce.response());
            Runnable canceller = () -> ce.response().complete(PermissionDecision.denied("cancelled"));
            pendingResponseCancellers.add(canceller);
            conversationPanel.showConfirm(ce, session.aiType().confirmAcceptTooltip(),
                                          session.aiType().confirmRejectTooltip());
            ce.response().whenComplete((decision, ex) -> SwingUtilities.invokeLater(() -> {
                pendingResponseCancellers.remove(canceller);
                if (aiBackend != null) {
                    aiBackend.setPendingDiff(false);
                }
                if (decision != null && decision.allow()) {
                    assistantStream.showSystemNotice(NotificationUtil.formatFileAcceptedTool(ce.toolName(), confirmLabel(ce)));
                }
                else if (decision != null && decision.message() == null) {
                    assistantStream.showSystemNotice(NotificationUtil.formatFileRejectedTool(ce.toolName(), confirmLabel(ce)));
                }
                else if (decision != null) {
                    assistantStream.showSystemNotice(NotificationUtil.formatFileRejectedTool(ce.toolName(), confirmLabel(ce), decision.message()));
                }
                refreshInputEnabled();
            }));
        }
        else if (event instanceof PermissionEvent pe) {
            assistantStream.markParagraphBreak();
            assistantStream.splitNow();
            showPermissionDiff(pe);
        }
        else if (event instanceof MultiPermissionEvent mpe) {
            assistantStream.markParagraphBreak();
            assistantStream.splitNow();
            showMultiPermissionReview(mpe);
        }
        else if (event instanceof ToolUseEvent tu) {
            if (cancelledThisTurn) {
                return;
            }
            assistantStream.markParagraphBreak();
            assistantStream.splitNow();
            if (tu.isFileModification() && (aiBackend == null || !aiBackend.isMcpActive())) {
                diffShownForCurrentTurn = true;
                showDiff(tu);
            }
        }
        else if (event instanceof StatusEvent se) {
            switch (se.type()) {
                case BUSY ->
                    // Work the backend runs itself (a compaction, a backend-initiated turn). Locked until it closes.
                    enterBusy(se.cancellable(), se.text());
                case READY -> {
                    infoBar.setStatusMessage(se.text());
                    if (!sessionClockStarted) {
                        infoBar.startSessionClock();
                        sessionClockStarted = true;
                    }
                    // Not while a tool-change restart is resuming the conversation: anything delivered now would reach
                    // the new process as a fresh conversation. finishToolRestart flushes once it has resumed.
                    boolean closesWork = startupResolved && !toolRestart.isRestartInFlight();
                    startupResolved = true;
                    leaveBusy();
                    if (assistantStream.hasPendingNotices()) {
                        assistantStream.splitNow();
                    }
                    // READY after startup closes non-turn work (a compaction). Mail that arrived meanwhile was held by
                    // flushPendingNotifications (the backend was busy); deliver it now rather than at some later
                    // TurnComplete. The startup READY does not flush: that path is unchanged.
                    if (closesWork && (flushPendingNotifications() || explainInboxInterruptIfNeeded())) {
                        return;
                    }
                    refreshInputEnabled();
                    // Process is up and idle — clear any red/fatal state to green.
                    setTabStatus(TabStatus.READY);
                    // Replay BOTH halves. Calling the one-argument form here would pass null agent-only text and
                    // discard a stashed build report or inbox block outright — the payload would have survived the
                    // restart only to be dropped on the way back in.
                    if (!toolRestart.isRestartInFlight()) {
                        replayPendingSubmit();
                    }
                    maybeRunDeferredToolRestart();
                }
                case STOPPED -> {
                    cancelledThisTurn = false;
                    infoBar.setStatusMessage(se.text());
                    leaveBusy();
                    assistantStream.endTurn();
                    drainPendingInteractions();
                    refreshInputEnabled();
                    maybeRunDeferredToolRestart();
                }
                case EXITED, FAILED -> {
                    // A dead backend needs no restart: its next start already carries the new tool set.
                    toolRestart.cancel();
                    if (shouldClearPendingSubmitAfterBackendExit(toolRestart.isRestartInFlight())) {
                        // Cleared with it: a payload stashed for a process that then died must not ride out on some
                        // later, unrelated turn. A tool-change replacement is different: finishToolRestart must keep
                        // its stash so it can report the restart failure and avoid sending it into a fresh conversation.
                        pendingSubmitText = null;
                        pendingSubmitAgentOnlyText = null;
                    }
                    startupResolved = true;
                    leaveBusy();
                    // Close the streaming bubble first, exactly as INTERRUPTED does below. A backend dying mid-response
                    // leaves one open, and nothing else here clears it: the notice then renders after the text it cut
                    // off, and every later addSystemMessage lands on top of an orphaned bubble — including the deferred
                    // mail notice on the next restart.
                    assistantStream.endTurn();
                    assistantStream.showSystemNotice(se.text());
                    infoBar.setStatusMessage("Ready...");
                    if (aiBackend != null) {
                        aiBackend.setPendingDiff(false);
                    }
                    refreshInputEnabled();
                    // Abnormal exit / failure (incl. auth) — show red. Input stays
                    // enabled (refreshInputEnabled above) so the user can retry; this
                    // must run after it to override the green it would otherwise set.
                    setTabStatus(TabStatus.FATAL);
                }
                case INTERRUPTED -> {
                    // Turn aborted mid-stream but the process is alive. Post a visible
                    // system message so the user isn't left with silent no-output; the
                    // TurnCompleteEvent that follows finalises the turn and returns to Ready.
                    // Close the streaming bubble first: by definition there is one open
                    // here, so without it the abort notice renders after text it aborted.
                    infoBar.hideStop();
                    if (conversationPanel != null) {
                        assistantStream.endTurn();
                        assistantStream.showSystemNotice(se.text());
                    }
                }
                default ->
                    // A null tooltip shows the label text, as every backend but OpenAI Compatible sends.
                    infoBar.setStatusMessage(se.text(), se.tooltip());
            }
        }
        else if (event instanceof SystemNotificationEvent sn) {
            // Backends raise these while a reply may continue, so the sequencer chooses a safe split point.
            assistantStream.showSystemNotice(sn.text());
        }
        else if (event instanceof AiProcessImplEvent si) {
            infoBarGate.deliver(ext -> ext.onAiProcessImplEvent(si));
        }
    }

    private void handleSubmit(String text) {
        handleSubmit(text, true);
    }

    private void handleSubmit(String text, boolean userInitiated) {
        handleSubmit(text, userInitiated, null);
    }

    /**
     * @param agentOnlyText text the assistant must receive but the user must NOT see. APPENDED to the prompt and
     * omitted from {@code conversationPanel.addUserMessage}, which is the single call that feeds both the transcript
     * and saved history — so nothing hidden here can reappear on reload.
     * <p>
     * ORDER IS LOAD-BEARING, not incidental: the prompt is composed as the visible text, then
     * {@link #SYSTEM_CUT_MARKER}, then the agent-only block. Everything the user should see comes before the cut and
     * everything hidden after it. Putting the agent-only block FIRST — as an earlier iteration did — moves the marker
     * ahead of anything visible and hides the very thing the user asked to keep.
     * <p>
     * Deferred inbox mail is folded into the AGENT-ONLY text near the top of this method, not into the visible text as
     * it once was: its identifying block is an instruction addressed to the model, and pasting it into the transcript
     * showed the user a wall of {@code id=..., from=...} as though they had typed it. The user gets one system line
     * instead. It remains impossible to lose because the agent-only half is always part of what the model receives and
     * is on its own enough to submit a turn.
     * <p>
     * Same split the {@code TmpMarkerExpander} block below already uses in the other direction: what the agent receives
     * and what the user sees are deliberately not the same string. Used for the mail-interrupt explanation, which is
     * written for the model — it is long, it is about protocol rather than about the user's work, and the user asked
     * not to have it in their conversation. The wording itself is unchanged: it is a correctness mechanism that cost
     * two false "the user rejected this" reports to earn, so it is hidden, never shortened.
     * <p>
     * When {@code text} is blank and only hidden text exists, NOTHING is rendered — no empty bubble.
     */
    private void handleSubmit(String text, boolean userInitiated, String agentOnlyText) {
        boolean hasVisible = text != null && !text.isBlank();
        boolean hasHidden = agentOnlyText != null && !agentOnlyText.isBlank();
        if (!hasVisible && !hasHidden) {
            return;
        }
        if (text == null) {
            text = "";
        }
        // Also stashed while a tool-change restart is resuming the conversation, even though the new process may already
        // be up: a prompt sent before the resume would start a fresh conversation. finishToolRestart replays it.
        if (aiBackend != null && (!aiBackend.isRunning() || toolRestart.isRestartInFlight())) {
            // BOTH halves are stashed. Keeping only the visible one used to be harmless, because everything a
            // notification had to say was visible; it is not any more. A build result finishing while the backend is
            // stopped composes an EMPTY visible string and a full agent-only report, so stashing only `text` threw the
            // entire payload away and the AI was never told its build had finished.
            boolean alreadyStarting = toolRestart.isRestartInFlight()
                    || pendingSubmitText != null || pendingSubmitAgentOnlyText != null;
            pendingSubmitText = pendingSubmitText == null || pendingSubmitText.isBlank() ? text
                                : text.isBlank() ? pendingSubmitText : pendingSubmitText + "\n\n" + text;
            if (hasHidden) {
                pendingSubmitAgentOnlyText = pendingSubmitAgentOnlyText == null || pendingSubmitAgentOnlyText.isBlank()
                                             ? agentOnlyText : pendingSubmitAgentOnlyText + "\n\n" + agentOnlyText;
            }
            if (!alreadyStarting) {
                infoBar.setStatusMessage("Starting " + session.aiType().displayName() + "...");
                startAiProcess();
            }
            return;
        }
        // Deferred mail rides out with this turn. The identifying block goes to the ASSISTANT, appended to the
        // agent-only text; the user gets one system line saying it happened. Putting it in the visible text instead
        // printed a wall of "id=..., replyToId=..., from=..." into the transcript as though the user had typed it.
        //
        // Still impossible to lose, which is what the visible append was protecting: the agent-only block is always
        // part of what the model receives, and handleSubmit submits whenever EITHER half is non-blank.
        //
        // DRAINED BELOW THE EARLY RETURN, deliberately. That branch keeps only pendingSubmitText and discards the
        // agent-only text entirely, so draining above it emptied the queue into a value that was then thrown away —
        // mail gone from the transcript AND from the model, which is the exact failure the old visible-append
        // assertion existed to prevent. Left queued, it is picked up when StatusEvent READY re-enters this method
        // with the stashed text, and survives an EXITED/FAILED restart rather than being consumed by it.
        String deferredForAgent = null;
        List<AbstractNotification> drainedMail = List.of();
        synchronized (this) {
            if (!deferredNotifications.isEmpty()) {
                drainedMail = List.copyOf(deferredNotifications);
                String deferred = deferredNotifications.stream()
                        .filter(AbstractNotification::shouldDeliver)
                        // Same rule as combinedAgentOnlyText, deliberately identical: blank counts as absent. The two
                        // paths disagreeing is what hid the dropped-notification hole — one of them worked, so the
                        // other's gap never showed.
                        .map(n -> n.agentOnlyText() == null || n.agentOnlyText().isBlank() ? n.text() : n.agentOnlyText())
                        .filter(t -> t != null && !t.isBlank())
                        // Blank line between entries, matching combinedAgentOnlyText. These two paths compose the same
                        // kind of text for the same reader and had drifted to different separators, so two deferred
                        // messages ran together here while the same pair arriving through the flush were spaced. The
                        // rule for this pair is that they agree — it is their disagreeing that hid the dropped
                        // notification hole once already.
                        .collect(Collectors.joining("\n\n"));
                deferredNotifications.clear();
                if (!deferred.isEmpty()) {
                    deferredForAgent = deferred;
                }
            }
        }
        boolean deliveringMail = deferredForAgent != null;
        List<AbstractNotification> mailToRestore = deliveringMail ? drainedMail : List.of();
        if (deferredForAgent != null) {
            agentOnlyText = agentOnlyText == null || agentOnlyText.isBlank() ? deferredForAgent
                            : agentOnlyText + "\n\n" + deferredForAgent;
            hasHidden = true;
        }
        File workDir = chosenSessionDir != null ? chosenSessionDir
                       : contextProvider != null ? contextProvider.resolveWorkingDirectory()
                         : new File(System.getProperty("user.home"));
        if (workDir == null) {
            workDir = new File(System.getProperty("user.home"));
        }
        List<File> projectDirs = contextProvider != null
                                 ? contextProvider.getAllOpenProjectDirs()
                                 : List.of();

        String sessionInstructions = session.settings() != null
                                     ? session.settings().sessionInstructions() : null;
        // Expand @tmp.<filename> markers to the absolute path ONLY in what the agent
        // receives — `text` itself is left untouched below for display and history, so
        // the transcript keeps showing the short marker the user actually typed/pasted.
        TmpMarkerExpander.Result tmpExpansion = TmpMarkerExpander.expand(text, session);
        // The visible text ALWAYS goes to the agent, and the agent-only block is WRAPPED and appended after it.
        //
        // Recomputed from the current text rather than from the flag taken on entry. Branching on the stale flag once
        // dropped deferred mail from the prompt entirely, because the no-visible-text branch never used expandedText()
        // at all. Deferred mail no longer grows `text` — it is folded into agentOnlyText above, and `hasHidden` is
        // updated with it — but the recomputation stays: it is correct by construction rather than by coincidence, and
        // the next thing to append to the visible text must not resurrect that bug.
        String visibleForAgent = tmpExpansion.expandedText();
        // Composed by composeAgentBlock, which picks a per-block nonce that NEITHER half contains, so content cannot
        // forge the delimiters and nothing is stripped or escaped — the payload reaches the model byte-for-byte.
        // Payload text really does contain the literal tag: a build log quoting it, or a peer message about this
        // mechanism. This is the heredoc/MIME answer, choosing a delimiter the payload provably lacks rather than one
        // merely unlikely to appear.
        //
        // EXTRACTED rather than left inline so that property can be tested on real output. handleSubmit cannot be
        // instantiated in a unit test, so while the composition lived here every nonce assertion was made against the
        // SOURCE TEXT of these lines — and none of them could tell a working nonce from a dead one.
        //
        // Still gated on hasHidden, not on agentOnlyText alone: that flag is what the deferred-mail fold above sets,
        // and keeping the composition dependent on it is what pins fold, flag and composition into one ordered chain.
        String agentText = composeAgentBlock(visibleForAgent, hasHidden ? agentOnlyText : null);
        ContextProvider.SentContext sentContextBefore = contextProvider != null
                                                        ? contextProvider.captureSentContext() : null;
        String fullPrompt = contextProvider != null
                            ? contextProvider.buildPreamble(agentText, sessionInstructions)
                            : agentText;
        boolean instructionsIncluded = contextProvider != null
                && contextProvider.consumeSessionInstructionsInjected();
        // A genuine new turn starts clean: anything that arrived during the PREVIOUS turn has
        // either been flushed or explained by now, and carrying the flag forward would explain
        // an interruption that did not happen.
        if (userInitiated) {
            mailArrivedDuringTurn = false;
            // The ONLY place the budget for plugin-started wake-ups after a policy refusal is refilled: a person sent a
            // message. The wake-up turn itself arrives here with userInitiated=false, so it can never refill its own
            // budget, and that is what bounds the automatic turns whatever the agent does.
            policyRefusalBudget.reset();
            mcpSteeringBudget.reset();
        }
        // The single call that feeds BOTH the transcript and saved history, so skipping it for a hidden-only submit
        // keeps the text out of the panel and out of any reload.
        //
        // Tested against the CURRENT text, not the flag from entry: deferred inbox notifications may have arrived in it
        // since. Using the stale flag hid real mail from the user on a notice-only turn.
        if (!text.isBlank()) {
            conversationPanel.addUserMessage(text, userInitiated);
        }
        for (String missingName : tmpExpansion.missingFiles()) {
            conversationPanel.addSystemMessage("Could not find pasted file @tmp." + missingName
                    + " — it may have been cleaned up, so the agent will see the marker text instead of the file.");
        }
        if (deliveringMail) {
            conversationPanel.addSystemMessage("Delivered pending inbox messages");
        }
        if (instructionsIncluded) {
            conversationPanel.addSystemMessage("Session Instructions Sent");
        }
        // A turn the user sent: locked from this moment, Stop shown (a turn can always be cancelled). The backend sends
        // no BUSY for it; the turn's TurnCompleteEvent (or STOPPED/FAILED/EXITED) closes it.
        enterBusy(true, "Thinking…");
        diffShownForCurrentTurn = false;
        snapshotActiveFile();
        // Refresh the MCP file-access scope to the currently-open projects so a
        // project opened after session start is reachable by plugin tools too
        // (the CLI already gets it via --add-dir / projectDirs below).
        refreshMcpSessionScope(projectDirs);
        if (aiBackend != null) {
            if (contextProvider != null) {
                aiBackend.updatePinnedContext(
                        contextProvider.buildIdentityBlock(),
                        contextProvider.buildProjectBaseline(),
                        session.settings() == null ? null : session.settings().sessionInstructions());
            }
            // Nothing that says "delivered" happens until the backend has the prompt. A Stop that drops a send still
            // queued behind a recycle would otherwise leave the instructions recorded as sent, the baseline believed
            // sent and the drained inbox mail gone, none of which reached the model.
            Runnable handedOver = () -> runOnEdt(() -> {
                if (instructionsIncluded) {
                    recordInstructionsDelivered(sessionInstructions);
                }
            });
            Runnable notDelivered = () -> runOnEdt(() -> {
                if (deliveringMail || instructionsIncluded) {
                    String pending = deliveringMail && instructionsIncluded
                                     ? "pending inbox messages and session instructions"
                                     : deliveringMail ? "pending inbox messages" : "session instructions";
                    assistantStream.showSystemNotice("Not sent — " + pending + " will go with your next message");
                }
                if (contextProvider != null && sentContextBefore != null) {
                    contextProvider.restoreSentContext(sentContextBefore);
                }
                if (!mailToRestore.isEmpty()) {
                    synchronized (this) {
                        deferredNotifications.addAll(0, mailToRestore);
                    }
                }
            });
            aiBackend.sendPrompt(fullPrompt, workDir, projectDirs, handedOver, notDelivered);
        }
        setSendEnabled(false);
    }

    private static void runOnEdt(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        }
        else {
            SwingUtilities.invokeLater(task);
        }
    }

    private void setSendEnabled(boolean enabled) {

        inputField.setCanSend(enabled);
        sendButton.setEnabled(enabled);
        // enabled  => ready/idle (green); disabled => a turn is in flight (orange).
        // A fatal error overrides this back to red explicitly via setTabStatus(FATAL).
        setTabStatus(enabled ? TabStatus.READY : TabStatus.THINKING);
    }

    /**
     * Locks the session for work — the user pressed Send, or the backend reported BUSY. Stop is shown only when
     * {@code cancellable}.
     */
    private void enterBusy(boolean cancellable, String status) {
        backendBusy = true;
        infoBar.setBusy(true, cancellable);
        setSendEnabled(false);
        if (status != null) {
            infoBar.setStatusMessage(status);
        }
    }

    /**
     * The backend has closed its work. Callers then decide what comes next — refresh the input, or hand straight over
     * to a queued turn.
     */
    private void leaveBusy() {
        backendBusy = false;
        infoBar.setBusy(false, false);
    }

    private void refreshInputEnabled() {
        boolean wasDisabled = !inputField.isEnabled();
        if (!startupResolved || toolRestart.isRestartInFlight()) {
            inputField.setEnabled(false);
            inputField.setCanSend(false);
            sendButton.setEnabled(false);
            return;
        }
        if (aiBackend == null) {
            inputField.setEnabled(true);
            setSendEnabled(true);
            if (wasDisabled) {
                fireListenerEvent(SessionLifecycleListener::onChatEnabled);
            }
            return;
        }
        if (aiBackend.isPendingDiff()) {
            inputField.setEnabled(false);
            inputField.setCanSend(false);
            sendButton.setEnabled(false);
            setTabStatus(TabStatus.AWAITING_USER);
        }
        else {
            inputField.setEnabled(true);
            // backendBusy is the contract; aiBackend.isBusy() is a safety net that can only keep the session locked
            // longer, never unlock it early — it covers a backend still mid-work whose closing event is in flight.
            setSendEnabled(!backendBusy && !aiBackend.isBusy());
            if (wasDisabled) {
                fireListenerEvent(SessionLifecycleListener::onChatEnabled);
            }
        }
    }

    /**
     * Stop only ASKS the backend to cancel. It used to unlock the input itself, which during a compaction — where the
     * backend was not "processing" — reopened chat while the compaction was still running. Now the session stays locked
     * until the backend closes the work (STOPPED, TurnComplete, READY, FAILED or EXITED). The one exception is a
     * backend that was already idle: there is nothing to wait for, so the lock is released at once.
     */
    private void cancelCurrentRequest() {
        cancelledThisTurn = true;
        fireListenerEvent(SessionLifecycleListener::onStopRequested);
        boolean backendWasBusy = aiBackend != null && aiBackend.isBusy();
        if (aiBackend != null) {
            aiBackend.cancel();
        }
        infoBar.hideStop();
        assistantStream.endTurn();
        drainPendingInteractions();
        infoBar.setStatusMessage("Stopped at user's request");
        if (!backendWasBusy) {
            leaveBusy();
        }
        refreshInputEnabled();
        fireListenerEvent(SessionLifecycleListener::onStopped);
    }

    private void drainPendingInteractions() {
        for (AiDiffTopComponent diff : new ArrayList<>(openDiffs)) {
            diff.cancelAndClose();
        }
        openDiffs.clear();
        for (Runnable canceller : new ArrayList<>(pendingResponseCancellers)) {
            canceller.run();
        }
        pendingResponseCancellers.clear();
        clearPendingDiffAndRefreshInput();
    }

    private void clearPendingDiffAndRefreshInput() {
        if (aiBackend != null) {
            aiBackend.setPendingDiff(false);
        }
        refreshInputEnabled();
    }

    /**
     * Arms the shared deadline for a prompt that blocks this session. The session flag is live state for peer tools;
     * the future is still the sole decision authority, so an answer and timeout cannot both win.
     */
    private void awaitApproval(CompletableFuture<PermissionDecision> response) {
        session.setAwaitingApproval(true);
        ApprovalDeadline.arm(response, TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis(),
                             PermissionDecision.denied(ApprovalDeadline.TIMEOUT_REASON),
                             () -> SwingUtilities.invokeLater(() -> {
                                 session.setAwaitingApproval(false);
                                 clearPendingDiffAndRefreshInput();
                             }));
        // Keep UI state synchronized even when a backend completes the future directly; without this,
        // the panel/input can remain stuck in awaiting-approval after a non-UI decision.
        response.whenComplete((decision, error) -> SwingUtilities.invokeLater(() -> {
            session.setAwaitingApproval(false);
            clearPendingDiffAndRefreshInput();
        }));
    }

    // --- AiSessionHost ---
    @Override
    public File resolveWorkDir() {
        File workDir = chosenSessionDir != null ? chosenSessionDir
                       : contextProvider != null ? contextProvider.resolveWorkingDirectory()
                         : new File(System.getProperty("user.home"));
        return workDir != null ? workDir : new File(System.getProperty("user.home"));
    }

    private void launchInTerminal() {
        String executableName = aiBackend == null ? null : aiBackend.terminalExecutableName().orElse(null);
        if (executableName == null) {
            return;
        }
        int choice = DialogPlacement.showConfirmDialog(this,
                                                       "Open '" + executableName + "' executable in new terminal window?",
                                                       "Launch terminal", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }

        RequestProcessor.getDefault().execute(() -> {
            TerminalLaunch launch = aiBackend == null ? null : aiBackend.terminalLaunch().orElse(null);
            if (launch == null) {
                String message = "The '" + executableName + "' executable could not be located. Set it in Tools > "
                        + "Options > AI Coder.";
                SwingUtilities.invokeLater(() -> DialogPlacement.showMessageDialog(this, message, "Launch terminal",
                                                                                   JOptionPane.ERROR_MESSAGE));
                return;
            }

            File workDir = resolveWorkDir();
            List<File> projectDirs = contextProvider != null ? contextProvider.getAllOpenProjectDirs() : List.of();
            try {
                TerminalUtil.openInTerminal(workDir, launch.command(workDir, projectDirs));
            }
            catch (IOException e) {
                String detail = e.getMessage();
                String message = detail == null || detail.isBlank()
                                 ? "Could not open a terminal window." : "Could not open a terminal window: " + detail;
                SwingUtilities.invokeLater(() -> DialogPlacement.showMessageDialog(this, message, "Launch terminal",
                                                                                   JOptionPane.ERROR_MESSAGE));
            }
        });
    }

    public AiSession getSession() {
        return session;
    }

    @Override
    public AiSessionSettings getSessionSettings() {
        return session.settings();
    }

    /**
     * Called from any thread — several {@code AiSessionHost.updateSessionSettings} callers reach this off the EDT (a
     * backend's clear-invalid-effort callback firing from its own turn thread, an ACP/handshake thread signalling
     * session establishment), and every bar combo change reaches it on the EDT.
     * {@code infoBar.setAutoAccept}/{@code setSaveHistory} are themselves EDT-safe (see
     * {@link AiInfoBar#setAutoAccept}), so no marshalling is needed here. The save is queued on
     * {@link #PERSIST_EXECUTOR} and returns at once, because it takes a cross-process file lock with no timeout.
     * {@link #refreshSessionIdentity()} only touches a plain (non-Swing) field, so it is safe on any thread too.
     */
    @Override
    public void updateSessionSettings(AiSessionSettings newConfig) {
        infoBar.setAutoAccept(newConfig.effectiveAutoAccept());
        infoBar.setSaveHistory(newConfig.effectiveSaveHistory());
        settingsSaver.requestSave();
        refreshSessionIdentity();
    }

    /**
     * Creates the backend's info bar extension and installs it. Must run on the EDT: the backend seeds the extension
     * with cached state while building it, and the extension's methods are only ever called there.
     */
    private void installInfoBarExtension() {
        assert SwingUtilities.isEventDispatchThread() : "createInfoBarExtension must run on the EDT";
        AiInfoBarExtension ext = aiBackend.createInfoBarExtension(session, this);
        if (ext != null) {
            infoBar.setExtension(ext);
            infoBarGate.install(ext);
        }
    }

    private void showDiff(ToolUseEvent tu) {
        String fp = tu.filePath();
        if (fp == null || fp.isBlank()) {
            LOG.log(Level.WARNING, "File modification event has null/empty path — ignoring");
            return;
        }
        String proposed = tu.proposedContent() != null ? tu.proposedContent() : "";
        String original = tu.originalContent() != null ? tu.originalContent() : "";

        enterAwaitingUserState();
        assistantStream.closeAndDrawNow();
        conversationPanel.addSystemMessage(NotificationUtil.formatToolActionQuestion(tu.toolName(), shortPath(fp)));

        AiDiffTopComponent diff = new AiDiffTopComponent(fp, original, proposed, session.name());
        final AiImplementation backendSnap = aiBackend;
        File wdResolved = chosenSessionDir != null ? chosenSessionDir
                          : contextProvider != null ? contextProvider.resolveWorkingDirectory()
                            : new File(System.getProperty("user.home"));
        final File wd = wdResolved != null ? wdResolved : new File(System.getProperty("user.home"));
        List<File> pd = contextProvider != null
                        ? contextProvider.getAllOpenProjectDirs() : List.of();
        diff.addDecisionListener(new DiffDecisionListener() {
            @Override
            public void onAccepted(String message) {
                openDiffs.remove(diff);
                if (backendSnap != null) {
                    backendSnap.setPendingDiff(false);
                    backendSnap.sendPrompt(appendDecisionMessage("Changes accepted.", message), wd, pd);
                }
                assistantStream.showSystemNotice(NotificationUtil.formatFileAcceptedTool(tu.toolName(), shortPath(fp)));
                refreshInputEnabled();
            }

            @Override
            public void onRejected(String message) {
                openDiffs.remove(diff);
                try {
                    Files.write(Path.of(fp), RefactoringProvider.encodeText(original, RefactoringProvider.resolveCharset(fp)));
                    // This write bypasses NetBeans, so its cached copy still holds the edit the user just rejected.
                    // Without the refresh the editor can keep showing the rejected text, and worse, the next
                    // ApplyEdit matches against that stale copy and writes it back — silently undoing the revert.
                    FileUtils.refreshAfterWrite(fp);
                    LOG.log(Level.INFO, "Reverted {0} after user rejected AI''s edit", fp);
                }
                catch (IOException e) {
                    LOG.log(Level.WARNING, "Could not revert " + fp, e);
                }
                if (backendSnap != null) {
                    backendSnap.setPendingDiff(false);
                    backendSnap.sendPrompt(appendDecisionMessage("Changes rejected, file reverted.", message), wd, pd);
                }
                assistantStream.showSystemNotice(NotificationUtil.formatFileRejectedTool(tu.toolName(), shortPath(fp), message));
                refreshInputEnabled();
            }
        });
        openDiffs.add(diff);
        diff.open();
        diff.requestActive();
    }

    private void snapshotActiveFile() {
        preEditFilePath = null;
        preEditFileContent = null;
        if (contextProvider == null) {
            return;
        }
        FileObject fo = contextProvider.getActiveFile();
        if (fo == null) {
            return;
        }
        final String foPath = fo.getPath();
        RequestProcessor.getDefault().execute(() -> {
            try {
                Path p = Path.of(foPath);
                if (Files.exists(p) && !Files.isDirectory(p)) {
                    String content = RefactoringProvider.decodeText(Files.readAllBytes(p), RefactoringProvider.resolveCharset(foPath));
                    SwingUtilities.invokeLater(() -> {
                        preEditFilePath = foPath;
                        preEditFileContent = content;
                    });
                }
            }
            catch (IOException e) {
                LOG.log(Level.FINE, "Could not snapshot active file", e);
            }
        });
    }

    private void showPermissionDiff(PermissionEvent pe) {
        if (infoBar.isAutoAccept()) {
            LOG.log(Level.INFO, "Auto-accepted: {0} {1}", new Object[]{pe.label(), pe.filePath()});
            assistantStream.closeAndDrawNow();
            assistantStream.showSystemNotice(NotificationUtil.formatAutoAccepted(pe.label(), shortPath(pe.filePath())));
            pe.response().complete(PermissionDecision.allowed());
            return;
        }

        String fp = pe.filePath();
        // Fail closed: never allow a file mutation we cannot preview.
        if (fp == null || fp.isBlank()) {
            LOG.log(Level.WARNING, "Permission event missing file path — denying");
            pe.response().complete(PermissionDecision.denied("Access denied: missing file path"));
            return;
        }

        enterAwaitingUserState();
        awaitApproval(pe.response());

        RequestProcessor.getDefault().execute(() -> {
            String original = "";
            try {
                Path p = Path.of(fp);
                if (Files.exists(p)) {
                    original = RefactoringProvider.decodeText(Files.readAllBytes(p), RefactoringProvider.resolveCharset(fp));
                }
            }
            catch (IOException e) {
                LOG.log(Level.WARNING, "Could not read file for permission diff — denying: " + fp, e);
                SwingUtilities.invokeLater(() -> {
                    clearPendingDiffAndRefreshInput();
                    assistantStream.showSystemNotice(
                            NotificationUtil.formatPermissionDenied(pe.label(), shortPath(fp),
                                                                    "could not read file for diff preview"));
                    if (!pe.response().isDone()) {
                        pe.response().complete(PermissionDecision.denied("Could not read file for diff preview"));
                    }
                });
                return;
            }
            final String orig = original;
            SwingUtilities.invokeLater(() -> finishPermissionDiff(pe, fp, orig));
        });
    }

    private void finishPermissionDiff(PermissionEvent pe, String fp, String original) {
        if (pe.response().isDone()) {
            clearPendingDiffAndRefreshInput();
            return;
        }
        if (aiBackend == null || !aiBackend.isProcessing()) {
            pe.response().complete(PermissionDecision.denied("Permission request cancelled"));
            clearPendingDiffAndRefreshInput();
            return;
        }
        PermissionDiffPolicy.Decision decision = PermissionDiffPolicy.decide(
                pe.toolName(), fp, original, pe.oldString(), pe.newString(), pe.writeContent(), pe.replaceAll());
        switch (decision.outcome()) {
            case DENY -> {
                LOG.log(Level.WARNING, "Permission denied for {0}: {1}", new Object[]{fp, decision.reason()});
                assistantStream.showSystemNotice(NotificationUtil.formatPermissionDenied(pe.label(), shortPath(fp), decision.reason()));
                pe.response().complete(PermissionDecision.denied(decision.reason()));
                clearPendingDiffAndRefreshInput();
                return;
            }
            case ALLOW_SILENT -> {
                pe.response().complete(PermissionDecision.allowed());
                clearPendingDiffAndRefreshInput();
                return;
            }
            case SHOW_DIFF -> {
                // fall through to open the panel
            }
        }

        final String prop = decision.proposedContent();
        if (prop == null) {
            pe.response().complete(PermissionDecision.denied("Could not build permission diff preview"));
            clearPendingDiffAndRefreshInput();
            return;
        }

        diffShownForCurrentTurn = true;
        assistantStream.closeAndDrawNow();
        conversationPanel.addSystemMessage(NotificationUtil.formatToolActionQuestion(pe.label(), shortPath(fp)));
        final Runnable canceller = () -> pe.response().complete(PermissionDecision.denied("Permission request cancelled"));
        pendingResponseCancellers.add(canceller);

        final String orig = original;

        SwingUtilities.invokeLater(() -> {
            if (aiBackend == null) {
                pendingResponseCancellers.remove(canceller);
                pe.response().complete(PermissionDecision.denied("Permission request cancelled"));
                clearPendingDiffAndRefreshInput();
                return;
            }
            AiDiffTopComponent diff = new AiDiffTopComponent(fp, orig, prop, session.name(), true);
            pe.response().whenComplete((panelDecision, error) -> SwingUtilities.invokeLater(() -> {
                if (openDiffs.remove(diff)) {
                    diff.cancelAndClose();
                }
            }));
            diff.addDecisionListener(new DiffDecisionListener() {
                @Override
                public void onAccepted(String message) {
                    openDiffs.remove(diff);
                    pendingResponseCancellers.remove(canceller);
                    pe.response().complete(PermissionDecision.allowed());
                    clearPendingDiffAndRefreshInput();
                    assistantStream.showSystemNotice(NotificationUtil.formatFileAcceptedTool(pe.label(), shortPath(fp)));
                    new Timer((int) TimeoutEnum.ACCEPTED_DIFF_REFRESH_DELAY_MILLIS.millis(),
                              ev -> FileUtils.refreshAfterWrite(fp)) {
                        {
                            setRepeats(false);
                            start();
                        }
                    };
                }

                @Override
                public void onRejected(String message) {
                    openDiffs.remove(diff);
                    pendingResponseCancellers.remove(canceller);
                    pe.response().complete(PermissionDecision.denied(message));
                    clearPendingDiffAndRefreshInput();
                    assistantStream.showSystemNotice(NotificationUtil.formatFileRejectedTool(pe.label(), shortPath(fp), message));
                }
            });
            openDiffs.add(diff);
            diff.open();
            diff.requestActive();
        });
    }

    /**
     * Entry point for a multi-file change set. The review object owns the batch for its whole life — it walks the items
     * in the AI-supplied order, accumulates the per-file decisions, produces the single aggregate reply and renders the
     * record written here. This method only decides between the auto-accept path and the interactive one; the walking
     * is {@link MultiReviewDriver}'s job.
     *
     * <p>
     * Auto-accept still constructs the review and still logs every file. Skipping it and losing the per-file record is
     * exactly the defect this feature replaces — a blind "Codex wants to modify 3 files".</p>
     */
    private void showMultiPermissionReview(MultiPermissionEvent mpe) {
        MultiPermissionReview review = new MultiPermissionReview(mpe, ProjectPathUtil::shortPath);

        if (infoBar.isAutoAccept()) {
            LOG.log(Level.INFO, "Auto-accepted multi-file change set of {0} files", mpe.items().size());
            assistantStream.closeAndDrawNow();
            review.autoAcceptAll();
            assistantStream.showSystemNotice(review.log());
            return;
        }

        enterAwaitingUserState();
        assistantStream.closeAndDrawNow();
        new MultiReviewDriver(review, mpe.items()).start();
    }

    private void checkForFileChanges() {
        if (diffShownForCurrentTurn) {
            return;
        }
        if (aiBackend != null && aiBackend.isMcpActive()) {
            return;
        }
        String fp = preEditFilePath;
        String original = preEditFileContent;
        preEditFilePath = null;
        preEditFileContent = null;
        if (fp == null || original == null) {
            return;
        }
        try {
            String current = RefactoringProvider.decodeText(Files.readAllBytes(Path.of(fp)), RefactoringProvider.resolveCharset(fp));
            if (!current.equals(original)) {
                LOG.log(Level.INFO, "File change detected via snapshot fallback: {0}", fp);
                ToolUseEvent tu = new ToolUseEvent("Edit", fp, current, original, ToolUseEvent.Kind.EDIT);
                showDiff(tu);
            }
        }
        catch (IOException e) {
            LOG.log(Level.FINE, "Could not check for file changes: {0}", fp);
        }
    }

    /**
     * Persists the instruction text just delivered, so it is not delivered again after an IDE restart.
     * {@code ContextProvider}'s own record is in-memory and is recreated whenever the session is opened, which is why
     * an ON_FIRST_REQUEST session used to re-send its instructions on the first message of every run while ON_START —
     * whose guard was already persisted — did not.
     */
    private void recordInstructionsDelivered(String instructions) {
        if (session == null) {
            return;
        }
        session.setLastInjectedInstructions(instructions);
        settingsSaver.requestSave();
    }

    private void deliverStartupInstructions() {
        if (session == null
                || session.sessionInstructionsDelivery() != SessionInstructionsDeliveryEnum.ON_START
                || session.isStartupInstructionsInjected()
                || aiBackend == null
                || !aiBackend.isRunning()
                || aiBackend.isProcessing()
                || session.settings() == null) {
            return;
        }
        String instructions = session.settings().sessionInstructions();
        if (instructions == null || instructions.isBlank()) {
            return;
        }
        List<File> projectDirs = contextProvider != null
                                 ? contextProvider.getAllOpenProjectDirs() : List.of();
        ContextProvider.SentContext sentContextBefore = contextProvider != null
                                                        ? contextProvider.captureSentContext() : null;
        String prompt = contextProvider != null
                        ? contextProvider.buildPreamble("", instructions)
                        : "## Session Instructions\n" + instructions;
        boolean preambleCarriedInstructions = contextProvider != null
                && contextProvider.consumeSessionInstructionsInjected();
        enterBusy(true, null);
        if (contextProvider != null) {
            aiBackend.updatePinnedContext(
                    contextProvider.buildIdentityBlock(),
                    contextProvider.buildProjectBaseline(),
                    instructions);
        }
        // Recorded as delivered only once the backend has the prompt. A Stop or Cancel that drops it while it is still
        // queued leaves the instructions pending, so the next attempt sends them, instead of the session believing for
        // good that they went.
        aiBackend.sendPrompt(prompt, resolveWorkDir(), projectDirs,
                             () -> runOnEdt(() -> {
                                 if (preambleCarriedInstructions) {
                                     assistantStream.showSystemNotice("Session Instructions Sent");
                                     recordInstructionsDelivered(instructions);
                                 }
                                 if (session != null) {
                                     session.setStartupInstructionsInjected(true);
                                     settingsSaver.requestSave();
                                 }
                             }),
                             () -> runOnEdt(() -> {
                                 if (contextProvider != null && sentContextBefore != null) {
                                     contextProvider.restoreSentContext(sentContextBefore);
                                 }
                             }));
        setSendEnabled(false);
    }

    /**
     * Loads and applies saved history for this session. Disk I/O and JSON parsing (and the stored-session-validity disk
     * scan) run off the EDT on {@link #PERSIST_EXECUTOR} so opening or creating a session never blocks the UI while its
     * (possibly large) history file loads; only the final UI/state mutations in {@link #applyLoadedHistory} run on the
     * EDT.
     */
    private void loadHistory(CompletableFuture<Void> future) {
        if (historyManager == null || !isSaveHistoryEnabled()) {
            future.whenCompleteAsync((ignored, ex) -> SwingUtilities.invokeLater(this::deliverStartupInstructions),
                                     PERSIST_EXECUTOR);
            SwingUtilities.invokeLater(this::resolveSessionDir);
            return;
        }
        HistoryPersistenceManager manager = historyManager;
        PERSIST_EXECUTOR.execute(() -> {
            loadHistoryInBackground(manager, future);
        });
    }

    /**
     * Runs off the EDT (see {@link #PERSIST_EXECUTOR}). Reads and parses the history file and checks stored-session
     * validity — both potentially slow disk operations — then hands the result to the EDT.
     */
    private void loadHistoryInBackground(HistoryPersistenceManager manager, CompletableFuture<Void> future) {
        LoadedHistory loaded;
        try {
            loaded = manager.load();
        }
        catch (IOException e) {
            LOG.log(Level.WARNING, "Could not load history", e);
            future.whenCompleteAsync((ignored, ex) -> SwingUtilities.invokeLater(this::deliverStartupInstructions), PERSIST_EXECUTOR);
            SwingUtilities.invokeLater(this::resolveSessionDir);
            return;
        }
        // Don't block this pool thread waiting for the AI backend to start —
        // register a continuation instead, so the thread is released back to
        // PERSIST_EXECUTOR while waiting and the stored-session check runs (as a
        // fresh PERSIST_EXECUTOR task) only once start() actually completes.
        // whenCompleteAsync (not thenRunAsync) so the check still runs even if
        // start() completes exceptionally, matching the old swallow-and-proceed
        // behavior of the blocking future.get().
        future.whenCompleteAsync((ignored, ex) -> applyLoadedHistoryAfterStart(loaded), PERSIST_EXECUTOR);
    }

    private void applyLoadedHistoryAfterStart(LoadedHistory loaded) {
        AiImplementation backend = aiBackend;
        boolean storedSessionValid = loaded.sessionId() != null && backend != null
                && backend.isStoredSessionValid(loaded.sessionId());
        SwingUtilities.invokeLater(() -> applyLoadedHistory(loaded, storedSessionValid));
    }

    /**
     * EDT-only: applies a background-loaded history result to this tab's conversation panel and session state, then
     * resolves the session working directory (which depends on {@code chosenSessionDir} possibly having just been set
     * from the loaded history). No-ops safely if the tab was closed while the history was loading.
     */
    private void applyLoadedHistory(LoadedHistory loaded, boolean storedSessionValid) {
        if (aiBackend == null) {
            resolveSessionDir();
            return; // stale invokeLater fired after close
        }
        if (session != null) {
            session.setInstructionsLoaded(loaded.instructionsLoaded());
        }
        if (loaded.messages().isEmpty() && loaded.sessionId() == null) {
            resolveSessionDir();
            deliverStartupInstructions();
            return;
        }
        if (loaded.workingDir() != null) {
            File savedDir = new File(loaded.workingDir());
            if (savedDir.isDirectory()) {
                chosenSessionDir = savedDir;
            }
        }
        if (!loaded.messages().isEmpty()) {
            conversationPanel.restoreHistory(loaded.messages());
        }
        if (loaded.sessionId() != null) {
            if (storedSessionValid) {
                aiBackend.resumeSession(loaded.sessionId());
                if (contextProvider != null) {
                    contextProvider.resetSentContext();
                }
            }
            else {
                LOG.log(Level.INFO, "Saved session {0} not found in AI storage — history kept, session will not resume", loaded.sessionId());
                if (historyManager != null) {
                    try {
                        historyManager.save(loaded.messages(), null, loaded.workingDir(), loaded.instructionsLoaded());
                    }
                    catch (IOException e) {
                        LOG.log(Level.WARNING, "Could not resave history after invalid stored session", e);
                    }
                }
            }
        }
        resolveSessionDir();
    }

    private boolean isSaveHistoryEnabled() {
        return session != null && session.settings() != null
               ? session.settings().effectiveSaveHistory() : PluginSettings.isSaveHistory();
    }

    private void saveHistory() {
        if (historyManager == null || !isSaveHistoryEnabled()) {
            return;
        }
        try {
            String sid = aiBackend != null ? aiBackend.getSessionId() : null;
            File wd = aiBackend != null ? aiBackend.getSessionWorkingDir() : null;
            if (wd == null) {
                wd = chosenSessionDir;
            }
            historyManager.save(conversationPanel.getHistory(), sid, wd != null ? wd.getPath() : null,
                                session != null && session.isInstructionsLoaded());
        }
        catch (IOException e) {
            LOG.log(Level.WARNING, "Could not save history", e);
        }
    }

    /**
     * Drives one {@link MultiPermissionReview} through the UI: shows the main-panel affordance, opens each file's diff
     * in turn, and tears the batch down on whichever exit path fires first.
     *
     * <p>
     * Every exit route funnels through {@link #finish()}, which closes anything this batch opened and writes the log
     * exactly once. That matters most on the paths the user did not choose: on a timeout or a turn cancellation a diff
     * panel may still be on screen, and leaving it there would show a panel whose decision has already been made.</p>
     *
     * <p>
     * All methods run on the EDT, matching the rest of this class; the file reads are the only work pushed off it.</p>
     */
    private final class MultiReviewDriver {

        private final MultiPermissionReview review;
        private final List<MultiPermissionItem> items;
        /**
         * Resolves the main-panel affordance. Held so teardown can complete it, which is what greys its buttons out —
         * otherwise a live-looking Accept/Reject would sit under a batch that has already been answered.
         */
        private final CompletableFuture<PermissionDecision> gate = new CompletableFuture<>();
        /**
         * Registered in {@code pendingResponseCancellers} so a stop, a turn end or the panel closing routes through
         * {@code review.cancelled(...)} rather than completing the response directly. The single-file canceller
         * completes the future as denied, which for a batch would bypass the review entirely: the log would be wrong,
         * and the backends would read a deliberate "no" where an interruption happened.
         */
        private final Runnable canceller;
        /**
         * ONE deadline for the whole batch, armed when the review starts and never re-armed per file. The set gets the
         * same total human-attention budget a single diff gets, so each panel after the first inherits whatever is left
         * of it — rather than N files silently buying N times the wait. Fires on the EDT, like everything else here.
         */
        private final Timer deadline;
        private AiDiffTopComponent openDiff;
        private boolean finished;

        MultiReviewDriver(MultiPermissionReview review, List<MultiPermissionItem> items) {
            this.review = review;
            this.items = items;
            this.canceller = () -> cancel(new CancellationException("Multi-file review cancelled"));
            this.deadline = new Timer((int) TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis(), ev -> expire());
            this.deadline.setRepeats(false);
        }

        void start() {
            session.setAwaitingApproval(true);
            pendingResponseCancellers.add(canceller);
            deadline.start();
            // Fail fast on anything unrenderable. An item with no proposed content is a file the user cannot review,
            // and the decided behaviour is that it declines the whole set — so say so NOW rather than after they have
            // stepped through the files that did render. Making them work first and then refusing is a worse version
            // of the same answer.
            MultiPermissionItem unrenderable = firstUnrenderable();
            if (unrenderable != null) {
                review.renderFailed(unrenderable.filePath());
                finish();
                return;
            }
            conversationPanel.showMultiConfirm(
                    ConfirmPanel.buildMultiConfirmPrompt(items.stream().map(i -> shortPath(i.filePath())).toList()),
                    gate);
            gate.whenComplete((decision, ex) -> SwingUtilities.invokeLater(() -> {
                if (review.isFinished()) {
                    return;
                }
                if (ex != null) {
                    cancel(ex);
                }
                else if (decision != null && decision.allow()) {
                    openNext();
                }
                else {
                    review.rejectAll();
                    finish();
                }
            }));
        }

        /**
         * The first item the producer could not render, or null if every file has proposed content. Checked once up
         * front rather than on arrival at each file — see {@link #start()}.
         */
        private MultiPermissionItem firstUnrenderable() {
            for (MultiPermissionItem item : items) {
                if (item.proposedContent() == null) {
                    return item;
                }
            }
            return null;
        }

        /**
         * Opens the diff for the item currently awaiting a decision. The file read is pushed off the EDT; a file that
         * cannot be read is a file the user cannot review, so it declines the whole set rather than falling back to a
         * blind yes/no.
         */
        private void openNext() {
            MultiPermissionItem item = review.currentItem();
            if (item == null) {
                finish();
                return;
            }
            String fp = item.filePath();
            if (fp == null || fp.isBlank()) {
                review.renderFailed(fp);
                finish();
                return;
            }
            RequestProcessor.getDefault().execute(() -> {
                String original = "";
                boolean readable = true;
                try {
                    Path p = Path.of(fp);
                    if (Files.exists(p)) {
                        original = RefactoringProvider.decodeText(Files.readAllBytes(p), RefactoringProvider.resolveCharset(fp));
                    }
                }
                catch (IOException | RuntimeException e) {
                    LOG.log(Level.WARNING, "Could not read file for multi-file review diff: " + fp, e);
                    readable = false;
                }
                final String orig = original;
                final boolean ok = readable;
                SwingUtilities.invokeLater(() -> {
                    if (review.isFinished()) {
                        return;
                    }
                    if (!ok) {
                        review.renderFailed(fp);
                        finish();
                        return;
                    }
                    openDiffFor(item, fp, orig);
                });
            });
        }

        private void openDiffFor(MultiPermissionItem item, String fp, String original) {
            if (aiBackend == null) {
                cancel(new CancellationException("Session closed during multi-file review"));
                return;
            }
            String proposed = item.proposedContent();
            if (proposed == null) {
                review.renderFailed(fp);
                finish();
                return;
            }
            diffShownForCurrentTurn = true;
            // Message field hidden: this batch answers with ONE aggregate decision, and that reply carries no
            // message or reason field, so anything typed here could never be delivered.
            AiDiffTopComponent diff = new AiDiffTopComponent(fp, original, proposed, session.name(), true, true);
            diff.addDecisionListener(new DiffDecisionListener() {
                @Override
                public void onAccepted(String message) {
                    forget(diff);
                    if (review.isFinished()) {
                        return;
                    }
                    review.accept();
                    if (review.isFinished()) {
                        finish();
                    }
                    else {
                        openNext();
                    }
                }

                @Override
                public void onRejected(String message) {
                    // Also fires when the user closes the diff tab without deciding, matching the
                    // single-file path: closing a diff is a rejection, not an interruption.
                    forget(diff);
                    if (review.isFinished()) {
                        return;
                    }
                    review.reject();
                    finish();
                }
            });
            openDiff = diff;
            openDiffs.add(diff);
            diff.open();
            diff.requestActive();
        }

        private void forget(AiDiffTopComponent diff) {
            openDiffs.remove(diff);
            if (openDiff == diff) {
                openDiff = null;
            }
        }

        /**
         * The turn was cancelled, the session stopped, or the component closed. Routes through the review so the
         * response completes EXCEPTIONALLY — that is how the backends tell an interruption from a deliberate "no".
         */
        private void cancel(Throwable cause) {
            review.cancelled(cause);
            finish();
        }

        /**
         * The whole-set deadline expired. Declines everything and tears down, so the user is not left looking at a
         * panel whose decision has already been made. Recorded as a timeout rather than a rejection: the reply is the
         * same either way, but the log must not attribute an expiry to the user.
         */
        private void expire() {
            if (review.isFinished()) {
                return;
            }
            LOG.log(Level.INFO, "Multi-file review timed out after {0} ms", TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis());
            review.timedOut();
            finish();
        }

        /**
         * Tears the batch down on whichever route got here first. Idempotent: the review resolves the response exactly
         * once, and this guard makes the UI side match, so the log is written once and no closed panel is closed twice.
         */
        private void finish() {
            if (finished) {
                return;
            }
            finished = true;
            // Stop the deadline on EVERY exit, not just its own. A timer left armed after the set resolved would fire
            // into a finished review, which is harmless because late calls are ignored — but relying on that would be
            // relying on a coincidence to cover a leak.
            deadline.stop();
            pendingResponseCancellers.remove(canceller);
            if (!gate.isDone()) {
                // Greys out the main-panel buttons. Re-enters this driver's own gate callback,
                // which returns immediately because the review is already finished.
                gate.complete(PermissionDecision.denied(null));
            }
            AiDiffTopComponent stillOpen = openDiff;
            openDiff = null;
            if (stillOpen != null) {
                openDiffs.remove(stillOpen);
                stillOpen.cancelAndClose();
            }
            assistantStream.showSystemNotice(review.log());
            session.setAwaitingApproval(false);
            clearPendingDiffAndRefreshInput();
        }
    }

    /**
     * Tab status-circle states. See the STATUS_HEX_* colour legend above.
     */
    enum TabStatus {
        READY,
        THINKING,
        FATAL,
        AWAITING_USER
    }

}
