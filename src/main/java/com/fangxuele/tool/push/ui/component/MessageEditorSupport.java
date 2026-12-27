package com.fangxuele.tool.push.ui.component;

import com.fangxuele.tool.push.util.MessageTemplatePreview;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Shared offline sample preview and keyboard variable autocomplete for all channels. */
public final class MessageEditorSupport {
    private static final String[] TOKENS = {
            "$var0", "$var1", "$var2", "$var3", "$var4", "$var5", "${NICK_NAME}", "${DATE}", "${TIME}", "${DATE_TIME}", "${ENTER}"
    };
    private static final String INSTALLED = "wepush.variables.installed";
    private static final String CHANGE_TRACKING = "wepush.editor.changeTracking";
    private MessageEditorSupport() {}

    public static void installVariables(Component root, Consumer<JTextComponent> onFocus) {
        if (root instanceof JTextComponent text && !(text instanceof JPasswordField) && text.isEditable()) {
            if (!Boolean.TRUE.equals(text.getClientProperty(INSTALLED))) {
                text.putClientProperty(INSTALLED, Boolean.TRUE);
                text.addFocusListener(new FocusAdapter() {
                    @Override public void focusGained(FocusEvent event) { onFocus.accept(text); }
                });
                String action = "insertMessageVariable";
                text.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK), action);
                text.getActionMap().put(action, new AbstractAction() {
                    @Override public void actionPerformed(ActionEvent event) { showVariables(text, text); }
                });
            }
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) installVariables(child, onFocus);
        }
    }

    public static void showVariables(Component anchor, JTextComponent target) {
        if (target == null || !target.isShowing() || !target.isEditable()) {
            JOptionPane.showMessageDialog(anchor, "先把光标放在消息内容或变量字段，再选择变量。", "插入变量", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JPopupMenu popup = new JPopupMenu();
        JLabel heading = new JLabel("  插入模板变量");
        heading.setEnabled(false);
        popup.add(heading);
        for (String variable : TOKENS) {
            JMenuItem item = new JMenuItem(variable);
            item.addActionListener(e -> { target.replaceSelection(variable); target.requestFocusInWindow(); });
            popup.add(item);
        }
        popup.show(anchor, 0, anchor.getHeight());
    }

    public static void installChangeTracking(Component root, Runnable onChange) {
        if (root instanceof JComponent component && !Boolean.TRUE.equals(component.getClientProperty(CHANGE_TRACKING))) {
            component.putClientProperty(CHANGE_TRACKING, Boolean.TRUE);
            if (component instanceof JTextComponent text) {
                text.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                    public void insertUpdate(javax.swing.event.DocumentEvent e) { onChange.run(); }
                    public void removeUpdate(javax.swing.event.DocumentEvent e) { onChange.run(); }
                    public void changedUpdate(javax.swing.event.DocumentEvent e) { onChange.run(); }
                });
            } else if (component instanceof JComboBox<?> combo) combo.addActionListener(e -> onChange.run());
            else if (component instanceof JToggleButton toggle) toggle.addItemListener(e -> onChange.run());
            else if (component instanceof JTable table) {
                javax.swing.event.TableModelListener listener = e -> onChange.run();
                table.getModel().addTableModelListener(listener);
                table.addPropertyChangeListener("model", e -> {
                    if (e.getOldValue() instanceof javax.swing.table.TableModel old) old.removeTableModelListener(listener);
                    table.getModel().addTableModelListener(listener);
                    onChange.run();
                });
            }
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) installChangeTracking(child, onChange);
        }
    }

    public static boolean commitTableEdits(Component root) {
        if (root instanceof JTable table && table.isEditing() && !table.getCellEditor().stopCellEditing()) return false;
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) if (!commitTableEdits(child)) return false;
        }
        return true;
    }

    /** Snapshot of actual editor values, including tables; not persisted or displayed. */
    public static List<String> snapshot(Component root) {
        List<String> values = new ArrayList<>();
        collect(root, values, true, true);
        return List.copyOf(values);
    }

    /** Compare editor revisions without retaining a second plaintext copy of credentials. */
    public static String fingerprint(Component root) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            for (String value : snapshot(root)) {
                byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
                java.util.Arrays.fill(bytes, (byte) 0);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static void collect(Component component, List<String> values, boolean includeHidden, boolean snapshot) {
        if (!includeHidden && !component.isVisible()) return;
        if (component instanceof JPasswordField password) {
            if (snapshot) values.add(password.getText());
            return; // never surface secrets in local preview.
        }
        if (component instanceof JTextComponent text) {
            if (snapshot || text.isEditable() && !text.getText().isBlank()) {
                values.add(snapshot ? text.getText() : fieldLabel(text) + "\n" + text.getText());
            }
            return;
        }
        if (component instanceof JComboBox<?> combo) {
            if (snapshot) values.add(String.valueOf(combo.getSelectedItem()));
            return;
        }
        if (component instanceof JToggleButton toggle) {
            if (snapshot) values.add(String.valueOf(toggle.isSelected()));
            return;
        }
        if (component instanceof JTable table) {
            boolean sensitive = Boolean.TRUE.equals(table.getClientProperty("wepush.preview.sensitive"));
            for (int row = 0; row < table.getModel().getRowCount(); row++) {
                for (int column = 0; column < table.getModel().getColumnCount(); column++) {
                    Object value = table.getModel().getValueAt(row, column);
                    if (snapshot) {
                        values.add(String.valueOf(value));
                    } else if (!sensitive && value != null && !value.toString().isBlank()
                            && !table.getModel().getColumnName(column).isEmpty()) {
                        values.add(table.getModel().getColumnName(column) + "\n" + value);
                    }
                }
            }
            return;
        }
        if (component instanceof JTabbedPane tabs && !snapshot) {
            for (int i = 0; i < tabs.getTabCount(); i++) {
                if (tabs.isEnabledAt(i)) collect(tabs.getComponentAt(i), values, true, false);
            }
            return;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) collect(child, values, includeHidden, snapshot);
        }
    }

    private static String fieldLabel(JTextComponent text) {
        Container parent = text.getParent();
        if (parent == null) return "消息字段";
        for (Component sibling : parent.getComponents()) {
            if (sibling instanceof JLabel label && label.getLabelFor() == text && !label.getText().isBlank()) return label.getText();
        }
        // Most existing Classic forms are IntelliJ grids without labelFor. Use row metadata.
        if (parent.getLayout() instanceof com.intellij.uiDesigner.core.GridLayoutManager grid) {
            try {
                int row = grid.getConstraintsForComponent(text).getRow();
                for (Component sibling : parent.getComponents()) {
                    if (sibling instanceof JLabel label &&
                            grid.getConstraintsForComponent(label).getRow() == row && !label.getText().startsWith("<html")) return label.getText();
                }
            } catch (RuntimeException ignored) { }
        }
        return "消息字段";
    }

    /** Displays a local sample, never executes Velocity or sends anything. */
    public static void showPreview(Component parent, Component editor) {
        List<String> fields = new ArrayList<>();
        collect(editor, fields, false, false);
        JTextField sample = new JTextField("样例0|样例1|样例2|样例3|样例4|样例5");
        JTextArea output = new JTextArea(16, 54);
        output.setEditable(false); output.setLineWrap(true); output.setWrapStyleWord(true);
        Runnable render = () -> {
            List<String> samples = Arrays.asList(sample.getText().split("\\|", -1));
            output.setText(fields.isEmpty() ? "当前编辑区还没有可预览内容。"
                    : MessageTemplatePreview.render(String.join("\n\n", fields), samples, LocalDateTime.now()));
            output.setCaretPosition(0);
        };
        sample.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { render.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { render.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { render.run(); }
        });
        JPanel box = new JPanel(new BorderLayout(0, 8));
        JPanel header = new JPanel(new BorderLayout(0, 6));
        header.add(new JLabel("<html>仅本地替换简单变量，<b>不会调用渠道接口或发送消息</b>。<br>复杂 Velocity 逻辑保持原文，渠道最终格式以真实测试为准。</html>"), BorderLayout.NORTH);
        JPanel inputs = new JPanel(new BorderLayout(8, 0));
        inputs.add(new JLabel("示例列（| 分隔）"), BorderLayout.WEST); inputs.add(sample, BorderLayout.CENTER);
        header.add(inputs, BorderLayout.SOUTH); box.add(header, BorderLayout.NORTH);
        box.add(new JScrollPane(output), BorderLayout.CENTER);
        render.run();
        JOptionPane.showMessageDialog(parent, box, "本地样例预览（不发送）", JOptionPane.PLAIN_MESSAGE);
    }
}
