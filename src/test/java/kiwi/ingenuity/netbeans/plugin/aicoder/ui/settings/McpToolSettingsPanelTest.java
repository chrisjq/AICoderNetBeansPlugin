package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;
import kiwi.ingenuity.netbeans.plugin.aicoder.DatabaseAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.WebRequestAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.McpTemplate;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolCategoryEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolGroupEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamType;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class McpToolSettingsPanelTest {

    @Test
    void actionToolShowsItsKindAndWarningWhileReadDoesNot() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                McpToolSettingsPanel panel = new McpToolSettingsPanel();
                Method method = McpToolSettingsPanel.class.getDeclaredMethod("addExternalToolDetails", String.class, ExternalToolSpec.class);
                method.setAccessible(true);
                method.invoke(panel, "notes", new ExternalToolSpec("SaveNote", "Save a note", ExternalToolKind.ACTION, List.of()));
                method.invoke(panel, "notes", new ExternalToolSpec("ReadNote", "Read a note", ExternalToolKind.READ, List.of()));
                List<String> labels = new ArrayList<>();
                collectActionLabels(panel, labels);
                assertTrue(labels.stream().anyMatch(text -> text.contains("• <b>notes_SaveNote (action)</b>")));
                assertEquals(1, labels.stream().filter(text -> text.contains("Runs changes outside your files. AI Coder asks before each call (unless auto-accept is on) but cannot preview or undo it.")).count());
            }
            catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void externalToolHasOneEscapedBulletAndNoParameterLabels() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                McpToolSettingsPanel panel = new McpToolSettingsPanel();
                Method method = McpToolSettingsPanel.class.getDeclaredMethod("addExternalToolDetails", String.class, ExternalToolSpec.class);
                method.setAccessible(true);
                ExternalToolSpec tool = new ExternalToolSpec("SaveNote", "<b>Tool & description</b>", ExternalToolKind.ACTION,
                                                             List.of(new ExternalParamSpec("note", ExternalParamType.STRING, true, "<i>Note</i>"),
                                                                     new ExternalParamSpec("tag", ExternalParamType.STRING, false, "Optional tag")));
                method.invoke(panel, "notes", tool);
                var field = McpToolSettingsPanel.class.getDeclaredField("externalRows");
                field.setAccessible(true);
                Container rows = (Container) field.get(panel);
                assertEquals(2, rows.getComponentCount(), "one tool bullet and one action warning");
                JLabel heading = (JLabel) rows.getComponent(0);
                assertTrue(heading.getText().contains("• <b>notes_SaveNote (action)</b> — &lt;b&gt;Tool &amp; description&lt;/b&gt;"));
                assertTrue(heading.getText().contains("width:504px"));
                assertEquals(16, heading.getInsets().left);
                JLabel warning = (JLabel) rows.getComponent(1);
                assertTrue(warning.getText().contains("cannot preview or undo it."));
                assertEquals(32, warning.getInsets().left);
                List<String> labels = new ArrayList<>();
                collectActionLabels(rows, labels);
                assertFalse(labels.stream().anyMatch(text -> text.contains("note (string") || text.contains("tag (string")));
            }
            catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static void collectActionLabels(Container parent, List<String> labels) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JLabel label) {
                labels.add(label.getText());
            }
            if (component instanceof Container child) {
                collectActionLabels(child, labels);
            }
        }
    }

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
        McpToolSettingsPanel panel = createPanel();
        McpToolConfig initial = panel.selectedConfig();
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Restricted",
                                                                    McpToolConfig.ALL_ENABLED.with(McpToolGroupEnum.WEB, true));

        McpToolSettingsPanel.templateApplyConfirmation = (parent, selected) -> false;
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertEquals(initial, panel.selectedConfig());
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    @Test
    void aDifferentTemplateAppliesWhenConfirmationIsAccepted() throws Exception {
        McpToolSettingsPanel panel = createPanel();
        McpToolConfig selected = McpToolConfig.ALL_ENABLED.with(McpToolGroupEnum.WEB, true);
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Restricted", selected);

        McpToolSettingsPanel.templateApplyConfirmation = (parent, template) -> true;
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertEquals(selected, panel.selectedConfig());
        }
        finally {
            McpToolSettingsPanel.resetTemplateApplyConfirmationForTests();
        }
    }

    @Test
    void anEqualTemplateAppliesWithoutAskingForConfirmation() throws Exception {
        McpToolSettingsPanel panel = createPanel();
        McpToolSettingsPanel.TemplateChoice choice = templateChoice("Current", panel.selectedConfig());

        McpToolSettingsPanel.templateApplyConfirmation = (parent, template) -> {
            throw new AssertionError("equal config must not prompt");
        };
        try {
            SwingUtilities.invokeAndWait(() -> panel.applyTemplate(choice));

            assertEquals(McpToolConfig.ALL_ENABLED, panel.selectedConfig());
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

    private static McpToolSettingsPanel createPanel() throws Exception {
        final McpToolSettingsPanel[] panel = new McpToolSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = new McpToolSettingsPanel());
        return panel[0];
    }
}
