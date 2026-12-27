package com.fangxuele.tool.push.ui.listener;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.ui.Init;
import com.fangxuele.tool.push.ui.form.MainWindow;
import com.fangxuele.tool.push.util.SystemUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;

import javax.swing.*;
import java.awt.*;
import java.awt.desktop.AppReopenedListener;
import java.awt.event.*;

import static com.fangxuele.tool.push.App.mainFrame;

/**
 * <pre>
 * 窗体事件监听
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2017/6/21.
 */
public class FrameListener {

    public static void addListeners() {
        mainFrame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                MainWindow.getInstance().saveLayout();
                if (!App.config.isCloseToTray()) {
                    Init.requestShutdown();
                    return;
                }
                // macOS 红灯应对窗口 hide。WINDOW_CLOSING 里 ICONIFIED 会让红绿灯卡住。
                if (SystemUtil.isMacOs()) {
                    SwingUtilities.invokeLater(() -> mainFrame.setVisible(false));
                } else {
                    mainFrame.setExtendedState(JFrame.ICONIFIED);
                }
            }
        });

        addMacReopenHandler();

        // Double-click only the blank frame itself; child controls retain native behavior.
        App.mainFrame.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && !e.isConsumed()) {
                    if (App.mainFrame.getExtendedState() == JFrame.MAXIMIZED_BOTH) {
                        App.mainFrame.setExtendedState(JFrame.NORMAL);
                    } else {
                        App.mainFrame.setExtendedState(JFrame.MAXIMIZED_BOTH);
                    }
                }
            }
        });

        // Escape is reserved for editors, search and dialogs; don't minimize the entire window.
    }

    private static void addMacReopenHandler() {
        if (!SystemUtil.isMacOs() || !Desktop.isDesktopSupported()) {
            return;
        }
        Desktop desktop = Desktop.getDesktop();
        if (!desktop.isSupported(Desktop.Action.APP_EVENT_REOPENED)) {
            return;
        }
        desktop.addAppEventListener((AppReopenedListener) e -> UiThreadUtil.runOnUi(FrameListener::restoreMainFrame));
    }

    private static void restoreMainFrame() {
        mainFrame.setVisible(true);
        if ((mainFrame.getExtendedState() & JFrame.ICONIFIED) != 0) {
            mainFrame.setExtendedState(mainFrame.getExtendedState() & ~JFrame.ICONIFIED);
        }
        mainFrame.toFront();
        mainFrame.requestFocus();
    }
}
