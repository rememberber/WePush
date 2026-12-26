package com.fangxuele.wepush.next.service.app;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * A private child-process control channel used only by Desktop-owned standalone
 * services. No network endpoint or general shutdown API is exposed.
 */
final class PortableStdinControl {
    static final String ENV_FLAG = "WEPUSH_PORTABLE_CONTROL_STDIN";

    private PortableStdinControl() {}

    static boolean enabled(String flag, String mode) {
        return "true".equals(flag) && "standalone".equalsIgnoreCase(mode);
    }

    static void awaitShutdown(InputStream input, Runnable close) {
        // The pipe is the ownership signal. EOF also means Desktop disappeared
        // without issuing a command (e.g. crash), so close the context safely.
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if ("shutdown".equals(line)) break;
            }
        } catch (IOException ignored) {
            // A broken dedicated pipe is equivalent to losing its owner.
        }
        close.run();
    }
}
