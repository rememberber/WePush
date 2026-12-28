package com.fangxuele.tool.push.util;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Run in independent JVMs: never read or change the real user's application profile. */
public class ConfigDefaultsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path root;

    @Test public void cleanProfileEnablesUpdatesButPersistedChoicesWin() throws Exception {
        root = temporary.getRoot().toPath();
        Path profile = Files.createDirectory(root.resolve("home"));
        runProbe(profile, "fresh");
        runProbe(profile, "saved");
    }

    private void runProbe(Path home, String mode) throws Exception {
        Path log = root.resolve(mode + ".log");
        String java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        var pb = new ProcessBuilder(java, "-Djava.awt.headless=true",
                "-Duser.home=" + home.toAbsolutePath(), "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                ConfigDefaultsTest.class.getName(), home.toString(), mode);
        pb.directory(root.toFile());
        pb.redirectErrorStream(true).redirectOutput(log.toFile());
        pb.environment().remove("JAVA_TOOL_OPTIONS");
        pb.environment().remove("_JAVA_OPTIONS");
        pb.environment().remove("JDK_JAVA_OPTIONS");
        pb.environment().put("HOME", home.toString());
        pb.environment().put("USERPROFILE", home.toString());
        Process process = pb.start();
        try {
            assertTrue("Isolated configuration probe timed out", process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(Files.exists(log) ? readLog(log) : "", 0, process.exitValue());
            assertTrue(Files.readString(log).contains("WEPUSH_CONFIG_DEFAULTS_OK " + mode));
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static String readLog(Path log) {
        try { return Files.readString(log); }
        catch (Exception error) { return error.toString(); }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !Path.of(args[0]).toRealPath()
                .equals(Path.of(System.getProperty("user.home")).toRealPath())) {
            throw new IllegalArgumentException("Isolated profile required");
        }
        var config = ConfigUtil.getInstance();
        if ("fresh".equals(args[1])) {
            assertTrue(config.isAutoCheckUpdate());
            assertTrue(config.isAutoDownloadUpdate());
            // An existing user's explicit choices must survive a restart.
            config.setAutoCheckUpdate(false);
            config.setAutoDownloadUpdate(false);
            config.save();
        } else if ("saved".equals(args[1])) {
            assertFalse(config.isAutoCheckUpdate());
            assertFalse(config.isAutoDownloadUpdate());
        } else throw new IllegalArgumentException("Unknown fixture");
        System.out.println("WEPUSH_CONFIG_DEFAULTS_OK " + args[1]);
    }
}
