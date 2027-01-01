package dev.swinginweb;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Ensures an X display exists for the Swing app.
 *
 * If DISPLAY is already set and reachable, nothing happens. Otherwise (typical
 * headless server) Xvfb is started and this JVM re-execs itself with DISPLAY
 * set, because the X11 toolkit reads the environment variable at process
 * startup. The child process takes ownership of the Xvfb lifecycle.
 */
final class XvfbManager {

    private XvfbManager() {
    }

    static boolean usesNativeDesktop() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return os.contains("mac") || os.contains("darwin") || os.contains("win");
    }

    static void ensureDisplay(Main.Options opts, String[] rawArgs) {
        String display = System.getenv("DISPLAY");
        if (display != null && !display.isBlank()) {
            if (socketExists(display)) {
                System.out.println("[swinginweb] Using X display " + display);
                return;
            }
            if (usesNativeDesktop()) {
                System.out.println("[swinginweb] DISPLAY=" + display
                        + " is set but unreachable; using the native desktop instead");
            } else {
                throw new IllegalStateException("DISPLAY=" + display
                        + " is set but no X server is reachable (missing socket " + socketPath(display) + ")");
            }
        }

        if (usesNativeDesktop()) {
            System.out.println("[swinginweb] Using native desktop display");
            return;
        }

        if (System.getenv("SWINGINWEB_REEXECED") != null) {
            throw new IllegalStateException("Started Xvfb but DISPLAY is still not set after re-exec — aborting.");
        }

        String xvfb = findExecutable("Xvfb");
        if (xvfb == null) {
            throw new IllegalStateException("""
                    No DISPLAY is set and Xvfb was not found on PATH.
                    Options:
                      1. Install a virtual X server:  sudo apt install xvfb   (Debian/Ubuntu)
                      2. Run from an X session and export DISPLAY.
                      3. Use ./run.sh which handles Xvfb for you.""");
        }

        int num = pickDisplayNumber();
        String target = ":" + num;
        String ownedPid = null;

        if (!socketExists(target)) {
            List<String> cmd = List.of(xvfb, target, "-screen", "0",
                    opts.width + "x" + opts.height + "x24", "-nolisten", "tcp");
            System.out.println("[swinginweb] Starting Xvfb: " + String.join(" ", cmd));
            try {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectOutput(ProcessBuilder.Redirect.to(new File(System.getProperty("java.io.tmpdir"),
                        "swinginweb-xvfb.log")));
                pb.redirectErrorStream(true);
                Process xvfbProc = pb.start();
                if (!waitForSocket(target, 5000, xvfbProc)) {
                    throw new IllegalStateException("Xvfb did not come up (see swinginweb-xvfb.log)");
                }
                ownedPid = String.valueOf(xvfbProc.pid());
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to start Xvfb: " + e.getMessage(), e);
            }
        } else {
            System.out.println("[swinginweb] Reusing existing X display " + target);
        }

        try {
            reExec(target, ownedPid, rawArgs);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to re-exec with DISPLAY=" + target + ": " + e.getMessage(), e);
        }
        // Never returns: the re-executed JVM takes over.
        System.exit(0);
    }

    private static void reExec(String display, String xvfbPid, String[] rawArgs) throws Exception {
        String java = ProcessHandle.current().info().command().orElse("java");

        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        // Preserve the full original classpath (works for -jar, -cp and IDE launches).
        cmd.add("-cp");
        cmd.add(AppLauncher.absoluteClassPath());
        cmd.add(Main.class.getName());
        cmd.addAll(Arrays.asList(rawArgs));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(new File(System.getProperty("user.dir", ".")));
        pb.environment().put("DISPLAY", display);
        pb.environment().put("SWINGINWEB_REEXECED", "1");
        if (System.getenv("SWINGINWEB_CWD_READY") != null) {
            pb.environment().put("SWINGINWEB_CWD_READY", "1");
        }
        if (System.getenv("SWINGINWEB_CP_READY") != null) {
            pb.environment().put("SWINGINWEB_CP_READY", "1");
        }
        if (xvfbPid != null) {
            pb.environment().put("SWINGINWEB_XVFB_PID", xvfbPid);
        }
        pb.inheritIO();
        System.out.println("[swinginweb] Re-executed with DISPLAY=" + display);
        Process child = pb.start();
        int code = child.waitFor();
        System.exit(code);
    }

    private static int pickDisplayNumber() {
        for (int num = 99; num <= 120; num++) {
            if (!socketExists(":" + num)) {
                return num;
            }
        }
        throw new IllegalStateException("No free display number in :99-:120");
    }

    private static boolean waitForSocket(String display, long timeoutMs, Process xvfbProc) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (socketExists(display)) {
                return true;
            }
            if (!xvfbProc.isAlive()) {
                throw new IllegalStateException("Xvfb exited prematurely with code " + xvfbProc.exitValue());
            }
            Thread.sleep(100);
        }
        return socketExists(display);
    }

    private static boolean socketExists(String display) {
        return Files.exists(Path.of(socketPath(display)));
    }

    private static String socketPath(String display) {
        String digits = display.replaceAll("[^0-9]", "");
        return "/tmp/.X11-unix/X" + digits;
    }

    private static String findExecutable(String name) {
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        for (String dir : path.split(File.pathSeparator)) {
            File f = new File(dir, name);
            if (f.isFile() && f.canExecute()) {
                return f.getAbsolutePath();
            }
        }
        return null;
    }
}