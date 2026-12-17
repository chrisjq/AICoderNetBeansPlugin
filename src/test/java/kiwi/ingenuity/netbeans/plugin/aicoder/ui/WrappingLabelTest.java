package kiwi.ingenuity.netbeans.plugin.aicoder.ui;

import java.awt.Dimension;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import kiwi.ingenuity.netbeans.plugin.aicoder.test.GuiTest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

@GuiTest
class WrappingLabelTest {

    @Test
    void preferredHeightGrowsWhenWidthShrinks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WrappingLabel label = new WrappingLabel("A description with several words and a long path " + "abcdefghij".repeat(30));
            label.setSize(500, 1);
            Dimension wide = label.getPreferredSize();
            label.setSize(120, 1);
            Dimension narrow = label.getPreferredSize();
            assertTrue(narrow.height > wide.height);
            assertEquals(120, narrow.width);
            assertEquals(0, label.getMinimumSize().width);
        });
    }

    @Test
    void followsViewportWidthBeforeTheFirstLayout() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WrappingLabel label = new WrappingLabel("Text for a narrow viewport. ".repeat(30));
            JPanel host = new JPanel();
            host.add(label);
            JScrollPane scroll = new JScrollPane(host);
            scroll.getViewport().setExtentSize(new Dimension(400, 300));
            Dimension wide = label.getPreferredSize();
            scroll.getViewport().setExtentSize(new Dimension(100, 300));
            Dimension narrow = label.getPreferredSize();
            assertTrue(narrow.height > wide.height);
            assertTrue(narrow.width <= 100);
        });
    }

    @Test
    void usesLabelStyleWithoutAddingATabStop() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WrappingLabel label = new WrappingLabel("Description");
            assertEquals(UIManager.getFont("Label.font"), label.getFont());
            assertEquals(UIManager.getColor("Label.foreground"), label.getForeground());
            assertFalse(label.isFocusable());
            assertFalse(label.isEditable());
            assertFalse(label.isOpaque());
            assertNull(label.getBorder());
            assertTrue(label.getLineWrap());
            assertTrue(label.getWrapStyleWord());
            WrappingLabel secondary = new WrappingLabel("Secondary", true);
            assertEquals(UIManager.getColor("Label.disabledForeground"), secondary.getForeground());
            secondary.updateUI();
            assertEquals(UIManager.getFont("Label.font"), secondary.getFont());
            assertEquals(UIManager.getColor("Label.disabledForeground"), secondary.getForeground());
        });
    }
}
