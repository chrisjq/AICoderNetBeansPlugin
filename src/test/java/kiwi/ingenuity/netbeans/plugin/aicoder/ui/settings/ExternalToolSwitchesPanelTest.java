package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.ExternalToolKey;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptor;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalToolSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolText;
import kiwi.ingenuity.netbeans.plugin.aicoder.test.GuiTest;
import kiwi.ingenuity.netbeans.plugin.aicoder.ui.WrappingLabel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

@GuiTest
class ExternalToolSwitchesPanelTest {

    private static final String MODULE = "kiwi.example.notes";

    @Test
    void showsTheThreeEmptyExplanations() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEmpty(ExternalToolSwitchesPanel.EmptyState.SWITCHED_OFF,
                        "External plugin tools are switched off. Turn them on in Settings → External Plugins.");
            assertEmpty(ExternalToolSwitchesPanel.EmptyState.LOOKING, "Looking for plugins…");
            assertEmpty(ExternalToolSwitchesPanel.EmptyState.NO_APPROVED,
                        "No approved external plugins. Approve plugins in Settings → External Plugins.");
        });
    }

    @Test
    void hidesEveryEmptyStateInSessionMode() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (ExternalToolSwitchesPanel.EmptyState state : ExternalToolSwitchesPanel.EmptyState.values()) {
                ExternalToolSwitchesPanel panel = new ExternalToolSwitchesPanel(ExternalToolSnapshot.empty(), state, true);
                assertFalse(panel.isVisible());
                assertEquals(Set.of(), panel.selectedExternalTools());
            }
            assertTrue(panel().isVisible());
        });
    }

    @Test
    void allOnAndOffAffectOnlyTheirOwnPluginAndNotifyOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel panel = panel();
            AtomicInteger changes = new AtomicInteger();
            panel.addChangeListener(event -> changes.incrementAndGet());
            buttons(panel, "All On").get(0).doClick();
            assertEquals(Set.of(key("ReadNote", ExternalToolKind.READ), key("SaveNote", ExternalToolKind.ACTION)),
                         panel.selectedExternalTools());
            assertEquals(1, changes.get());
            buttons(panel, "All On").get(0).doClick();
            assertEquals(1, changes.get());
            buttons(panel, "All On").get(1).doClick();
            assertEquals(3, panel.selectedExternalTools().size());
            buttons(panel, "All Off").get(0).doClick();
            assertEquals(Set.of(new ExternalToolKey(MODULE, "other_Count", ExternalToolKind.READ)), panel.selectedExternalTools());
            assertEquals(3, changes.get());
        });
    }

    @Test
    void configRoundTripsAndApplyDoesNotMarkDirty() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel panel = panel();
            AtomicInteger changes = new AtomicInteger();
            panel.addChangeListener(event -> changes.incrementAndGet());
            Set<ExternalToolKey> selected = Set.of(key("ReadNote", ExternalToolKind.READ), key("SaveNote", ExternalToolKind.ACTION));
            panel.applyConfig(McpToolConfig.of(Set.of(), selected));
            assertEquals(selected, panel.selectedExternalTools());
            assertEquals(0, changes.get());
            components(panel, JCheckBox.class).get(0).doClick();
            assertEquals(1, changes.get());
            panel.applyConfig(McpToolConfig.ALL_ENABLED);
            assertTrue(panel.selectedExternalTools().isEmpty());
        });
    }

    @Test
    void unknownToolsAndOtherModulesAreNotReturned() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel panel = panel();
            panel.applyConfig(McpToolConfig.of(Set.of(), Set.of(
                                               key("Missing", ExternalToolKind.READ),
                                               new ExternalToolKey("kiwi.other.module", "notes_ReadNote", ExternalToolKind.READ))));
            assertTrue(panel.selectedExternalTools().isEmpty());
        });
    }

    @Test
    void riskierCurrentKindRequiresANewTick() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel panel = panel();
            panel.applyConfig(McpToolConfig.of(Set.of(), Set.of(key("SaveNote", ExternalToolKind.READ))));
            assertTrue(panel.selectedExternalTools().isEmpty());
            JCheckBox action = components(panel, JCheckBox.class).stream()
                    .filter(box -> box.getText().equals("SaveNote (action)")).findFirst().orElseThrow();
            assertFalse(action.isSelected());
            action.doClick();
            assertEquals(Set.of(key("SaveNote", ExternalToolKind.ACTION)), panel.selectedExternalTools());
        });
    }

    @Test
    void lessRiskyCurrentKindKeepsSelectionAndSavesTheCurrentKind() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel panel = panel();
            panel.applyConfig(McpToolConfig.of(Set.of(), Set.of(key("ReadNote", ExternalToolKind.ACTION))));
            assertEquals(Set.of(key("ReadNote", ExternalToolKind.READ)), panel.selectedExternalTools());
        });
    }

    @Test
    void descriptionsUsePlainWrappingTextAndOnlyActionsShowTheWarning() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel panel = panel();
            List<WrappingLabel> labels = components(panel, WrappingLabel.class);
            assertTrue(labels.stream().anyMatch(label -> label.getText().equals("<html>Read & inspect")));
            assertEquals(1, labels.stream().filter(label -> label.getText().equals(ExternalToolText.ACTION_WARNING)).count());
            assertTrue(labels.stream().anyMatch(label -> label.getText().equals("From: Notes Module (" + MODULE + ")")));
            assertEquals("External Plugin Tools", ((TitledBorder) panel.getBorder()).getTitle());
        });
    }

    private static void assertEmpty(ExternalToolSwitchesPanel.EmptyState state, String message) {
        ExternalToolSwitchesPanel panel = new ExternalToolSwitchesPanel(ExternalToolSnapshot.empty(), state, false);
        assertTrue(panel.isVisible());
        assertEquals(List.of(message), components(panel, WrappingLabel.class).stream().map(WrappingLabel::getText).toList());
    }

    private static ExternalToolKey key(String tool, ExternalToolKind kind) {
        return new ExternalToolKey(MODULE, "notes_" + tool, kind);
    }

    private static ExternalToolSwitchesPanel panel() {
        ExternalToolSpec read = new ExternalToolSpec("ReadNote", "<html>Read & inspect", ExternalToolKind.READ, List.of());
        ExternalToolSpec action = new ExternalToolSpec("SaveNote", "Save to a service", ExternalToolKind.ACTION, List.of());
        ExternalToolSpec count = new ExternalToolSpec("Count", "Count notes", ExternalToolKind.READ, List.of());
        ExternalModuleSnapshot module = new ExternalModuleSnapshot(MODULE, "Notes Module", "1", "1", "fingerprint",
                                                                   List.of(registration("notes", List.of(read, action)), registration("other", List.of(count))));
        return new ExternalToolSwitchesPanel(new ExternalToolSnapshot(List.of(module)),
                                             ExternalToolSwitchesPanel.EmptyState.NO_APPROVED, true);
    }

    private static ExternalRegistrationSnapshot registration(String id, List<ExternalToolSpec> tools) {
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(1, id, "Notes", "Notes description", tools);
        return new ExternalRegistrationSnapshot(id, id, "Notes", descriptor.description(), "kiwi.example.Handler",
                                                descriptor, true, "");
    }

    private static List<JButton> buttons(Container parent, String text) {
        return components(parent, JButton.class).stream().filter(button -> text.equals(button.getText())).toList();
    }

    private static <T extends Component> List<T> components(Container parent, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) {
                result.add(type.cast(child));
            }
            if (child instanceof Container container) {
                result.addAll(components(container, type));
            }
        }
        return result;
    }
}
