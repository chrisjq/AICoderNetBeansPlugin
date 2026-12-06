package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionListener;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.border.TitledBorder;
import kiwi.ingenuity.netbeans.plugin.aicoder.AccessControlLabelEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.DatabaseAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.GitAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.WebRequestAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.ollama.settings.OllamaClientSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.ollama.settings.OllamaContextSettingsPanel;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionCreateSettingsPanel;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ui.FormLayoutUtil;

// Depends on the Ollama package for the deprecated Ollama (Local) type; removed with it.
/**
 * Shared controls for global defaults, a session override, and a template snapshot.
 */
public final class AiSessionConfigPanel extends JPanel {

    private static void apply(AiSessionSettings source, AiSessionSettings target) {
        target.setMaxHistory(source.maxHistory());
        target.setSaveHistory(source.saveHistory());
        target.setRestrictToProjectFiles(source.restrictToProjectFiles());
        target.setAutoAccept(source.autoAccept());
        target.setEnableClipboardAccess(source.enableClipboardAccess());
        target.setAllowInterAiComms(source.allowInterAiComms());
        target.setAutoNotifyInbox(source.autoNotifyInbox());
        target.setAllowImportantMessages(source.allowImportantMessages());
        target.setAllowIdleWatcherTimer(source.allowIdleWatcherTimer());
        target.setMcpSteering(source.mcpSteering());

        target.setAllowWebRequests(source.allowWebRequests());
        for (WebRequestAccessOptionEnum option : WebRequestAccessOptionEnum.values()) {
            target.setAllowWebRequestAccess(option, source.allowWebRequestAccess(option));
        }
        target.setAllowDatabaseAccess(source.allowDatabaseAccess());
        for (DatabaseAccessOptionEnum option : DatabaseAccessOptionEnum.values()) {
            target.setAllowDatabaseAccessOption(option, source.allowDatabaseAccessOption(option));
        }
        target.setAllowGitAccess(source.allowGitAccess());
        for (GitAccessOptionEnum option : GitAccessOptionEnum.values()) {
            target.setAllowGitAccessOption(option, source.allowGitAccessOption(option));
        }
        target.setDatabaseRowLimit(source.databaseRowLimit());
        target.setBackendDebugLog(source.backendDebugLog());
    }

    private static JPanel buildGroupPanel(String title) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createTitledBorder(title));
        return p;
    }

    private static GridBagConstraints groupConstraints() {
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(4, 4, 4, 4);
        gc.anchor = GridBagConstraints.WEST;
        gc.fill = GridBagConstraints.HORIZONTAL;
        return gc;
    }

    private static void addRowTo(JPanel panel, GridBagConstraints c, int row, JLabel label, Component field) {
        c.gridy = row;
        c.gridx = 0;
        c.weightx = 0;
        c.gridwidth = 1;
        FormLayoutUtil.applyLabelColumnWidth(label);
        panel.add(label, c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(field, c);
    }

    private static void addFullTo(JPanel panel, GridBagConstraints c, int row, Component field) {
        c.gridy = row;
        c.gridx = 0;
        c.gridwidth = 2;
        c.weightx = 1;
        panel.add(field, c);
        c.gridwidth = 1;
    }

    private final AiSessionConfigPanelMode mode;
    private final JSpinner maxHistory = new JSpinner(new SpinnerNumberModel(0, 0, 10000, 10));
    private final JCheckBox saveHistory = new JCheckBox("Save conversation history");
    private final JCheckBox restrict = new JCheckBox();
    private final JCheckBox clipboard = new JCheckBox(AccessControlLabelEnum.ALLOW_CLIPBOARD_ACCESS.displayLabel());
    private final JCheckBox autoAccept = new JCheckBox("Automatically accept file changes");
    private static final String BACKEND_DEBUG_LOG_TOOLTIP = "Writes everything sent to and received from the model to backend-debug.log in the session folder (may contain project source; API keys and the MCP secret are redacted).";
    private final JCheckBox backendDebugLog = new JCheckBox("Backend debug log");
    private final JButton openLogFolder = new JButton("Open log folder");
    private final JLabel debugLogSize = new JLabel("0 B");
    private final JPanel debugLogActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
    private Path debugLogDir;
    // TEMPLATE mode only: a template edits every config setting directly. A live SESSION edits them through
    // mcpTools, beneath each group's switch, and GLOBAL edits none, so these are null there rather than built unseen.
    private final PeerMessagingSettingsPanel peerMessaging;
    private final IdleWatcherSettingsPanel idleWatcher;
    private final WebRequestAccessSettingsPanel web;
    private final DatabaseAccessSettingsPanel database;
    private final GitAccessSettingsPanel git;
    // TEMPLATE and SESSION modes; null in GLOBAL.
    private final McpSteeringSettingsPanel mcpSteering;
    private final OllamaContextSettingsPanel contextPanel;
    private final JPanel typePanelHolder = new JPanel(new BorderLayout());
    @SuppressWarnings("rawtypes")
    private AiSessionCreateSettingsPanel currentTypePanel;
    private Class<? extends AiSessionSettings> currentTypePanelSettingsClass;
    /**
     * The per-group MCP switches with each group's config settings beneath them. Non-null only in
     * {@link AiSessionConfigPanelMode#SESSION} mode.
     */
    private McpToolSettingsPanel mcpTools;
    private ActionListener changeListener;
    private String sessionId;

    // Non-null only in non-GLOBAL modes — group wrappers for show/hide control
    private JPanel sessionContextGroup;
    private JPanel sessionTypeGroup;
    private TitledBorder sessionTypeBorder;
    private JComponent generalSection;
    private JComponent typeSection;
    private JComponent mcpSection;

    public AiSessionConfigPanel(AiSessionConfigPanelMode mode) {
        this.mode = mode;
        boolean sessionLabels = mode != AiSessionConfigPanelMode.GLOBAL;
        boolean template = mode == AiSessionConfigPanelMode.TEMPLATE;
        peerMessaging = template ? new PeerMessagingSettingsPanel() : null;
        idleWatcher = template ? new IdleWatcherSettingsPanel() : null;
        web = template ? new WebRequestAccessSettingsPanel() : null;
        database = template ? new DatabaseAccessSettingsPanel() : null;
        git = template ? new GitAccessSettingsPanel() : null;
        mcpSteering = sessionLabels ? new McpSteeringSettingsPanel() : null;
        // Templates are type-agnostic and must expose all editable settings; a SESSION shows the switch only for a type
        // that supports MCP steering (loadSession(settings, aiType) decides).
        if (mcpSteering != null) {
            mcpSteering.setVisible(template);
        }
        restrict.setText(AccessControlLabelEnum.RESTRICT_TO_PROJECT_FILES.displayLabel());
        backendDebugLog.setToolTipText(BACKEND_DEBUG_LOG_TOOLTIP);
        openLogFolder.setEnabled(false);
        openLogFolder.addActionListener(e -> openDebugLogFolder());
        debugLogActions.setOpaque(false);
        debugLogActions.add(openLogFolder);
        debugLogActions.add(debugLogSize);
        setLayout(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;

        contextPanel = new OllamaContextSettingsPanel();

        if (mode == AiSessionConfigPanelMode.GLOBAL) {
            // Only the OpenAI context defaults are global now. The note that session defaults live in the Default config
            // template and tool groups in MCP templates is shown once, by the Options panel's banner.
            JPanel openAiGroup = buildGroupPanel("OpenAI Compatible Settings");
            GridBagConstraints oc = groupConstraints();
            addFullTo(openAiGroup, oc, 0, contextPanel);
            addFull(c, 0, openAiGroup);
        }
        else if (mode == AiSessionConfigPanelMode.TEMPLATE) {
            // General Settings group — visible always
            JPanel generalGroup = buildGroupPanel("General Settings");
            GridBagConstraints gc = groupConstraints();
            addRowTo(generalGroup, gc, 0, new JLabel("Max history:"), maxHistory);
            addFullTo(generalGroup, gc, 1, saveHistory);
            addFullTo(generalGroup, gc, 2, restrict);
            addFullTo(generalGroup, gc, 3, autoAccept);
            addFullTo(generalGroup, gc, 4, backendDebugLog);
            addFullTo(generalGroup, gc, 5, debugLogActions);
            addFullTo(generalGroup, gc, 6, mcpSteering);
            int templateRow = 0;
            addFull(c, templateRow++, generalGroup);

            JPanel externalGroup = buildGroupPanel("External");
            GridBagConstraints ec = groupConstraints();
            addFullTo(externalGroup, ec, 0, web);
            addFullTo(externalGroup, ec, 1, database);
            addFullTo(externalGroup, ec, 2, clipboard);
            addFull(c, templateRow++, externalGroup);

            JPanel gitGroup = buildGroupPanel("Git");
            GridBagConstraints gic = groupConstraints();
            addFullTo(gitGroup, gic, 0, git);
            addFull(c, templateRow++, gitGroup);

            JPanel collaborationGroup = buildGroupPanel("Collaboration");
            GridBagConstraints cc = groupConstraints();
            addFullTo(collaborationGroup, cc, 0, peerMessaging);
            addFullTo(collaborationGroup, cc, 1, idleWatcher);
            addFull(c, templateRow++, collaborationGroup);

            // OpenAI Compatible Settings group — hidden until an OpenAI-compatible session is loaded
            sessionContextGroup = buildGroupPanel("OpenAI Compatible Settings");
            GridBagConstraints oc = groupConstraints();
            addFullTo(sessionContextGroup, oc, 0, contextPanel);
            sessionContextGroup.setVisible(false);
            addFull(c, templateRow++, sessionContextGroup);

            // AI-type-specific group — hidden until a typed session is loaded; title set dynamically
            sessionTypeBorder = BorderFactory.createTitledBorder("");
            sessionTypeGroup = new JPanel(new GridBagLayout());
            sessionTypeGroup.setBorder(sessionTypeBorder);
            GridBagConstraints tc = groupConstraints();
            tc.insets = new Insets(0, 0, 0, 0);
            addFullTo(sessionTypeGroup, tc, 0, typePanelHolder);
            sessionTypeGroup.setVisible(false);
            addFull(c, templateRow++, sessionTypeGroup);
        }
        else {
            // Session sections are exposed separately so the Session Configuration dialog can place them in tabs.
            mcpTools = new McpToolSettingsPanel();
            generalSection = new JPanel(new GridBagLayout());
            generalSection.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
            GridBagConstraints gc = groupConstraints();
            addRowTo((JPanel) generalSection, gc, 0, new JLabel("Max history:"), maxHistory);
            addFullTo((JPanel) generalSection, gc, 1, saveHistory);
            addFullTo((JPanel) generalSection, gc, 2, restrict);
            addFullTo((JPanel) generalSection, gc, 3, autoAccept);
            addFullTo((JPanel) generalSection, gc, 4, backendDebugLog);
            addFullTo((JPanel) generalSection, gc, 5, debugLogActions);
            addFullTo((JPanel) generalSection, gc, 6, mcpSteering);

            // OpenAI Compatible and AI-type settings share the type tab.
            JPanel typeSections = new JPanel(new GridBagLayout());
            GridBagConstraints typeConstraints = groupConstraints();
            sessionContextGroup = buildGroupPanel("OpenAI Compatible Settings");
            GridBagConstraints oc = groupConstraints();
            addFullTo(sessionContextGroup, oc, 0, contextPanel);
            sessionContextGroup.setVisible(false);

            sessionTypeBorder = BorderFactory.createTitledBorder("");
            sessionTypeGroup = new JPanel(new GridBagLayout());
            sessionTypeGroup.setBorder(sessionTypeBorder);
            GridBagConstraints tc = groupConstraints();
            tc.insets = new Insets(0, 0, 0, 0);
            addFullTo(sessionTypeGroup, tc, 0, typePanelHolder);
            sessionTypeGroup.setVisible(false);
            addFullTo(typeSections, typeConstraints, 0, sessionTypeGroup);
            addFullTo(typeSections, typeConstraints, 1, sessionContextGroup);
            typeSection = typeSections;
            mcpSection = mcpTools;
        }
    }

    public AiSessionConfigPanelMode mode() {
        return mode;
    }

    /**
     * The General section for SESSION mode; the Session Configuration dialog places it in its General tab.
     */
    public JComponent generalSection() {
        return generalSection;
    }

    /**
     * The type/context section for SESSION mode; the Session Configuration dialog places it in its Session tab.
     */
    public JComponent typeSection() {
        return typeSection;
    }

    /**
     * The MCP tools section for SESSION mode; the Session Configuration dialog places it in its MCP Tools tab.
     */
    public JComponent mcpSection() {
        return mcpSection;
    }

    /**
     * Identifies the live session while it is being configured, so backend panels can store session-scoped secrets.
     */
    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public void addChangeListener(ActionListener listener) {
        this.changeListener = listener;
        maxHistory.addChangeListener(e -> listener.actionPerformed(null));
        saveHistory.addActionListener(listener);
        restrict.addActionListener(listener);
        autoAccept.addActionListener(listener);
        if (mode != AiSessionConfigPanelMode.GLOBAL) {
            backendDebugLog.addActionListener(listener);
        }
        if (mode == AiSessionConfigPanelMode.TEMPLATE) {
            clipboard.addActionListener(listener);
            peerMessaging.addChangeListener(listener);
            idleWatcher.addChangeListener(listener);
            web.addChangeListener(listener);
            database.addChangeListener(listener);
            git.addChangeListener(listener);
            database.addRowLimitChangeListener(e -> listener.actionPerformed(null));
        }
        if (mcpSteering != null) {
            mcpSteering.addChangeListener(listener);
        }
        contextPanel.addChangeListener(listener);
        if (currentTypePanel != null) {
            currentTypePanel.addChangeListener(listener);
        }
        if (mode == AiSessionConfigPanelMode.SESSION) {
            mcpTools.addChangeListener(listener);
        }
    }

    public void loadGlobal() {
        require(AiSessionConfigPanelMode.GLOBAL);
        contextPanel.load(new OllamaClientSessionSettings());
    }

    public void applyGlobal() {
        require(AiSessionConfigPanelMode.GLOBAL);
        OllamaClientSessionSettings ctx = new OllamaClientSessionSettings();
        contextPanel.applyTo(ctx);
        PluginSettings.setContextTrimTrigger(ctx.contextTrimTrigger().name());
        PluginSettings.setContextTrimStrategy(ctx.contextTrimStrategy().name());
        PluginSettings.setContextTokenThreshold(ctx.contextTokenThreshold());
        PluginSettings.setContextTrimTargetPercent(ctx.contextTrimTargetPercent());
        PluginSettings.setContextMaxMessages(ctx.contextMaxMessages());
        PluginSettings.setContextPersistOnClose(ctx.contextPersistOnClose());
    }

    public void loadSession(AiSessionSettings settings) {
        requireNotGlobal();
        loadValues(settings);
        // Templates are type-agnostic and must keep exposing this control; per-type gating
        // happens at runtime via session.getType().mcpSteeringSupport().supported().
        // Without an AI type there is nothing to gate on: only a template shows the switch.
        boolean templateMode = mode == AiSessionConfigPanelMode.TEMPLATE;
        mcpSteering.setVisible(templateMode);
        mcpSteering.setEnabled(templateMode);
        boolean isOpenAi = settings instanceof OllamaClientSessionSettings;
        contextPanel.setVisible(isOpenAi);
        if (sessionContextGroup != null) {
            sessionContextGroup.setVisible(isOpenAi);
        }
        if (isOpenAi) {
            contextPanel.load((OllamaClientSessionSettings) settings);
        }
        replaceTypePanel(null, settings);
    }

    public void loadSession(AiSessionSettings settings, AiTypeEnum aiType) {
        requireNotGlobal();
        loadValues(settings);
        boolean mcpSteeringSupported = aiType != null && aiType.mcpSteeringSupport().supported();
        mcpSteering.setVisible(mcpSteeringSupported);
        mcpSteering.setEnabled(mcpSteeringSupported);
        boolean isOpenAi = aiType != null && aiType.usesLegacyOllamaSettings();
        contextPanel.setVisible(isOpenAi);
        if (sessionContextGroup != null) {
            sessionContextGroup.setVisible(isOpenAi);
        }
        if (isOpenAi && settings instanceof OllamaClientSessionSettings o) {
            contextPanel.load(o);
        }
        replaceTypePanel(aiType, settings);
    }

    public void applySession(AiSessionSettings settings) {
        requireNotGlobal();
        AiSessionSettings values = snapshot();
        apply(values, settings);
        if (mode == AiSessionConfigPanelMode.SESSION) {
            settings.setMcpToolConfig(values.mcpToolConfig());
            settings.setEnabledExternalRegistrationIds(values.getEnabledExternalRegistrationIds());
        }
        if (contextPanel != null && contextPanel.isVisible()
                && settings instanceof OllamaClientSessionSettings) {
            contextPanel.applyTo((OllamaClientSessionSettings) settings);
        }
        if (currentTypePanel != null && currentTypePanelSettingsClass != null
                && currentTypePanelSettingsClass.isInstance(settings)) {
            currentTypePanel.applyTo(settings);
        }
    }

    public CompletableFuture<Boolean> keySaveFuture() {
        return currentTypePanel == null ? null : currentTypePanel.keySaveFuture();
    }

    public CompletableFuture<Void> keyStateReady() {
        return currentTypePanel == null ? CompletableFuture.completedFuture(null)
               : currentTypePanel.keyStateReady();
    }

    public CompletableFuture<Void> revertKeyChange(CompletableFuture<Boolean> change) {
        return currentTypePanel == null ? CompletableFuture.completedFuture(null)
               : currentTypePanel.revertKeyChange(change);
    }

    public CompletableFuture<Void> savePendingSecrets(List<AiSession> sessions) {
        return currentTypePanel == null ? CompletableFuture.completedFuture(null)
               : currentTypePanel.savePendingSecrets(sessions);
    }

    public void dispose() {
        if (currentTypePanel != null) {
            currentTypePanel.dispose();
            currentTypePanel = null;
            currentTypePanelSettingsClass = null;
        }
    }

    public AiSessionSettings snapshot() {
        AiSessionSettings result = new AiSessionSettings();
        result.setMaxHistory((Integer) maxHistory.getValue());
        result.setSaveHistory(saveHistory.isSelected());
        result.setRestrictToProjectFiles(restrict.isSelected());
        result.setAutoAccept(autoAccept.isSelected());
        if (mode != AiSessionConfigPanelMode.GLOBAL) {
            result.setBackendDebugLog(backendDebugLog.isSelected());
        }
        if (mcpSteering != null) {
            result.setMcpSteering(mcpSteering.isMcpSteeringSelected());
        }

        if (mode == AiSessionConfigPanelMode.SESSION) {
            result.setAllowInterAiComms(mcpTools.isAllowInterAiCommsSelected());
            result.setAutoNotifyInbox(mcpTools.isAutoNotifySelected());
            result.setAllowImportantMessages(mcpTools.isAllowImportantSelected());
            result.setAllowIdleWatcherTimer(mcpTools.isAllowIdleWatcherSelected());
            result.setMcpToolConfig(mcpTools.selectedConfig());
            result.setEnabledExternalRegistrationIds(mcpTools.selectedExternalRegistrationIds());
            result.setAllowWebRequests(mcpTools.isAllowWebRequestsSelected());
            for (WebRequestAccessOptionEnum option : WebRequestAccessOptionEnum.values()) {
                result.setAllowWebRequestAccess(option, mcpTools.isWebOptionSelected(option));
            }
            result.setAllowDatabaseAccess(mcpTools.isAllowDatabaseAccessSelected());
            for (DatabaseAccessOptionEnum option : DatabaseAccessOptionEnum.values()) {
                result.setAllowDatabaseAccessOption(option, mcpTools.isDatabaseOptionSelected(option));
            }
            result.setDatabaseRowLimit(mcpTools.getDatabaseRowLimit());
            result.setAllowGitAccess(mcpTools.isAllowGitAccessSelected());
            for (GitAccessOptionEnum option : GitAccessOptionEnum.values()) {
                result.setAllowGitAccessOption(option, mcpTools.isGitOptionSelected(option));
            }
            result.setEnableClipboardAccess(mcpTools.isClipboardAccessSelected());
        }
        else if (mode == AiSessionConfigPanelMode.TEMPLATE) {
            result.setAllowInterAiComms(peerMessaging.isAllowInterAiSelected());
            result.setAutoNotifyInbox(peerMessaging.isAutoNotifySelected());
            result.setAllowImportantMessages(peerMessaging.isAllowImportantSelected());
            result.setAllowIdleWatcherTimer(idleWatcher.isAllowIdleWatcherSelected());
            result.setAllowWebRequests(web.isAllowWebRequestsSelected());
            for (WebRequestAccessOptionEnum option : WebRequestAccessOptionEnum.values()) {
                result.setAllowWebRequestAccess(option, web.isOptionSelected(option));
            }
            result.setAllowDatabaseAccess(database.isAllowDatabaseAccessSelected());
            for (DatabaseAccessOptionEnum option : DatabaseAccessOptionEnum.values()) {
                result.setAllowDatabaseAccessOption(option, database.isOptionSelected(option));
            }
            result.setAllowGitAccess(git.isAllowGitAccessSelected());
            for (GitAccessOptionEnum option : GitAccessOptionEnum.values()) {
                result.setAllowGitAccessOption(option, git.isOptionSelected(option));
            }
            result.setDatabaseRowLimit(database.getRowLimitValue());
            result.setEnableClipboardAccess(clipboard.isSelected());
        }
        return result;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void replaceTypePanel(AiTypeEnum aiType, AiSessionSettings settings) {
        if (currentTypePanel != null) {
            currentTypePanel.dispose();
            typePanelHolder.removeAll();
            currentTypePanel = null;
            currentTypePanelSettingsClass = null;
        }
        if (aiType == null) {
            typePanelHolder.setVisible(false);
            typePanelHolder.revalidate();
            typePanelHolder.repaint();
            if (sessionTypeGroup != null) {
                sessionTypeGroup.setVisible(false);
                sessionTypeGroup.revalidate();
                sessionTypeGroup.repaint();
            }
            return;
        }
        currentTypePanel = aiType.getSettingsCreator().createSettingsPanel(sessionId, settings);
        currentTypePanelSettingsClass = settings != null ? settings.getClass() : null;
        currentTypePanel.load(settings);
        if (changeListener != null) {
            currentTypePanel.addChangeListener(changeListener);
        }
        typePanelHolder.add(currentTypePanel.component(), BorderLayout.CENTER);
        typePanelHolder.setVisible(true);
        currentTypePanel.startLoading();
        typePanelHolder.revalidate();
        typePanelHolder.repaint();
        if (sessionTypeGroup != null) {
            sessionTypeBorder.setTitle(aiType.displayName() + " Settings");
            sessionTypeGroup.setVisible(true);
            sessionTypeGroup.revalidate();
            sessionTypeGroup.repaint();
        }
    }

    private void loadValues(AiSessionSettings settings) {
        maxHistory.setValue(settings.effectiveMaxHistory());
        saveHistory.setSelected(settings.effectiveSaveHistory());
        restrict.setSelected(settings.effectiveRestrictToProjectFiles());
        autoAccept.setSelected(settings.effectiveAutoAccept());
        backendDebugLog.setSelected(settings.effectiveBackendDebugLog());
        refreshDebugLogStatus();
        if (mcpSteering != null) {
            mcpSteering.setMcpSteeringSelected(settings.effectiveMcpSteering());
        }
        if (mode == AiSessionConfigPanelMode.SESSION) {
            mcpTools.load(settings);
            return;
        }
        if (mode != AiSessionConfigPanelMode.TEMPLATE) {
            return;
        }

        peerMessaging.setAllowInterAiSelected(settings.effectiveAllowInterAiComms());
        peerMessaging.setAutoNotifySelected(settings.effectiveAutoNotifyInbox());
        peerMessaging.setAllowImportantSelected(settings.effectiveAllowImportantMessages());
        idleWatcher.setAllowIdleWatcherSelected(settings.effectiveAllowIdleWatcherTimer());
        clipboard.setSelected(settings.effectiveEnableClipboardAccess());
        web.setAllowWebRequestsSelected(settings.effectiveAllowWebRequests());
        database.setAllowDatabaseAccessSelected(settings.effectiveAllowDatabaseAccess());
        git.setAllowGitAccessSelected(settings.effectiveAllowGitAccess());
        for (GitAccessOptionEnum option : GitAccessOptionEnum.values()) {
            git.setOptionSelected(option, settings.effectiveAllowGitAccessOption(option));
        }
        for (WebRequestAccessOptionEnum option : WebRequestAccessOptionEnum.values()) {
            web.setOptionSelected(option, settings.effectiveAllowWebRequestAccess(option));
        }
        for (DatabaseAccessOptionEnum option : DatabaseAccessOptionEnum.values()) {
            database.setOptionSelected(option, settings.effectiveAllowDatabaseAccessOption(option));
        }
        database.setRowLimitValue(settings.effectiveDatabaseRowLimit());
    }

    private void require(AiSessionConfigPanelMode expected) {
        if (mode != expected) {
            throw new IllegalStateException("Expected " + expected + " mode");
        }
    }

    private void requireNotGlobal() {
        if (mode == AiSessionConfigPanelMode.GLOBAL) {
            throw new IllegalStateException("Global panel does not bind sessions");
        }
    }

    private void addRow(GridBagConstraints c, int row, JLabel label, Component field) {
        c.gridy = row;
        c.gridx = 0;
        c.weightx = 0;
        c.gridwidth = 1;
        FormLayoutUtil.applyLabelColumnWidth(label);
        add(label, c);
        c.gridx = 1;
        c.weightx = 1;
        add(field, c);
    }

    /**
     * Session folder whose {@code backend-debug.log} the Open log folder button and size label describe. Null in a
     * template, which has no session folder, so the button stays disabled.
     */
    public void setSessionDebugLogDir(Path dir) {
        this.debugLogDir = dir;
        refreshDebugLogStatus();
    }

    private void refreshDebugLogStatus() {
        Path dir = debugLogDir;
        boolean exists = false;
        String size = "0 B";
        if (dir != null) {
            Path log = dir.resolve("backend-debug.log");
            try {
                if (Files.isRegularFile(log)) {
                    exists = true;
                    size = formatByteSize(Files.size(log));
                }
            }
            catch (IOException ex) {
                size = "-";
            }
        }
        openLogFolder.setEnabled(exists);
        debugLogSize.setText(size);
    }

    private void openDebugLogFolder() {
        Path folder = debugLogDir;
        if (folder == null) {
            return;
        }
        Thread opener = new Thread(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(folder.toFile());
                }
            }
            catch (IOException | RuntimeException ex) {
                if (PluginSettings.isDebugJson()) {
                    Logger.getLogger(AiSessionConfigPanel.class.getName()).log(Level.FINE,
                                                                               "Could not open the backend debug-log folder", ex);
                }
            }
        }, "aicoder-open-log-folder");
        opener.setDaemon(true);
        opener.start();
    }

    private static String formatByteSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return (bytes / 1024) + " KB";
        }
        return (bytes / (1024L * 1024L)) + " MB";
    }

    private void addFull(GridBagConstraints c, int row, Component field) {
        c.gridy = row;
        c.gridx = 0;
        c.gridwidth = 2;
        c.weightx = 1;
        add(field, c);
        c.gridwidth = 1;
    }

}
