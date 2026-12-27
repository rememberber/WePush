package com.fangxuele.tool.push.ui.component;

import com.fangxuele.tool.push.App;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.LinkedHashMap;
import java.util.Map;

/** Remember normal bounds and divider proportions; never restore a window off-screen. */
public final class WindowLayoutState {
    private static final String PREFIX = "classic.layout.";
    private final JFrame frame;
    private final Timer saveTimer;
    private final Map<String, JSplitPane> dividers = new LinkedHashMap<>();
    private Rectangle normalBounds;
    private boolean enabled;

    public WindowLayoutState(JFrame frame) {
        this.frame = frame;
        saveTimer = new Timer(650, e -> saveNow());
        saveTimer.setRepeats(false);
    }

    public void addDivider(String name, JSplitPane split, double initial) {
        dividers.put(name, split);
        split.setResizeWeight(initial);
        split.setOneTouchExpandable(true);
        split.setContinuousLayout(true);
        split.setDividerSize(9);
        split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> {
            if (enabled && split.isShowing()) saveTimer.restart();
        });
        split.addComponentListener(new ComponentAdapter() {
            private boolean restored;
            @Override public void componentResized(ComponentEvent e) {
                if (!restored && dividerSize(split) > 100 && split.isShowing()) {
                    restored = true;
                    split.setDividerLocation(readRatio(name, initial));
                }
            }
        });
    }

    public void install() {
        Rectangle usable = usableBounds(frame.getGraphicsConfiguration());
        frame.setMinimumSize(new Dimension(Math.min(960, usable.width), Math.min(650, usable.height)));
        Rectangle saved = parseBounds(App.config.getProps(PREFIX + "window"));
        if (saved != null && !App.config.isDefaultMaxWindow()) {
            frame.setExtendedState(JFrame.NORMAL);
            frame.setBounds(clampToScreens(saved, frame.getMinimumSize()));
        }
        if (frame.getExtendedState() == JFrame.NORMAL) normalBounds = frame.getBounds();
        frame.addComponentListener(new ComponentAdapter() {
            @Override public void componentMoved(ComponentEvent e) { rememberBounds(); }
            @Override public void componentResized(ComponentEvent e) { rememberBounds(); }
        });
        enabled = true;
    }

    private void rememberBounds() {
        if (enabled && frame.getExtendedState() == JFrame.NORMAL && frame.isShowing()) {
            normalBounds = frame.getBounds();
            saveTimer.restart();
        }
    }

    public void saveNow() {
        if (!enabled) return;
        saveTimer.stop();
        boolean changed = false;
        if (normalBounds != null) {
            changed |= put(PREFIX + "window", normalBounds.x + "," + normalBounds.y + "," + normalBounds.width + "," + normalBounds.height);
        }
        for (var entry : dividers.entrySet()) {
            JSplitPane split = entry.getValue();
            if (dividerSize(split) <= 100 || !split.isVisible()) continue;
            double ratio = (double) split.getDividerLocation() / Math.max(1, dividerSize(split) - split.getDividerSize());
            if (ratio >= .06 && ratio <= .94) changed |= put(PREFIX + "divider." + entry.getKey(),
                    String.format(java.util.Locale.ROOT, "%.3f", ratio));
        }
        if (changed) App.config.save();
    }

    private static int dividerSize(JSplitPane split) {
        return split.getOrientation() == JSplitPane.VERTICAL_SPLIT ? split.getHeight() : split.getWidth();
    }

    private static boolean put(String key, String value) {
        if (value.equals(App.config.getProps(key))) return false;
        App.config.setProps(key, value);
        return true;
    }

    private static double readRatio(String name, double fallback) {
        try {
            double value = Double.parseDouble(App.config.getProps(PREFIX + "divider." + name));
            return value >= .06 && value <= .94 ? value : fallback;
        } catch (RuntimeException ignored) { return fallback; }
    }

    static Rectangle parseBounds(String value) {
        if (value == null) return null;
        try {
            String[] parts = value.split(",");
            if (parts.length != 4) return null;
            Rectangle result = new Rectangle(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            return result.width >= 320 && result.height >= 240 ? result : null;
        } catch (NumberFormatException ignored) { return null; }
    }

    static Rectangle clamp(Rectangle requested, Rectangle usable, Dimension minimum) {
        int width = Math.min(usable.width, Math.max(minimum.width, requested.width));
        int height = Math.min(usable.height, Math.max(minimum.height, requested.height));
        long x = Math.min((long) usable.x + usable.width - width, Math.max((long) usable.x, requested.x));
        long y = Math.min((long) usable.y + usable.height - height, Math.max((long) usable.y, requested.y));
        return new Rectangle((int) x, (int) y, width, height);
    }

    private static Rectangle clampToScreens(Rectangle requested, Dimension minimum) {
        Rectangle best = usableBounds(GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration());
        long overlap = 0;
        for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle candidate = usableBounds(device.getDefaultConfiguration());
            Rectangle intersection = requested.intersection(candidate);
            long area = intersection.isEmpty() ? 0 : (long) intersection.width * intersection.height;
            if (area > overlap) { overlap = area; best = candidate; }
        }
        return clamp(requested, best, minimum);
    }

    private static Rectangle usableBounds(GraphicsConfiguration config) {
        Rectangle rect = new Rectangle(config.getBounds());
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
        rect.x += insets.left; rect.y += insets.top;
        rect.width -= insets.left + insets.right; rect.height -= insets.top + insets.bottom;
        return rect;
    }
}
