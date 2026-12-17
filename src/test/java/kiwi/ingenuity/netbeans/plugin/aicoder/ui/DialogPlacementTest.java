package kiwi.ingenuity.netbeans.plugin.aicoder.ui;

import javax.swing.JFrame;
import javax.swing.JPanel;
import kiwi.ingenuity.netbeans.plugin.aicoder.test.GuiTest;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import org.junit.jupiter.api.Test;

class DialogPlacementTest {

    @Test
    void anchorFallsBackForNonShowingComponent() {
        JPanel panel = new JPanel();
        assertNotNull(DialogPlacement.anchor(panel));
    }

    @GuiTest
    @Test
    void anchorUsesWindowAncestorWhenShowing() {
        JFrame frame = new JFrame();
        try {
            JPanel panel = new JPanel();
            frame.setUndecorated(true);
            frame.setFocusableWindowState(false);
            frame.setAutoRequestFocus(false);
            frame.add(panel);
            frame.pack();
            frame.setLocation(-10_000, -10_000);
            frame.setVisible(true);
            assertSame(frame, DialogPlacement.anchor(panel));
        }
        finally {
            frame.dispose();
        }
    }
}
