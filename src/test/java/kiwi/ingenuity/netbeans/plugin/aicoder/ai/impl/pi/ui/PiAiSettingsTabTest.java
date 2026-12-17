package kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.pi.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.pi.PiModelDiscovery;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.pi.PiVersionCheck;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.pi.settings.PiPluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.test.GuiTest;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@GuiTest
class PiAiSettingsTabTest {

    /**
     * Derived from {@link PiVersionCheck#TESTED_MAJOR_MINOR}, never spelled out — including the status label's own
     * "tested: X.x" text, which is built from the same constant the tab renders it from. Hard-coded copies of the
     * then-current number turned five tests in this class red the last time it was bumped. {@link #UNTESTED} sits far
     * above any plausible pi release so a future bump cannot reclassify it as tested.
     */
    private static final String TESTED = PiVersionCheck.TESTED_MAJOR_MINOR + ".1";
    private static final String UNTESTED = "9.99.0";
    private static final String NOT_VERIFIED_TEXT = "Not verified (tested: " + PiVersionCheck.TESTED_MAJOR_MINOR + ".x)";

    @AfterEach
    void resetGlobalSettings() {
        PiPluginSettings.setExecutable("");
        PiPluginSettings.setModel("");
        PiPluginSettings.setThinkingLevel("");
        PiPluginSettings.setVerifiedVersion("");
        PiPluginSettings.setDiscoveredModels(new String[0]);
    }

    @Test
    void getTabTitleAndAiType() {
        PiAiSettingsTab tab = new PiAiSettingsTab();
        assertEquals("Pi", tab.getTabTitle());
        assertEquals(AiTypeEnum.PI, tab.getAiType());
    }

    @Test
    void loadThenStoreRoundTripsTheExecutablePath() {
        PiPluginSettings.setExecutable("/usr/local/bin/pi");
        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();

        JTextField executableField = firstFieldOfType(tab.getComponent(), JTextField.class);
        assertEquals("/usr/local/bin/pi", executableField.getText());

        executableField.setText("/opt/pi/bin/pi");
        tab.store();

        assertEquals("/opt/pi/bin/pi", PiPluginSettings.getExecutable());
    }

    @Test
    void load_doesNotMarkTheTabDirty() {
        PiPluginSettings.setExecutable("/usr/local/bin/pi");
        PiPluginSettings.setModel("github-copilot/gpt-5-mini");
        PiPluginSettings.setThinkingLevel("high");
        PiAiSettingsTab tab = new PiAiSettingsTab();
        AtomicInteger fired = new AtomicInteger();
        tab.addPropertyChangeListener(evt -> fired.incrementAndGet());

        tab.load();

        assertEquals(0, fired.get(), "merely opening the tab must not mark it dirty");
    }

    @Test
    void aRealUserEditToTheExecutableFieldStillFiresPropertyChange() {
        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();
        JTextField executableField = firstFieldOfType(tab.getComponent(), JTextField.class);
        AtomicInteger fired = new AtomicInteger();
        tab.addPropertyChangeListener(evt -> fired.incrementAndGet());

        executableField.setText("/opt/pi/bin/pi");

        assertTrue(fired.get() > 0, "a real user edit after load() must still mark the tab dirty");
    }

    @Test
    void isValid_emptyExecutableIsValid() {
        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();
        assertTrue(tab.isValid());
    }

    @Test
    void isValid_missingAbsoluteExecutableDoesNotInvalidateTheTab() {
        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();
        JTextField executableField = firstFieldOfType(tab.getComponent(), JTextField.class);
        executableField.setText("/definitely/does/not/exist/pi");
        assertTrue(tab.isValid());
    }

    @Test
    @SuppressWarnings("unchecked")
    void defaultLabelStoresAsEmptyForModelAndThinkingLevel() {
        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();
        tab.store();

        assertEquals("", PiPluginSettings.getModel());
        assertEquals("", PiPluginSettings.getThinkingLevel());
    }

    @Test
    void versionStatusText_testedVersion() {
        assertEquals("Tested with this plugin", PiAiSettingsTab.versionStatusText(new PiVersionCheck(TESTED)));
    }

    @Test
    void versionStatusText_verifiedByUser() {
        PiPluginSettings.setVerifiedVersion(UNTESTED);
        assertEquals("Verified by you", PiAiSettingsTab.versionStatusText(new PiVersionCheck(UNTESTED)));
    }

    @Test
    void versionStatusText_notVerified() {
        assertEquals(NOT_VERIFIED_TEXT, PiAiSettingsTab.versionStatusText(new PiVersionCheck(UNTESTED)));
    }

    @Test
    void warningApplies_matchesPiVersionCheck() {
        PiVersionCheck tested = new PiVersionCheck(TESTED);
        PiVersionCheck untested = new PiVersionCheck(UNTESTED);
        assertFalse(PiAiSettingsTab.warningApplies(tested));
        assertTrue(PiAiSettingsTab.warningApplies(untested));
    }

    @Test
    void load_autoProbesVersionForATestedExecutableWithoutClickingTest(@TempDir Path dir) throws Exception {
        Path exe = dir.resolve("pi");
        Files.writeString(exe, "#!/bin/sh\necho " + TESTED + "\n");
        exe.toFile().setExecutable(true);
        PiPluginSettings.setExecutable(exe.toString());

        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();

        waitUntil(() -> "Tested with this plugin".equals(tab.versionStatusLabelTextForTests()));
        assertFalse(tab.verifyButtonVisibleForTests(), "a tested version must not show the Verify button");
    }

    @Test
    void load_autoProbeShowsVerifyButtonForAnUntestedExecutable(@TempDir Path dir) throws Exception {
        Path exe = dir.resolve("pi");
        Files.writeString(exe, "#!/bin/sh\necho " + UNTESTED + "\n");
        exe.toFile().setExecutable(true);
        PiPluginSettings.setExecutable(exe.toString());

        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();

        waitUntil(tab::verifyButtonVisibleForTests);
        assertEquals(NOT_VERIFIED_TEXT, tab.versionStatusLabelTextForTests());
    }

    /**
     * Occupies the shared in-progress latch of {@code PiModelDiscovery} with a slow discovery, so the Refresh click
     * takes the busy-skip path. That path calls back at once, but the tab re-enables the button from a callback queued
     * with {@code invokeLater}. The click and the read of the button state run in one EDT task, so no queued task can
     * run between them: the button must be disabled the moment Refresh is clicked. The button is then polled until the
     * queued re-enable runs.
     */
    @Test
    void handleRefreshModels_secondCallWhileOneIsInProgress_stillReEnablesTheButton(@TempDir Path dir) throws Exception {
        Path slowExe = dir.resolve("pi-slow");
        Files.writeString(slowExe, "#!/bin/sh\nsleep 1\nprintf 'provider model\\nprov1 modelA\\n'\n");
        slowExe.toFile().setExecutable(true);

        CountDownLatch slowDiscoveryDone = new CountDownLatch(1);
        PiModelDiscovery.discoverAsync(slowExe.toString(), models -> slowDiscoveryDone.countDown());

        PiAiSettingsTab tab = new PiAiSettingsTab();
        tab.load();

        AtomicBoolean enabledRightAfterClick = new AtomicBoolean(true);
        SwingUtilities.invokeAndWait(() -> {
            tab.triggerRefreshForTests();
            enabledRightAfterClick.set(tab.refreshModelsButtonEnabledForTests());
        });
        assertFalse(enabledRightAfterClick.get(), "the button is disabled the moment Refresh is clicked");
        waitUntil(tab::refreshModelsButtonEnabledForTests);

        assertTrue(slowDiscoveryDone.await(5, TimeUnit.SECONDS),
                   "let the background slow discovery finish before the next test runs");
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            AtomicBoolean satisfied = new AtomicBoolean();
            try {
                SwingUtilities.invokeAndWait(() -> satisfied.set(condition.getAsBoolean()));
            }
            catch (java.lang.reflect.InvocationTargetException ex) {
                throw new AssertionError(ex.getCause());
            }
            if (satisfied.get()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Condition did not become true within 5s");
    }

    @SuppressWarnings("unchecked")
    private static <T> T firstFieldOfType(JPanel panel, Class<T> type) {
        for (java.awt.Component c : panel.getComponents()) {
            if (type.isInstance(c)) {
                return (T) c;
            }
        }
        throw new AssertionError("No component of type " + type + " found");
    }
}
