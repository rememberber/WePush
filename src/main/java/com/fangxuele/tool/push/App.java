package com.fangxuele.tool.push;

import com.fangxuele.tool.push.ui.Init;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.dialog.AboutDialog;
import com.fangxuele.tool.push.ui.dialog.SettingDialog;
import com.fangxuele.tool.push.ui.form.LoadingForm;
import com.fangxuele.tool.push.ui.form.MainWindow;
import com.fangxuele.tool.push.ui.frame.MainFrame;
import com.fangxuele.tool.push.ui.listener.TaskListener;
import com.fangxuele.tool.push.util.ConfigUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.fangxuele.tool.push.util.UpgradeUtil;
import com.formdev.flatlaf.extras.FlatDesktop;
import com.formdev.flatlaf.util.SystemInfo;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.ibatis.session.SqlSession;

import javax.swing.*;
import java.awt.*;

/**
 * <pre>
 * Main Enter!
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/4/20.
 */
@Slf4j
public class App {
    public static MainFrame mainFrame;

    public static ConfigUtil config = ConfigUtil.getInstance();

    public static SqlSession sqlSession = MybatisUtil.getSqlSession();

    public static SystemTray tray;

    public static TrayIcon trayIcon;

    private static void blockUnsafeStartup(String message) {
        if (System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE") != null) {
            System.exit(1); // Allow the updater to roll back without waiting on a modal dialog.
        } else {
            UiThreadUtil.runOnUi(() -> {
                JOptionPane.showMessageDialog(mainFrame, message, "本地数据安全检查未通过", JOptionPane.ERROR_MESSAGE);
                mainFrame.dispose();
                System.exit(1);
            });
        }
    }

    public static void main(String[] args) {
        if (SystemInfo.isMacOS) {
//            java -Xdock:name="WePush" -Xdock:icon=WePush.jpg ... (whatever else you normally specify here)
//            java -Xms64m -Xmx256m -Dapple.awt.application.name="WePush" -Dcom.apple.mrj.application.apple.menu.about.name="WePush" -cp "./lib/*" com.luoboduner.moo.tool.App
            System.setProperty("apple.laf.useScreenMenuBar", "true");
            System.setProperty("apple.awt.application.name", UiConsts.APP_NAME);
            System.setProperty("com.apple.mrj.application.apple.menu.about.name", UiConsts.APP_NAME);
            System.setProperty("apple.awt.application.appearance", "system");
            System.setProperty("apple.awt.enableTemplateImages", "true");
            System.setProperty("flatlaf.useRoundedPopupBorder", "true");

            FlatDesktop.setAboutHandler(() -> UiThreadUtil.runOnUi(() -> {
                if (mainFrame == null || !mainFrame.isReady()) return;
                try {
                    AboutDialog dialog = new AboutDialog();

                    dialog.pack();
                    dialog.setVisible(true);
                } catch (Exception e2) {
                    log.error(ExceptionUtils.getStackTrace(e2));
                }
            }));
            FlatDesktop.setPreferencesHandler(() -> UiThreadUtil.runOnUi(() -> {
                if (mainFrame == null || !mainFrame.isReady()) return;
                try {
                    SettingDialog dialog = new SettingDialog();

                    dialog.pack();
                    dialog.setVisible(true);
                } catch (Exception e2) {
                    log.error(ExceptionUtils.getStackTrace(e2));
                }
            }));
            FlatDesktop.setQuitHandler(response -> {
                response.cancelQuit();
                UiThreadUtil.runOnUi(() -> {
                    if (mainFrame != null && mainFrame.isReady()) Init.requestShutdown();
                });
            });

        }

        SwingUtilities.invokeLater(() -> {
            Init.initTheme();
            mainFrame = new MainFrame();
            mainFrame.init();
            JPanel loadingPanel = new LoadingForm().getLoadingPanel();
            mainFrame.add(loadingPanel);
            mainFrame.pack();
            mainFrame.setVisible(true);
            Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
            if (config.isDefaultMaxWindow() || screenSize.getWidth() <= 1366) {
                // 低分辨率下自动最大化窗口
                mainFrame.setExtendedState(JFrame.MAXIMIZED_BOTH);
            }
            mainFrame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

            UiThreadUtil.runOffUi(() -> {
                try { UpgradeUtil.smoothUpgrade(); }
                catch (RuntimeException error) {
                    log.error("Classic schema upgrade failed: {}", error.getClass().getSimpleName());
                    blockUnsafeStartup("本地数据库升级未完成，为保护数据已阻止启动。请保留现有数据和备份。");
                    return;
                }
                if (sqlSession == null || !UiConsts.APP_VERSION.equals(config.getBeforeVersion())) {
                    log.error("Classic data migration did not complete; startup and scheduling blocked");
                    blockUnsafeStartup("本地数据库升级未完成，为保护数据已阻止启动。请保留现有数据，并查看日志或使用兼容版本恢复。");
                    return;
                }
                try {
                    MybatisUtil.verifyTaskSchema();
                } catch (Exception error) {
                    log.error("Classic task schema validation failed: {}", error.getClass().getSimpleName());
                    blockUnsafeStartup("本地任务数据结构不完整，为防止错误执行已停止启动。请保留原数据并恢复兼容备份。");
                    return;
                }
                try {
                    // Validate BOTH stores before either can generate a new key or modify old plaintext.
                    java.nio.file.Path database = java.nio.file.Path.of(com.fangxuele.tool.push.util.SystemUtil.CONFIG_HOME, "WePush.db");
                    com.fangxuele.tool.push.maintenance.ClassicCredentials.validateDatabase(database);
                    config.validateCredentials();
                    com.fangxuele.tool.push.maintenance.ClassicCredentials.migrateDatabase(database);
                    config.migrateCredentials();
                } catch (Exception error) {
                    // Do not include decrypted data or user credentials in diagnostic output.
                    log.error("Classic private credential migration failed: {}", error.getClass().getSimpleName());
                    blockUnsafeStartup("本地凭据保护升级未完成，为保护数据及任务安全已停止启动。请保留安全密钥和数据备份后再恢复。");
                    return;
                }
                UiThreadUtil.runOnUi(() -> {
                    try {
                        Init.initGlobalFont();
                        mainFrame.setContentPane(MainWindow.getInstance().getMainPanel());
                        MainWindow.getInstance().init();
                        Init.initAllTab();
                        Init.initOthers();
                        mainFrame.addListeners();
                        mainFrame.remove(loadingPanel);
                    } catch (RuntimeException error) {
                        log.error("Classic main window initialization failed: {}", error.getClass().getSimpleName());
                        blockUnsafeStartup("界面初始化失败，已阻止任务自动执行。请保留现有数据并查看日志。");
                        return;
                    }
                    try {
                        com.fangxuele.tool.push.update.ClassicRestartUpdate.markReady();
                    } catch (Exception error) {
                        log.error("Classic update readiness not acknowledged", error);
                        if (System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE") != null) System.exit(1);
                    }
                    Init.startUpdateChecks();
                    Init.fontSizeGuide();
                    Init.initTray();

                    // 重启应用时把所有定时任务重新加入到任务队列
                    UiThreadUtil.runOffUi(TaskListener::addAllScheduledTask);
                    UiThreadUtil.runOffUi(() -> {
                        if (config.isAiIntegrationEnabled()) {
                            try {
                                com.fangxuele.tool.push.ai.ClassicAiIntegration.enable();
                            } catch (Exception e) {
                                log.warn("Classic AI 接入启动失败", e);
                            }
                        }
                    });
                });
            });
        });
    }
}
