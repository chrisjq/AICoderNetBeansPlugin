package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import javax.swing.JComponent;
import org.netbeans.spi.options.OptionsPanelController;
import org.openide.util.HelpCtx;
import org.openide.util.Lookup;

/**
 * Registration is provided explicitly in layer.xml (for reliability with user-installed NBMs in NetBeans 30 +
 * ergonomics, mirroring the approach that made the Tools menu contribution work). The annotation is left commented so
 * the processor does not emit a conflicting generated-layer entry.
 */
public class PluginSettingsPanelController extends OptionsPanelController {

    private PluginSettingsPanel panel;
    private final PropertyChangeSupport pcs = new PropertyChangeSupport(this);
    private boolean changed = false;
    private boolean loading = false;

    public PluginSettingsPanelController() {
    }

    /**
     * Wires the controller to a panel the caller created, so tests can drive the panel directly.
     */
    PluginSettingsPanelController(PluginSettingsPanel panel) {
        this.panel = panel;
        attachPanelListener(panel);
    }

    @Override
    public void update() {
        loading = true;
        try {
            getPanel().load();
        }
        finally {
            loading = false;
        }
        changed = false;
    }

    @Override
    public void applyChanges() {
        getPanel().store();
        changed = false;
    }

    @Override
    public void cancel() {
        // Nothing is written before applyChanges(), so there is nothing to roll back. update() reloads the panel from
        // settings the next time the dialog opens, so only the changed flag needs clearing here.
        changed = false;
    }

    @Override
    public boolean isValid() {
        return getPanel().isSettingsValid();
    }

    @Override
    public boolean isChanged() {
        return changed;
    }

    @Override
    public JComponent getComponent(Lookup masterLookup) {
        return getPanel();
    }

    @Override
    public HelpCtx getHelpCtx() {
        return HelpCtx.DEFAULT_HELP;
    }

    @Override
    public void addPropertyChangeListener(PropertyChangeListener l) {
        pcs.addPropertyChangeListener(l);
    }

    @Override
    public void removePropertyChangeListener(PropertyChangeListener l) {
        pcs.removePropertyChangeListener(l);
    }

    private PluginSettingsPanel getPanel() {
        if (panel == null) {
            panel = new PluginSettingsPanel();
            attachPanelListener(panel);
        }
        return panel;
    }

    private void attachPanelListener(PluginSettingsPanel source) {
        source.addPropertyChangeListener(PluginSettingsPanel.PROP_CHANGED, evt -> onPanelChanged());
    }

    /**
     * NetBeans re-checks Apply and OK only when PROP_VALID is fired, so PROP_VALID is fired on every edit. PROP_CHANGED
     * is fired once, on the first edit, to mark the controller as changed. Edits made while update() loads the panel
     * are ignored.
     */
    private void onPanelChanged() {
        if (loading) {
            return;
        }
        if (!changed) {
            changed = true;
            pcs.firePropertyChange(OptionsPanelController.PROP_CHANGED, false, true);
        }
        pcs.firePropertyChange(OptionsPanelController.PROP_VALID, null, null);
    }
}
