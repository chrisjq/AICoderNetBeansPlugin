package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.ExternalToolKey;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalToolSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolText;
import kiwi.ingenuity.netbeans.plugin.aicoder.ui.WrappingLabel;

/**
 * Per-tool switches for a caller-supplied inventory of approved, valid plugin tools. Construction, configuration and
 * selection access belong on the Swing event thread.
 */
public class ExternalToolSwitchesPanel extends JPanel {

    public enum EmptyState {
        SWITCHED_OFF("External plugin tools are switched off. Turn them on in Settings → External Plugins."),
        LOOKING("Looking for plugins…"),
        NO_APPROVED("No approved external plugins. Approve plugins in Settings → External Plugins.");

        private final String text;

        EmptyState(String text) {
            this.text = text;
        }
    }

    private final Map<ExternalToolKey, JCheckBox> boxes = new LinkedHashMap<>();

    /**
     * @param snapshot inventory already filtered by global gates, approval and validity
     * @param emptyState explanation to show if the inventory contains no tools
     * @param hideWhenEmpty whether an empty inventory hides this whole section
     */
    public ExternalToolSwitchesPanel(ExternalToolSnapshot snapshot, EmptyState emptyState, boolean hideWhenEmpty) {
        super(new GridBagLayout());
        setOpaque(false);
        setBorder(BorderFactory.createTitledBorder("External Plugin Tools"));
        int row = 0;
        for (ExternalModuleSnapshot module : snapshot.modules()) {
            for (ExternalRegistrationSnapshot registration : module.registrations()) {
                if (registration.valid() && registration.descriptor() != null
                        && !registration.descriptor().tools().isEmpty()) {
                    addRow(this, pluginPanel(module, registration), row++, 0);
                }
            }
        }
        if (boxes.isEmpty()) {
            addRow(this, new WrappingLabel(emptyState.text, true), row, 0);
            setVisible(!hideWhenEmpty);
        }
    }

    private JPanel pluginPanel(ExternalModuleSnapshot module, ExternalRegistrationSnapshot registration) {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setOpaque(false);
        JLabel name = new JLabel(registration.displayName());
        name.putClientProperty("html.disable", true);
        name.setFont(name.getFont().deriveFont(Font.BOLD));
        name.setMinimumSize(new Dimension(0, name.getPreferredSize().height));
        int row = 0;
        addRow(panel, name, row++, 0);
        addRow(panel, new WrappingLabel(registration.id(), true), row++, 0);
        addRow(panel, new WrappingLabel("From: " + module.moduleDisplayName() + " (" + module.codeNameBase() + ")", true), row++, 0);
        addRow(panel, new WrappingLabel(registration.descriptor().description()), row++, 0);

        JPanel controls = new JPanel(new GridBagLayout());
        controls.setOpaque(false);
        JButton allOn = new JButton("All On");
        JButton allOff = new JButton("All Off");
        controls.add(allOn);
        controls.add(allOff);
        GridBagConstraints buttons = new GridBagConstraints();
        buttons.weightx = 1;
        JPanel spacer = new JPanel();
        spacer.setOpaque(false);
        controls.add(spacer, buttons);
        addRow(panel, controls, row++, 0);

        Map<ExternalToolKey, JCheckBox> pluginBoxes = new LinkedHashMap<>();
        for (ExternalToolSpec tool : registration.descriptor().tools()) {
            ExternalToolKey key = new ExternalToolKey(module.codeNameBase(), registration.id() + "_" + tool.name(), tool.kind());
            JCheckBox box = new JCheckBox(tool.name() + " (" + tool.kind().jsonName() + ")");
            box.putClientProperty("html.disable", true);
            box.setOpaque(false);
            box.setMinimumSize(new Dimension(0, box.getPreferredSize().height));
            box.getAccessibleContext().setAccessibleDescription(tool.description());
            box.addActionListener(event -> fireChange());
            boxes.put(key, box);
            pluginBoxes.put(key, box);
            addRow(panel, box, row++, 12);
            addRow(panel, new WrappingLabel(tool.description()), row++, 32);
            if (tool.kind() == ExternalToolKind.ACTION) {
                addRow(panel, new WrappingLabel(ExternalToolText.ACTION_WARNING, true), row++, 32);
            }
        }
        allOn.addActionListener(event -> setAll(pluginBoxes, true));
        allOff.addActionListener(event -> setAll(pluginBoxes, false));
        return panel;
    }

    private static void addRow(JPanel parent, JComponent component, int row, int indent) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.gridy = row;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.anchor = GridBagConstraints.NORTHWEST;
        constraints.insets = new Insets(2, indent, 2, 0);
        parent.add(component, constraints);
    }

    /**
     * Applies stored selections without reporting a user edit. Riskier current tools remain off.
     */
    public void applyConfig(McpToolConfig config) {
        Set<ExternalToolKey> stored = config == null ? Set.of() : config.enabledExternalTools();
        for (Map.Entry<ExternalToolKey, JCheckBox> entry : boxes.entrySet()) {
            ExternalToolKey current = entry.getKey();
            entry.getValue().setSelected(stored.stream().anyMatch(key
                    -> key.module().equals(current.module()) && key.wireName().equals(current.wireName())
                    && key.permits(current.kind())));
        }
    }

    /**
     * Returns only visible ticked tools, recording their current kind.
     */
    public Set<ExternalToolKey> selectedExternalTools() {
        Set<ExternalToolKey> selected = new LinkedHashSet<>();
        boxes.forEach((key, box) -> {
            if (box.isSelected()) {
                selected.add(key);
            }
        });
        return Set.copyOf(selected);
    }

    public void addChangeListener(ChangeListener listener) {
        listenerList.add(ChangeListener.class, listener);
    }

    public void removeChangeListener(ChangeListener listener) {
        listenerList.remove(ChangeListener.class, listener);
    }

    private void setAll(Map<ExternalToolKey, JCheckBox> pluginBoxes, boolean selected) {
        boolean changed = false;
        for (JCheckBox box : pluginBoxes.values()) {
            changed |= box.isSelected() != selected;
            box.setSelected(selected);
        }
        if (changed) {
            fireChange();
        }
    }

    private void fireChange() {
        ChangeEvent event = new ChangeEvent(this);
        for (ChangeListener listener : listenerList.getListeners(ChangeListener.class)) {
            listener.stateChanged(event);
        }
    }
}
