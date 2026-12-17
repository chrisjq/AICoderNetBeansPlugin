package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.netbeans.spi.options.OptionsPanelController;

class PluginSettingsPanelControllerTest {

    private static final String DEBUG_JSON_LABEL_PREFIX = "Log raw JSON";

    @Test
    void aPanelChangeFiresValidOnEveryEditAndChangedOnlyOnTheFirst() throws Exception {
        PluginSettingsPanel panel = createPanel();
        PluginSettingsPanelController controller = new PluginSettingsPanelController(panel);
        List<String> events = new ArrayList<>();
        controller.addPropertyChangeListener(evt -> events.add(evt.getPropertyName()));

        SwingUtilities.invokeAndWait(() -> {
            JCheckBox box = debugJsonCheck(panel);
            box.doClick();
            box.doClick();
        });

        assertEquals(List.of(OptionsPanelController.PROP_CHANGED, OptionsPanelController.PROP_VALID,
                             OptionsPanelController.PROP_VALID), events,
                     "PROP_CHANGED fires once, on the first edit; PROP_VALID fires on every edit");
        assertTrue(controller.isChanged(), "an edited panel reports itself as changed");
    }

    @Test
    void loadingTheSettingsDoesNotMarkThePanelChanged() throws Exception {
        PluginSettingsPanel panel = createPanel();
        PluginSettingsPanelController controller = new PluginSettingsPanelController(panel);
        SwingUtilities.invokeAndWait(() -> debugJsonCheck(panel).doClick());
        assertTrue(controller.isChanged(), "precondition: the user edit marked the panel changed");

        List<String> events = new ArrayList<>();
        controller.addPropertyChangeListener(evt -> events.add(evt.getPropertyName()));
        SwingUtilities.invokeAndWait(controller::update);

        assertFalse(controller.isChanged(), "update() reloads the panel and clears the changed flag");
        assertEquals(List.of(), events, "changes made while update() loads the panel must not fire events");
    }

    @Test
    void cancelResetsTheChangedFlag() throws Exception {
        PluginSettingsPanel panel = createPanel();
        PluginSettingsPanelController controller = new PluginSettingsPanelController(panel);
        SwingUtilities.invokeAndWait(() -> debugJsonCheck(panel).doClick());
        assertTrue(controller.isChanged(), "precondition: the user edit marked the panel changed");

        controller.cancel();

        assertFalse(controller.isChanged(), "cancel() discards the edit, so the panel is no longer changed");
    }

    private static JCheckBox debugJsonCheck(Container root) {
        return checkBoxes(root).stream()
                .filter(box -> box.getText() != null && box.getText().startsWith(DEBUG_JSON_LABEL_PREFIX))
                .findFirst()
                .orElseThrow();
    }

    private static List<JCheckBox> checkBoxes(Container root) {
        List<JCheckBox> boxes = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (child instanceof JCheckBox box) {
                boxes.add(box);
            }
            if (child instanceof Container container) {
                boxes.addAll(checkBoxes(container));
            }
        }
        return boxes;
    }

    private static PluginSettingsPanel createPanel() throws Exception {
        final PluginSettingsPanel[] panel = new PluginSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = new PluginSettingsPanel());
        return panel[0];
    }
}
