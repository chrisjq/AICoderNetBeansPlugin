package kiwi.ingenuity.netbeans.plugin.aicoder.ui.settings;

import java.util.List;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolApprovals;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleSnapshot;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalModuleStatus;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolRegistry.ExternalRegistrationSnapshot;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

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

    private static ExternalModuleSnapshot module(List<ExternalRegistrationSnapshot> registrations) {
        return new ExternalModuleSnapshot(CODE_NAME, "Notes", "1.0", "1.0.0", FINGERPRINT, registrations);
    }

    private static ExternalRegistrationSnapshot registration(boolean valid) {
        return new ExternalRegistrationSnapshot("notes", "notes", "Notes", "", "kiwi.example.notes.Handler", null,
                                                valid, valid ? "" : "bad descriptor");
    }
}
