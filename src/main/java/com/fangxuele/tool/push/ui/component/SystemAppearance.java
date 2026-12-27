package com.fangxuele.tool.push.ui.component;

import com.fangxuele.tool.push.util.SystemUtil;

import java.awt.Toolkit;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Bounded, read-only platform preference detection. Explicit themes remain available. */
public final class SystemAppearance {
    private SystemAppearance() {}

    public static boolean isDark() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (SystemUtil.isMacOs()) {
            return read("/usr/bin/defaults", "read", "-g", "AppleInterfaceStyle").strip().equalsIgnoreCase("Dark");
        }
        if (os.contains("win")) {
            Object desktop = Toolkit.getDefaultToolkit().getDesktopProperty("win.darkMode");
            if (desktop instanceof Boolean b) return b;
            return read("reg.exe", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                    "/v", "AppsUseLightTheme").strip().endsWith("0x0");
        }
        String color = read("gsettings", "get", "org.gnome.desktop.interface", "color-scheme").toLowerCase(Locale.ROOT);
        if (color.contains("prefer-dark")) return true;
        if (color.contains("prefer-light")) return false;
        String theme = read("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme").toLowerCase(Locale.ROOT);
        if (theme.contains("dark")) return true;
        String gtk = System.getenv("GTK_THEME");
        return gtk != null && gtk.toLowerCase(Locale.ROOT).contains("dark");
    }

    private static String read(String... args) {
        Process process = null;
        try {
            process = new ProcessBuilder(args).redirectErrorStream(true).start();
            if (!process.waitFor(750, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return "";
            }
            if (process.exitValue() != 0) return "";
            return new String(process.getInputStream().readNBytes(4096), StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (Exception ignored) {
            return "";
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
