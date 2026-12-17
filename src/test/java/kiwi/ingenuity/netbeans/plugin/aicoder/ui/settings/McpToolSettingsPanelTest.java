package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.AbstractButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;
import kiwi.ingenuity.netbeans.plugin.aicoder.DatabaseAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.WebRequestAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.McpTemplate;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.ExternalToolKey;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolCategoryEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolGroupEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptor;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalToolSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class McpToolSettingsPanelTest {

    private static final String MODULE = "kiwi.example.notes";

    @Test
    void groupConfigSettingsAreHiddenWhileTheGroupIsOffAndShownAgainWhenOn() throws Exception {
        McpToolSettingsPanel panel = createPanel();
        assertTrue(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.WEB));

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED.with(McpToolGroupEnum.WEB, true)));
        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.WEB));

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED));
        assertTrue(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.WEB));
    }

    @Test
    void collaborationConfigHoldersFollowTheirSwitches() throws Exception {
        McpToolSettingsPanel panel = createPanel();
        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED
                .with(McpToolGroupEnum.PEER_MESSAGING, true)
                .with(McpToolGroupEnum.IDLE_WATCHERS, true)));
        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.PEER_MESSAGING));
        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.IDLE_WATCHERS));

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED));
        assertTrue(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.PEER_MESSAGING));
        assertTrue(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.IDLE_WATCHERS));
    }

    @Test
    void collaborationValuesSurviveHiddenHolders() throws Exception {
        McpToolSettingsPanel panel = createPanel();
        AiSessionSettings settings = new AiSessionSettings();
        settings.setAllowInterAiComms(true);
        settings.setAutoNotifyInbox(true);
        settings.setAllowImportantMessages(true);
        settings.setAllowIdleWatcherTimer(true);
        SwingUtilities.invokeAndWait(() -> panel.load(settings));
        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED
                .with(McpToolGroupEnum.PEER_MESSAGING, true)
                .with(McpToolGroupEnum.IDLE_WATCHERS, true)));
        assertTrue(panel.isAllowInterAiCommsSelected());
        assertTrue(panel.isAutoNotifySelected());
        assertTrue(panel.isAllowImportantSelected());
        assertTrue(panel.isAllowIdleWatcherSelected());
    }

    @Test
    void configValuesAreKeptWhileTheirGroupIsHidden() throws Exception {
        McpToolSettingsPanel panel = createPanel();
        AiSessionSettings settings = new AiSessionSettings();
        settings.setAllowWebRequests(true);
        settings.setAllowWebRequestAccess(WebRequestAccessOptionEnum.LOCALHOST, true);
        settings.setAllowDatabaseAccess(true);
        settings.setAllowDatabaseAccessOption(DatabaseAccessOptionEnum.SELECT, true);
        settings.setDatabaseRowLimit(123);
        SwingUtilities.invokeAndWait(() -> panel.load(settings));

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED
                .with(McpToolGroupEnum.WEB, true)
                .with(McpToolGroupEnum.DATABASE, true)));

        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.WEB));
        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.DATABASE));
        assertTrue(panel.isAllowWebRequestsSelected(), "the on/off value must survive hiding");
        assertTrue(panel.isWebOptionSelected(WebRequestAccessOptionEnum.LOCALHOST),
                   "a detailed option must survive hiding");
        assertTrue(panel.isDatabaseOptionSelected(DatabaseAccessOptionEnum.SELECT),
                   "a detailed database option must survive hiding");
        assertEquals(123, panel.getDatabaseRowLimit(), "the row limit must survive hiding");
    }

    @Test
    void gitConfigSettingsAreVisibleWhileEitherGitGroupIsOn() throws Exception {
        McpToolSettingsPanel panel = createPanel();

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED
                .with(McpToolGroupEnum.GIT_READ, true)
                .with(McpToolGroupEnum.GIT_WRITE, true)));
        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.GIT_READ));
        assertFalse(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.GIT_WRITE));

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(McpToolConfig.ALL_ENABLED
                .with(McpToolGroupEnum.GIT_WRITE, true)));
        assertTrue(panel.areConfigSettingsVisibleFor(McpToolGroupEnum.GIT_READ),
                   "the shared git holder stays visible while either git group is on");
    }

    @Test
    void duplicateTemplateNamesHaveDistinctChoicesThatKeepTheirObjects() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        McpTemplate first = new McpTemplate("first", "Restricted",
                                            McpToolConfig.withDisabled(List.of(McpToolGroupEnum.WEB)), now, now);
        McpTemplate second = new McpTemplate("second", "Restricted",
                                             McpToolConfig.withDisabled(List.of(McpToolGroupEnum.DATABASE)), now, now);

        McpToolSettingsPanel.TemplateChoice[] choices = McpToolSettingsPanel.templateChoices(List.of(first, second));

        assertEquals("Restricted (1)", choices[0].toString());
        assertEquals("Restricted (2)", choices[1].toString());
        assertEquals(first, choices[0].template());
        assertEquals(second, choices[1].template());
    }

    @Test
    void templateChoicesSortDefaultFirstThenByNameSoDefaultIsPreselected() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        McpTemplate zeta = new McpTemplate("zeta", "Zeta", McpToolConfig.ALL_ENABLED, now, now);
        McpTemplate alpha = new McpTemplate("alpha", "Alpha", McpToolConfig.ALL_ENABLED, now, now);
        McpTemplate defaultTemplate = McpTemplate.createDefault(McpToolConfig.ALL_ENABLED);

        McpToolSettingsPanel.TemplateChoice[] choices
                = McpToolSettingsPanel.templateChoices(List.of(zeta, alpha, defaultTemplate));

        assertTrue(choices[0].template().isDefault(),
                   "the Default template must come first, because choices[0] is what the chooser preselects");
        assertEquals("Alpha", choices[1].toString());
        assertEquals("Zeta", choices[2].toString());
    }

    @Test
    void aDifferentTemplateDoesNotApplyWhenConfirmationIsDeclined() throws Exception {
        McpToolSettingsPanel panel = createPanel(ExternalToolSnapshot.empty());
        McpToolConfig initial = selected(panel);
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Restricted",
                                                                    McpToolConfig.ALL_ENABLED.with(McpToolGroupEnum.WEB, true));

        McpToolSettingsPanel.templateApplyConfirmation = (parent, selected) -> false;
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertEquals(initial, selected(panel));
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    @Test
    void aDifferentTemplateAppliesWhenConfirmationIsAccepted() throws Exception {
        McpToolSettingsPanel panel = createPanel(ExternalToolSnapshot.empty());
        McpToolConfig selected = McpToolConfig.ALL_ENABLED.with(McpToolGroupEnum.WEB, true);
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Restricted", selected);

        McpToolSettingsPanel.templateApplyConfirmation = (parent, template) -> true;
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertEquals(selected, selected(panel));
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    @Test
    void anEqualTemplateAppliesWithoutAskingForConfirmation() throws Exception {
        McpToolSettingsPanel panel = createPanel(ExternalToolSnapshot.empty());
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Current", selected(panel));

        McpToolSettingsPanel.templateApplyConfirmation = (parent, template) -> {
            throw new AssertionError("equal config must not prompt");
        };
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertEquals(McpToolConfig.ALL_ENABLED, selected(panel));
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    private static McpToolSettingsPanel.TemplateChoice templateChoice(String name, McpToolConfig config) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new McpToolSettingsPanel.TemplateChoice(new McpTemplate(name.toLowerCase(), name, config, now, now), name);
    }

    @Test
    void alwaysOnGroupAndCategoryAreNotShownInThePanel() throws Exception {
        McpToolSettingsPanel panel = createPanel();

        assertFalse(containsText(panel, McpToolGroupEnum.ALWAYS_ON.label()), "the always-on group must not be shown");
        assertFalse(containsText(panel, McpToolCategoryEnum.ALWAYS_ON.label()),
                    "the always-on category must not be shown");
    }

    private static boolean containsText(Component root, String text) {
        if (root instanceof AbstractButton button && text.equals(button.getText())) {
            return true;
        }
        if (root instanceof JLabel label && text.equals(label.getText())) {
            return true;
        }
        if (root instanceof JComponent component && component.getBorder() instanceof TitledBorder border
                && text.equals(border.getTitle())) {
            return true;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (containsText(child, text)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Nothing is approved in the test environment, so every external tool is absent from the panel and from the
     * selection, and any stored external switch is dropped. The approved-plugin cases need an injectable registry,
     * which the panel does not have yet.
     */
    @Test
    void withNothingApprovedTheExternalSectionIsHiddenAndSelectsNoExternalTools() throws Exception {
        McpToolSettingsPanel panel = createPanel(ExternalToolSnapshot.empty());
        AtomicBoolean sectionShown = new AtomicBoolean(true);
        AtomicBoolean anyExternalSelected = new AtomicBoolean(true);

        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSwitchesPanel switches = externalSwitches(panel);
            sectionShown.set(switches.isVisible());
            anyExternalSelected.set(!panel.selectedConfig().enabledExternalTools().isEmpty());
        });

        assertFalse(sectionShown.get(), "the External Plugin Tools section is hidden when no plugin tool is approved");
        assertFalse(anyExternalSelected.get(), "no external tool is selected when none is approved");
    }

    @Test
    void aStoredSwitchForAToolThatIsNotApprovedIsDroppedFromTheSelection() throws Exception {
        McpToolSettingsPanel panel = createPanel(ExternalToolSnapshot.empty());
        McpToolConfig stored = McpToolConfig.ALL_ENABLED.withExternalTool(unapprovedKey(), true);

        SwingUtilities.invokeAndWait(() -> panel.applyConfig(stored));

        assertEquals(McpToolConfig.ALL_ENABLED, selected(panel),
                     "the stored external switch is not approved, so it must not reach the selection");
    }

    @Test
    void anUnapprovedSwitchInATemplateIsNotAppliedAndDoesNotPrompt() throws Exception {
        McpToolSettingsPanel panel = createPanel(ExternalToolSnapshot.empty());
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("With external",
                                                                    McpToolConfig.ALL_ENABLED.withExternalTool(unapprovedKey(), true));
        AtomicBoolean asked = new AtomicBoolean();

        McpToolSettingsPanel.templateApplyConfirmation = (parent, template) -> {
            asked.set(true);
            return true;
        };
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertFalse(asked.get(), "a template that equals the current selection once filtered must not prompt");
            assertEquals(McpToolConfig.ALL_ENABLED, selected(panel));
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    @Test
    void anApprovedPluginShowsEachToolOffByDefaultAndTickingOneSelectsExactlyThatTool() throws Exception {
        McpToolSettingsPanel panel = createPanel(approvedSnapshot());
        AtomicInteger offered = new AtomicInteger();
        AtomicBoolean anyTicked = new AtomicBoolean(true);
        SwingUtilities.invokeAndWait(() -> {
            List<JCheckBox> boxes = checkBoxes(externalSwitches(panel));
            offered.set(boxes.size());
            anyTicked.set(boxes.stream().anyMatch(JCheckBox::isSelected));
        });
        assertEquals(2, offered.get(), "both tools of the approved plugin are offered");
        assertFalse(anyTicked.get(), "approved tools start switched off");

        SwingUtilities.invokeAndWait(() -> checkBoxStartingWith(panel, "ReadNote").doClick());

        assertEquals(Set.of(readKey()), selected(panel).enabledExternalTools(),
                     "ticking one tool selects exactly that tool, with its current kind");
    }

    @Test
    void aStoredApprovedSwitchShowsTickedAndSurvivesABuiltInGroupToggle() throws Exception {
        McpToolSettingsPanel panel = createPanel(approvedSnapshot());
        McpToolConfig stored = McpToolConfig.ALL_ENABLED.withExternalTool(readKey(), true);
        SwingUtilities.invokeAndWait(() -> panel.applyConfig(stored));

        AtomicBoolean ticked = new AtomicBoolean();
        SwingUtilities.invokeAndWait(() -> ticked.set(checkBoxStartingWith(panel, "ReadNote").isSelected()));
        assertTrue(ticked.get(), "a stored switch for an approved tool is shown ticked");

        SwingUtilities.invokeAndWait(() -> checkBoxWithText(panel, McpToolGroupEnum.WEB.label()).doClick());

        assertFalse(panel.isGroupEnabled(McpToolGroupEnum.WEB), "the built-in group is switched off");
        assertEquals(Set.of(readKey()), selected(panel).enabledExternalTools(),
                     "toggling a built-in group keeps the external switch");
    }

    @Test
    void aTemplateThatDiffersOnlyInAnApprovedExternalSwitchPromptsAndAppliesWhenAccepted() throws Exception {
        McpToolSettingsPanel panel = createPanel(approvedSnapshot());
        McpToolConfig withRead = McpToolConfig.ALL_ENABLED.withExternalTool(readKey(), true);
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Reads", withRead);
        AtomicBoolean asked = new AtomicBoolean();

        McpToolSettingsPanel.templateApplyConfirmation = (parent, template) -> {
            asked.set(true);
            return true;
        };
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertTrue(asked.get(), "a template that changes only an approved external switch must prompt");
            assertEquals(withRead, selected(panel));
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    private static ExternalToolKey unapprovedKey() {
        return new ExternalToolKey("kiwi.example.notes", "notes_ReadNote", ExternalToolKind.READ);
    }

    /**
     * The selection is read on the Swing event thread, as the panel requires.
     */
    private static McpToolConfig selected(McpToolSettingsPanel panel) throws Exception {
        final McpToolConfig[] config = new McpToolConfig[1];
        SwingUtilities.invokeAndWait(() -> config[0] = panel.selectedConfig());
        return config[0];
    }

    private static ExternalToolSwitchesPanel externalSwitches(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof ExternalToolSwitchesPanel switches) {
                return switches;
            }
            if (child instanceof Container container) {
                ExternalToolSwitchesPanel found = externalSwitches(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static ExternalToolKey readKey() {
        return new ExternalToolKey(MODULE, "notes_ReadNote", ExternalToolKind.READ);
    }

    /**
     * One approved plugin with two tools: a read tool and an action tool.
     */
    private static ExternalToolSnapshot approvedSnapshot() {
        ExternalToolSpec read = new ExternalToolSpec("ReadNote", "Read a note", ExternalToolKind.READ, List.of());
        ExternalToolSpec save = new ExternalToolSpec("SaveNote", "Save a note", ExternalToolKind.ACTION, List.of());
        ExternalModuleSnapshot module = new ExternalModuleSnapshot(MODULE, "Notes Module", "1", "1", "fingerprint",
                                                                   List.of(registration("notes", List.of(read, save))));
        return new ExternalToolSnapshot(List.of(module));
    }

    private static ExternalRegistrationSnapshot registration(String id, List<ExternalToolSpec> tools) {
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(1, id, "Notes", "Notes description", tools);
        return new ExternalRegistrationSnapshot(id, id, "Notes", descriptor.description(), "kiwi.example.Handler",
                                                descriptor, true, "");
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

    private static JCheckBox checkBoxWithText(Container root, String text) {
        return checkBoxes(root).stream().filter(box -> text.equals(box.getText())).findFirst().orElseThrow();
    }

    private static JCheckBox checkBoxStartingWith(Container root, String prefix) {
        return checkBoxes(root).stream().filter(box -> box.getText().startsWith(prefix)).findFirst().orElseThrow();
    }

    private static McpToolSettingsPanel createPanel() throws Exception {
        final McpToolSettingsPanel[] panel = new McpToolSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = new McpToolSettingsPanel());
        return panel[0];
    }

    /**
     * Creates a panel whose external switches are built from the given approved inventory rather than the default
     * registry, so the result does not depend on which plugins happen to be approved in the environment.
     */
    private static McpToolSettingsPanel createPanel(ExternalToolSnapshot approved) throws Exception {
        final McpToolSettingsPanel[] panel = new McpToolSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new McpToolSettingsPanel();
            panel[0].setApprovedInventory(() -> approved);
        });
        return panel[0];
    }
}
