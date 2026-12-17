package kiwi.ingenuity.netbeans.plugin.aicoder.ui;

import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Plain label text that wraps at the available ancestor width, including long tokens.
 */
public class WrappingLabel extends JTextArea {

    private final boolean secondary;

    public WrappingLabel(String text) {
        this(text, false);
    }

    /**
     * @param secondary whether to use the look and feel's disabled label colour
     */
    public WrappingLabel(String text, boolean secondary) {
        super(text);
        this.secondary = secondary;
        setLineWrap(true);
        setWrapStyleWord(true);
        setEditable(false);
        setFocusable(false);
        setOpaque(false);
        setBorder(null);
        setMargin(new Insets(0, 0, 0, 0));
        applyLabelStyle();
        addComponentListener(new ComponentAdapter() {
            private int lastWidth;

            @Override
            public void componentResized(ComponentEvent event) {
                if (getWidth() > 0 && getWidth() != lastWidth) {
                    lastWidth = getWidth();
                    SwingUtilities.invokeLater(WrappingLabel.this::revalidate);
                }
            }
        });
    }

    @Override
    public void updateUI() {
        super.updateUI();
        applyLabelStyle();
    }

    private void applyLabelStyle() {
        setFont(UIManager.getFont("Label.font"));
        setForeground(UIManager.getColor(secondary ? "Label.disabledForeground" : "Label.foreground"));
    }

    @Override
    public Dimension getPreferredSize() {
        int width = getWidth();
        Container ancestor = getParent();
        int insetWidth = 0;
        while (ancestor != null) {
            Insets insets = ancestor.getInsets();
            insetWidth += insets.left + insets.right;
            if (ancestor.getWidth() > 0) {
                int available = Math.max(1, ancestor.getWidth() - insetWidth);
                width = width > 0 ? Math.min(width, available) : available;
                break;
            }
            ancestor = ancestor.getParent();
        }
        if (width > 0) {
            setSize(width, Short.MAX_VALUE);
        }
        Dimension preferred = super.getPreferredSize();
        return width > 0 ? new Dimension(width, preferred.height) : preferred;
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(0, getFontMetrics(getFont()).getHeight());
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }
}
