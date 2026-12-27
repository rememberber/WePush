package com.fangxuele.tool.push.util;

import lombok.extern.slf4j.Slf4j;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import javax.swing.undo.UndoManager;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.lang.reflect.Field;

/** Per-document, idempotent undo registration. Password fields intentionally excluded. */
@Slf4j
public final class UndoUtil {
    private static final String UNDO = "wepush.editor.undo";
    private UndoUtil() {}

    public static void register(Object object) {
        for (Field field : object.getClass().getDeclaredFields()) {
            if (!JTextComponent.class.isAssignableFrom(field.getType()) || JPasswordField.class.isAssignableFrom(field.getType())) continue;
            try {
                field.setAccessible(true);
                Object value = field.get(object);
                if (value instanceof JTextComponent text && !(text instanceof JPasswordField)) install(text);
            } catch (IllegalAccessException e) {
                log.warn("undo registration unavailable for an editor field");
            }
        }
    }

    private static void install(JTextComponent field) {
        if (field.getClientProperty(UNDO) instanceof UndoManager) return;
        UndoManager manager = new UndoManager();
        field.putClientProperty(UNDO, manager);
        field.getDocument().addUndoableEditListener(manager);
        field.getActionMap().put("wepush.undo", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { if (manager.canUndo()) manager.undo(); }
        });
        field.getActionMap().put("wepush.redo", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { if (manager.canRedo()) manager.redo(); }
        });
        InputMap keys = field.getInputMap();
        for (int modifier : new int[]{InputEvent.CTRL_DOWN_MASK, InputEvent.META_DOWN_MASK}) {
            keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, modifier), "wepush.undo");
            keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, modifier), "wepush.redo");
            keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, modifier | InputEvent.SHIFT_DOWN_MASK), "wepush.redo");
        }
    }

    /** Do not let undo resurrect values belonging to a previously loaded resource. */
    public static void clearHistory(Component component) {
        if (component instanceof JTextComponent text && text.getClientProperty(UNDO) instanceof UndoManager manager) {
            manager.discardAllEdits();
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) clearHistory(child);
        }
    }
}
