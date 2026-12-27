package com.fangxuele.tool.push.ui.component;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/** Small theme-native helpers; no hard-coded light-only colors or fixed text heights. */
public final class ClassicUi {
    public static final int GAP = 8, PAD = 12, SECTION = 16;
    private ClassicUi() {}

    public static JPanel panel(LayoutManager layout, int padding) {
        JPanel panel = new JPanel(layout);
        panel.setBorder(new EmptyBorder(padding, padding, padding, padding));
        return panel;
    }

    public static JLabel heading(String text) {
        return emphasis(text, 2f);
    }

    public static JLabel emphasis(String text, float extraSize) {
        JLabel label = new JLabel() {
            @Override public void updateUI() {
                super.updateUI();
                Font base = UIManager.getFont("Label.font");
                if (base != null) setFont(base.deriveFont(Font.BOLD, base.getSize2D() + extraSize));
            }
        };
        label.setText(text);
        return label;
    }

    public static JLabel muted(String text) {
        JLabel label = new JLabel(text);
        // Use ordinary foreground for readable text in high-contrast themes.
        label.putClientProperty("FlatLaf.styleClass", "small");
        return label;
    }

    public static JButton button(String text, String description, Runnable action) {
        JButton button = new JButton(text);
        button.setToolTipText(description);
        button.getAccessibleContext().setAccessibleDescription(description);
        button.addActionListener(event -> action.run());
        return button;
    }

    public static JScrollPane scroll(Component component) {
        JScrollPane scroll = new JScrollPane(component, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    public static void styleTable(JTable table) {
        table.setFillsViewportHeight(true);
        table.setRowHeight(Math.max(30, table.getFontMetrics(table.getFont()).getHeight() + 12));
        if (!Boolean.TRUE.equals(table.getClientProperty("classic.adaptiveRows"))) {
            table.putClientProperty("classic.adaptiveRows", true);
            table.addPropertyChangeListener("font", e -> {
                if (table.getFont() != null)
                    table.setRowHeight(Math.max(30, table.getFontMetrics(table.getFont()).getHeight() + 12));
            });
        }
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
    }

    public static JPanel column() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        return panel;
    }

    /** A wrapping label with native foreground, flexible width and text selection. */
    public static JTextArea description(String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setRows(2);
        // Give wrapping text a small preferred width instead of imposing its
        // full unwrapped string on parent layouts (notably IntelliJ GridLayout).
        area.setColumns(1);
        area.setMinimumSize(new Dimension(0, area.getPreferredSize().height));
        area.setBorder(new EmptyBorder(0, 0, 0, 0));
        area.setFont(UIManager.getFont("Label.font"));
        return area;
    }
}
