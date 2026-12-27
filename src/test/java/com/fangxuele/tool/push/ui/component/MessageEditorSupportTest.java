package com.fangxuele.tool.push.ui.component;

import org.junit.Test;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import static org.junit.Assert.*;

public class MessageEditorSupportTest {
    @Test public void fingerprintTracksFieldsAndTableWithoutRetainingPlaintext() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = new JPanel();
            JTextField text = new JTextField("example synthetic");
            JPasswordField secret = new JPasswordField("synthetic credential");
            JTable table = new JTable(new DefaultTableModel(new Object[][]{{"name", "value"}}, new String[]{"name","value"}));
            panel.add(text); panel.add(secret); panel.add(table);
            String before = MessageEditorSupport.fingerprint(panel);
            assertEquals(64, before.length());
            assertFalse(before.contains("synthetic"));
            assertEquals(before, MessageEditorSupport.fingerprint(panel));
            secret.setText("changed");
            assertNotEquals(before, MessageEditorSupport.fingerprint(panel));
            secret.setText("synthetic credential");
            assertEquals(before, MessageEditorSupport.fingerprint(panel));
            table.setValueAt("updated", 0, 1);
            assertNotEquals(before, MessageEditorSupport.fingerprint(panel));
        });
    }
}
