package com.fangxuele.tool.push.util;
import org.junit.Test;
import javax.swing.*;
import javax.swing.text.AbstractDocument;
import static org.junit.Assert.*;

public class UndoUtilTest {
    private static class Editor {
        private final JTextField input = new JTextField();
        private final JPasswordField password = new JPasswordField();
    }
    @Test public void registersOnceSkipsSecretsAndClearsPreviousResourceHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Editor editor = new Editor();
            AbstractDocument doc = (AbstractDocument) editor.input.getDocument();
            AbstractDocument passwordDoc = (AbstractDocument) editor.password.getDocument();
            int textCount = doc.getUndoableEditListeners().length;
            int passwordCount = passwordDoc.getUndoableEditListeners().length;
            UndoUtil.register(editor);
            UndoUtil.register(editor);
            assertEquals(textCount+1, doc.getUndoableEditListeners().length);
            assertEquals(passwordCount, passwordDoc.getUndoableEditListeners().length);
            editor.input.setText("synthetic old");
            UndoUtil.clearHistory(editor.input);
            editor.input.getActionMap().get("wepush.undo").actionPerformed(null);
            assertEquals("synthetic old", editor.input.getText());
        });
    }
}
