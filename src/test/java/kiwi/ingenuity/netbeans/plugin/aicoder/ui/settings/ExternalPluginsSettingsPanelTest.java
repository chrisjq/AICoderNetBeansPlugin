package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalParamType;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolApprovals;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolDescriptor;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleStatus;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolSpec;
import kiwi.ingenuity.netbeans.plugin.aicoder.test.GuiTest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

@GuiTest
class ExternalPluginsSettingsPanelTest {

    private static final String CODE_NAME = "kiwi.example.notes";
    private static final String FINGERPRINT = "fp-current";
    private static final String OLD_FINGERPRINT = "fp-old";

    @Test
    void moduleWithoutRegistrationsIsInvalid() {
        ExternalModuleSnapshot module = module(List.of());
        assertEquals(ExternalModuleStatus.INVALID,
                     ExternalPluginsSettingsPanel.statusFor(module, ExternalToolApprovals.EMPTY));
    }

    @Test
    void moduleWithOnlyInvalidRegistrationsIsInvalidEvenWhenApproved() {
        ExternalModuleSnapshot module = module(List.of(registration(false)));
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY.withApproval(CODE_NAME, FINGERPRINT);
        assertEquals(ExternalModuleStatus.INVALID, ExternalPluginsSettingsPanel.statusFor(module, approvals));
    }

    @Test
    void nullModuleIsInvalid() {
        assertEquals(ExternalModuleStatus.INVALID,
                     ExternalPluginsSettingsPanel.statusFor(null, ExternalToolApprovals.EMPTY));
    }

    @Test
    void approvedWhenFingerprintMatches() {
        ExternalModuleSnapshot module = module(List.of(registration(true), registration(false)));
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY.withApproval(CODE_NAME, FINGERPRINT);
        assertEquals(ExternalModuleStatus.APPROVED, ExternalPluginsSettingsPanel.statusFor(module, approvals));
    }

    @Test
    void changedWhenApprovedFingerprintDiffers() {
        ExternalModuleSnapshot module = module(List.of(registration(true)));
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY.withApproval(CODE_NAME, OLD_FINGERPRINT);
        assertEquals(ExternalModuleStatus.CHANGED, ExternalPluginsSettingsPanel.statusFor(module, approvals));
    }

    @Test
    void pendingWhenNeverApproved() {
        ExternalModuleSnapshot module = module(List.of(registration(true)));
        assertEquals(ExternalModuleStatus.PENDING,
                     ExternalPluginsSettingsPanel.statusFor(module, ExternalToolApprovals.EMPTY));
    }

    @Test
    void revokedModuleIsPending() {
        ExternalModuleSnapshot module = module(List.of(registration(true)));
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY
                .withApproval(CODE_NAME, FINGERPRINT)
                .withoutApproval(CODE_NAME);
        assertEquals(ExternalModuleStatus.PENDING, ExternalPluginsSettingsPanel.statusFor(module, approvals));
    }

    @Test
    void labelsShowWireNamesAndDescriptionsForEveryToolAndParameter() throws Exception {
        List<String> labels = renderedLabels("Tool description", "Parameter description");
        assertTrue(labels.stream().anyMatch(text -> text.contains("Registration description")));
        assertTrue(labels.stream().anyMatch(text -> text.contains("• <b>notes_ReadNote (read)</b>")));
        assertTrue(labels.stream().anyMatch(text -> text.contains("• <b>notes_WriteNote (write)</b>")));
        assertTrue(labels.stream().anyMatch(text -> text.contains("• <b>notes_SaveNote (action)</b>")));
        assertEquals(1, labels.stream().filter(text -> text.contains("Runs changes outside your files. AI Coder asks before each call (unless auto-accept is on) but cannot preview or undo it.")).count());
        assertTrue(labels.stream().anyMatch(text -> text.contains("Tool description")));
        assertTrue(labels.stream().anyMatch(text -> text.contains("– filePath (filePath, required) — Parameter description")));
        assertTrue(labels.stream().anyMatch(text -> text.contains("text (string, optional) — Optional header")));
    }

    @Test
    void descriptionsEscapeHtmlIncludingQuotesAndAmpersands() throws Exception {
        String injection = "<html><img src='x' alt=\"y\">&";
        List<String> labels = renderedLabels(injection, injection);
        String escaped = "&lt;html&gt;&lt;img src=&#39;x&#39; alt=&quot;y&quot;&gt;&amp;";
        assertEquals(3, labels.stream().filter(text -> text.contains(escaped)).count());
        assertFalse(labels.stream().anyMatch(text -> text.contains("<img")));
    }

    @Test
    void moduleShowsOnlyTheActionAppropriateForItsStatus() throws Exception {
        ExternalModuleSnapshot valid = module(List.of(registration(true)));
        ExternalModuleSnapshot invalid = module(List.of(registration(false)));
        ExternalModuleSnapshot noFingerprint = new ExternalModuleSnapshot(CODE_NAME, "Notes", "1.0", "1.0.0", "", List.of(registration(true)));
        ExternalToolApprovals current = ExternalToolApprovals.EMPTY.withApproval(CODE_NAME, FINGERPRINT);
        ExternalToolApprovals old = ExternalToolApprovals.EMPTY.withApproval(CODE_NAME, OLD_FINGERPRINT);

        assertButton(valid, ExternalToolApprovals.EMPTY, "Approve", true);
        assertButton(valid, current, "Revoke", true);
        assertButton(valid, old, "Approve", true);
        assertButton(invalid, ExternalToolApprovals.EMPTY, "Approve", false);
        assertButton(invalid, old, "Revoke", true);
        assertButton(noFingerprint, ExternalToolApprovals.EMPTY, "Approve", false);
    }

    private static void assertButton(ExternalModuleSnapshot module, ExternalToolApprovals approvals,
                                     String text, boolean enabled) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                ExternalPluginsSettingsPanel panel = new ExternalPluginsSettingsPanel();
                var field = ExternalPluginsSettingsPanel.class.getDeclaredField("workingApprovals");
                field.setAccessible(true);
                field.set(panel, approvals);
                Method method = ExternalPluginsSettingsPanel.class.getDeclaredMethod("moduleBox", ExternalModuleSnapshot.class);
                method.setAccessible(true);
                JPanel box = (JPanel) method.invoke(panel, module);
                List<JButton> buttons = new ArrayList<>();
                collectButtons(box, buttons);
                assertEquals(1, buttons.size());
                assertEquals(text, buttons.get(0).getText());
                assertEquals(enabled, buttons.get(0).isEnabled());
            }
            catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static void collectButtons(Container container, List<JButton> buttons) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton button) {
                buttons.add(button);
            }
            if (component instanceof Container child) {
                collectButtons(child, buttons);
            }
        }
    }

    private static List<String> renderedLabels(String toolDescription, String parameterDescription) throws Exception {
        List<String> labels = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ExternalToolSpec read = new ExternalToolSpec("ReadNote", toolDescription, ExternalToolKind.READ,
                                                         List.of(new ExternalParamSpec("filePath", ExternalParamType.FILE_PATH, true, parameterDescription)));
            ExternalToolSpec write = new ExternalToolSpec("WriteNote", toolDescription, ExternalToolKind.WRITE,
                                                          List.of(new ExternalParamSpec("text", ExternalParamType.STRING, false, "Optional header")));
            ExternalToolDescriptor descriptor = new ExternalToolDescriptor(1, "notes", "Notes", "Registration description",
                                                                           List.of(read, write, new ExternalToolSpec("SaveNote", "Save a note", ExternalToolKind.ACTION, List.of())));
            ExternalRegistrationSnapshot registration = new ExternalRegistrationSnapshot("notes", "notes", "Notes",
                                                                                         descriptor.description(), "kiwi.example.notes.Handler", descriptor, true, "");
            try {
                Method method = ExternalPluginsSettingsPanel.class.getDeclaredMethod("moduleBox", ExternalModuleSnapshot.class);
                method.setAccessible(true);
                JPanel box = (JPanel) method.invoke(new ExternalPluginsSettingsPanel(), module(List.of(registration)));
                collectLabels(box, labels);
            }
            catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        return labels;
    }

    private static void collectLabels(Container container, List<String> labels) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel label) {
                labels.add(label.getText());
            }
            if (component instanceof Container child) {
                collectLabels(child, labels);
            }
        }
    }

    private static ExternalModuleSnapshot module(List<ExternalRegistrationSnapshot> registrations) {
        return new ExternalModuleSnapshot(CODE_NAME, "Notes", "1.0", "1.0.0", FINGERPRINT, registrations);
    }

    private static ExternalRegistrationSnapshot registration(boolean valid) {
        return new ExternalRegistrationSnapshot("notes", "notes", "Notes", "", "kiwi.example.notes.Handler", null,
                                                valid, valid ? "" : "bad descriptor");
    }
}
