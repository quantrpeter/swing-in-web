package dev.swinginweb;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * SwingInWeb — run Java Swing applications in the browser.
 *
 * The Swing app runs inside this JVM on a (virtual) X display. A frame pump
 * captures the rendered UI, encodes it as JPEG and streams it to connected
 * browsers over a WebSocket. Mouse/keyboard events from the browser are
 * injected back into the Swing component hierarchy on the EDT.
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        Options opts = Options.parse(args);

        // Deterministic rendering regardless of _JAVA_OPTIONS in the environment.
        System.setProperty("sun.java2d.uiScale", "1.0");

        // Own an Xvfb process we may have inherited from a parent re-exec.
        adoptInheritedXvfb();

        // Make sure we have an X display; may start Xvfb and re-exec this JVM.
        XvfbManager.ensureDisplay(opts, args);

        // Launch the Swing application (its main runs on a dedicated thread;
        // the Swing EDT keeps the JVM alive).
        launchApp(opts);

        if (InputController.DEBUG) {
            InputController.installDebugTap();
        }

        // Web servers: static files (HTTP) + WebSocket bridge.
        StaticServer http;
        BridgeWebSocket bridge;
        try {
            http = new StaticServer(opts.host, opts.httpPort, opts.wsPort);
            bridge = new BridgeWebSocket(new InetSocketAddress(opts.host, opts.wsPort), opts);
        } catch (java.net.SocketException e) {
            System.err.println("[swinginweb] Cannot bind " + opts.host + ":" + opts.httpPort + "/"
                    + opts.wsPort + " (" + e.getMessage() + ").");
            System.err.println("[swinginweb] Is another SwingInWeb instance already running?");
            System.exit(3);
            return;
        }
        http.start();
        bridge.start();

        // The WS server binds asynchronously; a failed bind (port taken) only
        // surfaces via onError, so make sure we actually came up before we
        // advertise the app — otherwise the browser would wait forever.
        if (!bridge.awaitStarted(5000)) {
            System.err.println("[swinginweb] WebSocket bridge never came up on port "
                    + opts.wsPort + " (bind failed — see error above).");
            System.exit(3);
        }

        FramePump pump = new FramePump(bridge, opts);
        pump.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            pump.stop();
            try {
                bridge.stop(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            http.stop();
        }, "swinginweb-shutdown"));

        System.out.println();
        System.out.println("  SwingInWeb — Java Swing, in your browser");
        System.out.println("  ───────────────────────────────────────────");
        System.out.println("  app        : " + opts.mainClass
                + (opts.appArgs.length > 0 ? " " + String.join(" ", opts.appArgs) : ""));
        System.out.println("  open in browser : http://" + displayHost(opts.host) + ":" + opts.httpPort);
        System.out.println("  websocket  : ws://" + displayHost(opts.host) + ":" + opts.wsPort);
        System.out.println("  display    : " + displayOf(opts) + " (" + opts.width + "x" + opts.height + ")");
        System.out.println("  capture    : up to " + opts.fps + " fps, JPEG q" + opts.quality);
        System.out.println();
        System.out.println("  Press Ctrl+C to stop.");
        System.out.println();
    }

    private static void launchApp(Options opts) {
        Thread t = new Thread(() -> {
            try {
                Class<?> mainClass = Class.forName(opts.mainClass);
                Method main = mainClass.getMethod("main", String[].class);
                main.invoke(null, (Object) opts.appArgs);
            } catch (Throwable e) {
                System.err.println("[swinginweb] Failed to launch app class: " + opts.mainClass);
                e.printStackTrace();
            }
        }, "app-main");
        t.start();
    }

    /** If a previous process started Xvfb for us, kill it when we exit. */
    private static void adoptInheritedXvfb() {
        String pid = System.getenv("SWINGINWEB_XVFB_PID");
        if (pid == null || pid.isBlank()) {
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                ProcessHandle.of(Long.parseLong(pid.trim())).ifPresent(ProcessHandle::destroy);
            } catch (Exception ignored) {
                // best effort
            }
        }, "xvfb-cleanup"));
    }

    private static String displayHost(String host) {
        return "0.0.0.0".equals(host) ? "localhost" : host;
    }

    private static String displayOf(Options opts) {
        String display = System.getenv("DISPLAY");
        return (display != null && !display.isBlank()) ? display : opts.display;
    }

    /** Parsed command line options. */
    static final class Options {
        String mainClass = "dev.swinginweb.demo.SwingPaint";
        String[] appArgs = new String[0];
        String host = "127.0.0.1";
        int httpPort = 8080;
        int wsPort = 8081;
        int fps = 20;
        int quality = 80;
        int width = 1440;
        int height = 900;
        String display = ":99";
        final List<String> rawArgs = new ArrayList<>();

        static Options parse(String[] args) {
            Options o = new Options();
            List<String> positional = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                o.rawArgs.add(a);
                switch (a) {
                    case "--help", "-h" -> {
                        printHelp();
                        System.exit(0);
                    }
                    case "--http-port" -> o.httpPort = Integer.parseInt(args[++i]);
                    case "--ws-port" -> o.wsPort = Integer.parseInt(args[++i]);
                    case "--host" -> o.host = args[++i];
                    case "--fps" -> o.fps = clamp(Integer.parseInt(args[++i]), 1, 60);
                    case "--quality" -> o.quality = clamp(Integer.parseInt(args[++i]), 10, 100);
                    case "--screen" -> {
                        String[] wh = args[++i].toLowerCase().split("x");
                        o.width = Integer.parseInt(wh[0]);
                        o.height = Integer.parseInt(wh[1]);
                    }
                    case "--display" -> o.display = args[++i];
                    default -> {
                        if (a.startsWith("--")) {
                            System.err.println("[swinginweb] Unknown option: " + a);
                            System.exit(2);
                        }
                        positional.add(a);
                    }
                }
            }
            if (!positional.isEmpty()) {
                o.mainClass = positional.get(0);
                o.appArgs = positional.subList(1, positional.size()).toArray(new String[0]);
            }
            return o;
        }

        private static int clamp(int v, int lo, int hi) {
            return Math.max(lo, Math.min(hi, v));
        }

        private static void printHelp() {
            System.out.println("""
                    SwingInWeb — run Java Swing applications in the browser

                    Usage: java -jar swinginweb.jar [options] [main-class] [app-args...]

                    Options:
                      --http-port N   HTTP port for the web client (default 8080)
                      --ws-port N     WebSocket port for the stream (default 8081)
                      --host ADDR     Bind address (default 127.0.0.1; use 0.0.0.0 for LAN)
                      --fps N         Capture rate, 1-60 (default 20)
                      --quality N     JPEG quality 10-100 (default 80)
                      --screen WxH    Virtual display size (default 1440x900)
                      --display D     X display to use (default :99, auto-started via Xvfb)

                    Without a main-class, the bundled SwingPaint demo app is started.
                    Examples:
                      java -jar swinginweb.jar
                      java -jar swinginweb.jar --http-port 9000 com.example.MySwingApp
                    """);
        }
    }
}