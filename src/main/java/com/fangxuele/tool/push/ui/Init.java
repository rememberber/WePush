package com.fangxuele.tool.push.ui;

import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.logic.msgsender.ProviderTrafficController;
import com.fangxuele.tool.push.logic.carriersms.CarrierSmsSessionRegistry;
import com.fangxuele.tool.push.ui.dialog.FontSizeAdjustDialog;
import com.fangxuele.tool.push.ui.component.SystemAppearance;
import com.fangxuele.tool.push.update.ClassicUpdateGuard;
import com.fangxuele.tool.push.ui.form.*;
import com.fangxuele.tool.push.util.HttpClientRegistry;
import com.fangxuele.tool.push.util.SystemUtil;
import com.fangxuele.tool.push.util.UpgradeUtil;
import com.formdev.flatlaf.*;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.formdev.flatlaf.intellijthemes.*;
import com.formdev.flatlaf.intellijthemes.materialthemeuilite.FlatMTGitHubDarkIJTheme;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.formdev.flatlaf.themes.FlatMacLightLaf;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Enumeration;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * <pre>
 * 初始化类
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2017/6/15.
 */
public class Init {

    private static final Log logger = LogFactory.get();

    /**
     * 字号初始化KEY
     */
    public static final String FONT_SIZE_INIT_PROP = "fontSizeInit";

    /**
     * 设置全局字体
     */
    public static void initGlobalFont() {
        if (StringUtils.isEmpty(App.config.getProps(FONT_SIZE_INIT_PROP))) {
            // 根据DPI调整字号
            // 得到屏幕的分辨率dpi
            // dell 1920*1080/24寸=96
            // 小米air 1920*1080/13.3寸=144
            // 小米air 1366*768/13.3寸=96
            int fontSize = 12;

            // Mac等高分辨率屏幕字号初始化
            if (SystemUtil.isMacOs()) {
                fontSize = 12;
            } else {
                fontSize = 12;
            }
            App.config.setFontSize(fontSize);
            App.config.save();
        }

        Font font = new Font(App.config.getFont(), Font.PLAIN, App.config.getFontSize());
        FontUIResource fontRes = new FontUIResource(font);
        for (Enumeration<Object> keys = UIManager.getDefaults().keys(); keys.hasMoreElements(); ) {
            Object key = keys.nextElement();
            Object value = UIManager.get(key);
            if (value instanceof FontUIResource) {
                UIManager.put(key, fontRes);
            }
        }

    }

    /**
     * 其他初始化
     */
    private static final String FOLLOW_SYSTEM = "跟随系统（自动）";
    private static Timer systemAppearanceTimer;
    private static boolean systemAppearanceDark;
    private static boolean appearanceCheckRunning;

    public static void initOthers() {
        if (systemAppearanceTimer != null) return;
        systemAppearanceTimer = new Timer(15000, e -> {
            if (!FOLLOW_SYSTEM.equals(App.config.getTheme()) || appearanceCheckRunning) return;
            appearanceCheckRunning = true;
            new SwingWorker<Boolean, Void>() {
                @Override protected Boolean doInBackground() { return SystemAppearance.isDark(); }
                @Override protected void done() {
                    appearanceCheckRunning = false;
                    try {
                        boolean dark = get();
                        if (FOLLOW_SYSTEM.equals(App.config.getTheme()) && dark != systemAppearanceDark) {
                            applySystemAppearance(dark);
                            applyThemeDetails();
                            initGlobalFont();
                            SwingUtilities.updateComponentTreeUI(App.mainFrame);
                        }
                    } catch (Exception ignored) { /* explicit theme remains available */ }
                }
            }.execute();
        });
        systemAppearanceTimer.start();
    }

    private static void applySystemAppearance(boolean dark) {
        systemAppearanceDark = dark;
        if (SystemUtil.isMacOs()) {
            if (dark) FlatMacDarkLaf.setup(); else FlatMacLightLaf.setup();
        } else {
            if (dark) FlatDarkLaf.setup(); else FlatLightLaf.setup();
        }
    }

    private static void applyThemeDetails() {
        FlatSVGIcon.ColorFilter.getInstance().setMapper(FlatLaf.isLafDark() ? color -> color : color -> color.darker().darker());
        UIManager.put("TitlePane.unifiedBackground", App.config.isUnifiedBackground());
    }

    /**
     * 初始化look and feel
     */
    public static void initTheme() {
        try {
            switch (App.config.getTheme()) {
                case FOLLOW_SYSTEM:
                    applySystemAppearance(SystemAppearance.isDark());
                    break;
                case "系统默认":
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                    break;
                case "Flat Light":
                    setAccentColor();
                    FlatLightLaf.setup();
                    break;
                case "Flat IntelliJ":
                    setAccentColor();
                    FlatIntelliJLaf.setup();
                    break;
                case "Flat Dark":
                    setAccentColor();
                    FlatDarkLaf.setup();
                    break;
                case "Dark purple":
                    FlatDarkPurpleIJTheme.setup();
                    break;
                case "IntelliJ Cyan":
                    FlatCyanLightIJTheme.setup();
                    break;
                case "IntelliJ Light":
                    FlatLightFlatIJTheme.setup();
                    break;
                case "Monocai":
                    FlatMonocaiIJTheme.setup();
                    break;
                case "Monokai Pro":
                    FlatMonokaiProIJTheme.setup();
                    UIManager.put("Button.arc", 5);
                    break;
                case "One Dark":
                    FlatOneDarkIJTheme.setup();
                    break;
                case "Gray":
                    FlatGrayIJTheme.setup();
                    break;
                case "High contrast":
                    FlatHighContrastIJTheme.setup();
                    break;
                case "GitHub Dark":
                    FlatMTGitHubDarkIJTheme.setup();
                    break;
                case "Xcode-Dark":
                    FlatXcodeDarkIJTheme.setup();
                    break;
                case "Vuesion":
                    FlatVuesionIJTheme.setup();
                    break;
                case "Flat macOS Light":
                    FlatMacLightLaf.setup();
                    break;
                case "Flat macOS Dark":
                    FlatMacDarkLaf.setup();
                    break;
                default:
                    setAccentColor();
                    FlatDarculaLaf.setup();
            }

            applyThemeDetails();

        } catch (Exception e) {
            logger.error(e);
        }
    }

    private static void setAccentColor() {
//        String accentColor = App.config.getAccentColor();
//        FlatLaf.setGlobalExtraDefaults((!accentColor.equals(SettingDialog.accentColorKeys[0]))
//                ? Collections.singletonMap("@accentColor", "$" + accentColor)
//                : null);
    }

    /**
     * 初始化所有tab（须在 EDT 调用）
     */
    public static void initAllTab() {
        MessageTypeForm.init();
        AboutForm.init();
        HelpForm.init();
        AccountManageForm.init();
        AccountEditForm.init(null);
        MessageManageForm.init();
        PeopleManageForm.init();
        PeopleEditForm.init(null);
        TaskForm.init();

    }

    /** Start only after the real main window is ready; cleanup is independent of network settings. */
    public static void startUpdateChecks() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "classic-update-scheduler"); t.setDaemon(true); return t;
        });
        executor.scheduleWithFixedDelay(() -> {
            var manager = com.fangxuele.tool.push.util.UpdateDownloadManager.getInstance();
            if (manager.getStatus() != com.fangxuele.tool.push.util.UpdateDownloadManager.Status.INSTALLING
                    && manager.getStatus() != com.fangxuele.tool.push.util.UpdateDownloadManager.Status.DOWNLOADING) {
                com.fangxuele.tool.push.update.ClassicRestartUpdate.cleanup();
                if (App.config.isAutoCheckUpdate()) UpgradeUtil.checkUpdate(true);
            }
        }, 0, 24, TimeUnit.HOURS);
    }

    /**
     * 引导用户调整字号
     */
    public static void fontSizeGuide() {
        if (StringUtils.isEmpty(App.config.getProps(FONT_SIZE_INIT_PROP))) {
            FontSizeAdjustDialog fontSizeAdjustDialog = new FontSizeAdjustDialog();
            fontSizeAdjustDialog.pack();
            fontSizeAdjustDialog.setVisible(true);
        }

        App.config.setProps(FONT_SIZE_INIT_PROP, "true");
        App.config.save();
    }

    /**
     * 初始化系统托盘
     */
    public static void initTray() {

        try {
            if (App.config.isUseTray() && SystemTray.isSupported()) {
                App.tray = SystemTray.getSystemTray();

                PopupMenu popupMenu = new PopupMenu();
                popupMenu.setFont(App.mainFrame.getContentPane().getFont());

                MenuItem openItem = new MenuItem("WePush");
                MenuItem exitItem = new MenuItem("Exit");

                openItem.addActionListener(e -> {
                    App.mainFrame.setExtendedState(JFrame.NORMAL);
                    App.mainFrame.setVisible(true);
                    App.mainFrame.requestFocus();
                });
                exitItem.addActionListener(e -> requestShutdown());

                popupMenu.add(openItem);
                popupMenu.add(exitItem);

                // 托盘统一使用无背景的专用图标，避免 Windows 下显示 Logo 的灰色圆形底。
                App.trayIcon = new TrayIcon(new FlatSVGIcon("icon/icon_push.svg").getImage(), "WePush", popupMenu);
                App.trayIcon.setImageAutoSize(true);

                App.trayIcon.addActionListener(e -> {
                    App.mainFrame.setExtendedState(JFrame.NORMAL);
                    App.mainFrame.setVisible(true);
                    App.mainFrame.requestFocus();
                });
                App.trayIcon.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        switch (e.getButton()) {
                            case MouseEvent.BUTTON1: {
                                App.mainFrame.setExtendedState(JFrame.NORMAL);
                                App.mainFrame.setVisible(true);
                                App.mainFrame.requestFocus();
                                break;
                            }
                            case MouseEvent.BUTTON2: {
                                logger.debug("托盘图标被鼠标中键被点击");
                                break;
                            }
                            case MouseEvent.BUTTON3: {
                                logger.debug("托盘图标被鼠标右键被点击");
                                break;
                            }
                            default: {
                                break;
                            }
                        }
                    }
                });

                try {
                    App.tray.add(App.trayIcon);
                } catch (AWTException e) {
                    e.printStackTrace();
                    logger.error(ExceptionUtils.getStackTrace(e));
                }

            }

        } catch (Exception e) {
            logger.error(ExceptionUtils.getStackTrace(e));
        }
    }

    /**
     * Normal exit must share the task/maintenance gate with automatic updates.
     * The verified updater already owns the gate when calling shutdown directly.
     */
    public static void requestShutdown() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(Init::requestShutdown);
            return;
        }
        if (App.mainFrame == null || !App.mainFrame.isReady()) return;
        if (!ClassicUpdateGuard.beginUpdate()) {
            JOptionPane.showMessageDialog(App.mainFrame,
                    "任务执行中或正在进行维护，请停止任务或等待操作完成再退出。", "暂不能退出",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        try {
            shutdown();
        } catch (RuntimeException e) {
            // Keep the process gated if a shutdown step fails; we must not start
            // new sends against a partly stopped HTTP/session subsystem.
            logger.error("Classic exit could not complete safely", e);
            JOptionPane.showMessageDialog(App.mainFrame,
                    "安全退出未能完成，已禁止启动新的推送任务。请查看应用日志后处理。",
                    "退出未完成", JOptionPane.ERROR_MESSAGE);
        }
    }

    public static void shutdown() {
        if (SwingUtilities.isEventDispatchThread() && App.mainFrame != null) {
            MainWindow.getInstance().saveLayout();
        }
        com.fangxuele.tool.push.ai.ClassicAiIntegration.stop();
        CarrierSmsSessionRegistry.shutdown();
        HttpClientRegistry.shutdown();
        ProviderTrafficController.resetAll();
        App.config.save();
        App.sqlSession.close();
        App.mainFrame.dispose();
        System.exit(0);
    }
}
