package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolApprovals;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolCatalog;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleStatus;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;

/**
 * Options section for MCP tools that other NetBeans plugins register. Approvals are edited on a working copy and
 * written only by {@link #store()}, which the Options controller calls on Apply.
 */
public final class ExternalPluginsSettingsPanel extends JPanel {

    private static final int FINGERPRINT_PREVIEW_LENGTH = 12;

    private final JCheckBox allowBox = new JCheckBox("Allow other plugins to register MCP tools");
    private final JLabel scanHint = line("Press Apply to scan for plugins.");
    private final JPanel modulesPanel = new JPanel();
    private final List<ActionListener> listeners = new ArrayList<>();

    private boolean scannedAtLoad;
    private List<ExternalModuleSnapshot> modules = List.of();
    private ExternalToolApprovals workingApprovals = ExternalToolApprovals.EMPTY;

    public ExternalPluginsSettingsPanel() {
        setLayout(new GridBagLayout());
        setBorder(BorderFactory.createTitledBorder("External Plugins"));

        JLabel explanation = new JLabel("<html><body style='width:520px'>Tools from other NetBeans plugins can read "
                + "files and propose edits in your projects. Approve only plugins you trust.</body></html>");

        allowBox.setToolTipText("Off by default. When off, no plugin tools are offered to AI sessions.");
        allowBox.addActionListener(e -> {
            updateVisibility();
            fire();
        });

        modulesPanel.setLayout(new BoxLayout(modulesPanel, BoxLayout.Y_AXIS));
        modulesPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 4, 4, 4);

        c.gridy = 0;
        add(allowBox, c);
        c.gridy = 1;
        add(explanation, c);
        c.gridy = 2;
        add(scanHint, c);
        c.gridy = 3;
        add(modulesPanel, c);
    }

    /**
     * Registers a listener that is told when the user edits the section.
     */
    public void addChangeListener(ActionListener listener) {
        listeners.add(listener);
    }

    void load() {
        allowBox.setSelected(PluginSettings.isAllowExternalMcpTools());
        scannedAtLoad = allowBox.isSelected();
        workingApprovals = PluginSettings.getExternalToolApprovals();
        modules = scannedAtLoad ? ExternalToolRegistry.getDefault().snapshot().modules() : List.of();
        rebuildModules();
        updateVisibility();
    }

    void store() {
        PluginSettings.setAllowExternalMcpTools(allowBox.isSelected());
        if (!workingApprovals.equals(PluginSettings.getExternalToolApprovals())) {
            PluginSettings.setExternalToolApprovals(workingApprovals);
        }
        ExternalToolRegistry.getDefault().requestRefresh();
        ExternalToolCatalog.resetSuspensions();
    }

    /**
     * Always valid: the section has no fields that can hold a bad value.
     */
    boolean isSettingsValid() {
        return true;
    }

    /**
     * Status of a module against a given set of approvals. A module is invalid when no registration in it is valid.
     */
    static ExternalModuleStatus statusFor(ExternalModuleSnapshot module, ExternalToolApprovals approvals) {
        if (module == null || module.registrations().stream().noneMatch(ExternalRegistrationSnapshot::valid)) {
            return ExternalModuleStatus.INVALID;
        }
        if (approvals.isApproved(module.codeNameBase(), module.fingerprint())) {
            return ExternalModuleStatus.APPROVED;
        }
        if (approvals.hasApproval(module.codeNameBase())) {
            return ExternalModuleStatus.CHANGED;
        }
        return ExternalModuleStatus.PENDING;
    }

    private void updateVisibility() {
        boolean on = allowBox.isSelected();
        scanHint.setVisible(on && !scannedAtLoad);
        modulesPanel.setVisible(on && scannedAtLoad);
        revalidate();
        repaint();
    }

    private void rebuildModules() {
        modulesPanel.removeAll();
        if (modules.isEmpty()) {
            modulesPanel.add(line("No plugins are registering MCP tools."));
        }
        for (ExternalModuleSnapshot module : modules) {
            modulesPanel.add(moduleBox(module));
        }
        modulesPanel.revalidate();
        modulesPanel.repaint();
    }

    private JPanel moduleBox(ExternalModuleSnapshot module) {
        ExternalModuleStatus status = statusFor(module, workingApprovals);

        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        String title = module.moduleDisplayName().isBlank() ? module.codeNameBase()
                       : module.moduleDisplayName() + " (" + module.codeNameBase() + ")";
        box.setBorder(BorderFactory.createTitledBorder(title));

        box.add(line("Status: " + statusText(status) + "   Fingerprint: " + fingerprintPreview(module.fingerprint())));
        for (ExternalRegistrationSnapshot registration : module.registrations()) {
            box.add(detailLine(registration.displayName() + " (id: " + registration.id() + ")", 0));
            box.add(detailLine(registration.description(), 0));
            if (registration.valid() && registration.descriptor() != null) {
                for (ExternalToolSpec tool : registration.descriptor().tools()) {
                    box.add(toolHeading(registration.id() + "_" + tool.name() + " (" + tool.kind().jsonName() + ")"));
                    box.add(detailLine(tool.description(), 32));
                    if (tool.kind() == ExternalToolKind.ACTION) {
                        box.add(detailLine("Runs changes outside your files. AI Coder asks before each call (unless auto-accept is on) but cannot preview or undo it.", 32));
                    }
                    for (var parameter : tool.parameters()) {
                        box.add(detailLine("– " + parameter.name() + " (" + parameter.type().jsonName() + ", "
                                + (parameter.required() ? "required" : "optional") + ") — " + parameter.description(), 32));
                    }
                }
            }
            else {
                box.add(line("    Invalid: " + registration.invalidReason()));
            }
        }

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (status == ExternalModuleStatus.APPROVED
                || (status == ExternalModuleStatus.INVALID && workingApprovals.hasApproval(module.codeNameBase()))) {
            JButton revoke = new JButton("Revoke");
            revoke.addActionListener(e -> revoke(module));
            buttons.add(revoke);
        }
        else {
            JButton approve = new JButton("Approve");
            approve.setEnabled(status != ExternalModuleStatus.INVALID && !module.fingerprint().isEmpty());
            approve.addActionListener(e -> approve(module));
            buttons.add(approve);
        }
        box.add(buttons);
        return box;
    }

    private void approve(ExternalModuleSnapshot module) {
        workingApprovals = workingApprovals.withApproval(module.codeNameBase(), module.fingerprint());
        rebuildModules();
        fire();
    }

    private void revoke(ExternalModuleSnapshot module) {
        workingApprovals = workingApprovals.withoutApproval(module.codeNameBase());
        rebuildModules();
        fire();
    }

    private void fire() {
        ActionEvent event = new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "changed");
        for (ActionListener listener : List.copyOf(listeners)) {
            listener.actionPerformed(event);
        }
    }

    private static JLabel line(String text) {
        JLabel label = new JLabel(text);
        label.putClientProperty("html.disable", true);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static String statusText(ExternalModuleStatus status) {
        return switch (status) {
            case INVALID ->
                "Invalid";
            case APPROVED ->
                "Approved";
            case CHANGED ->
                "Changed since approval";
            case PENDING ->
                "Not approved";
        };
    }

    private static String fingerprintPreview(String fingerprint) {
        if (fingerprint.isEmpty()) {
            return "-";
        }
        return fingerprint.substring(0, Math.min(FINGERPRINT_PREVIEW_LENGTH, fingerprint.length()));
    }

    private static JLabel toolHeading(String text) {
        JLabel label = new JLabel("<html><body style='width:504px'>• <b>" + escapeHtml(text) + "</b></body></html>");
        label.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 0));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static JLabel detailLine(String text, int indent) {
        JLabel label = new JLabel("<html><body style='width:" + (520 - indent) + "px'>"
                + escapeHtml(text) + "</body></html>");
        label.setBorder(BorderFactory.createEmptyBorder(0, indent, 0, 0));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
