package dev.swinginweb;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * Serves the web client (index.html, client.js, style.css) from the classpath
 * using the JDK built-in HTTP server. The {{WS_PORT}} placeholder in index.html
 * is substituted per request so the client knows which WebSocket port to use.
 */
final class StaticServer {

    private final HttpServer server;
    private final int wsPort;
    private final String appName;

    StaticServer(String host, int port, int wsPort, String appName) throws IOException {
        this.wsPort = wsPort;
        this.appName = appName == null || appName.isBlank() ? "Java Swing application" : appName;
        this.server = HttpServer.create(new InetSocketAddress(host, port), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "http-worker");
            t.setDaemon(true);
            return t;
        }));
    }

    void start() {
        server.start();
        System.out.println("[swinginweb] Web client: http://" + host() + ":" + server.getAddress().getPort());
    }

    void stop() {
        server.stop(0);
    }

    private String host() {
        InetSocketAddress addr = server.getAddress();
        java.net.InetAddress a = addr.getAddress();
        if (a == null) {
            return "localhost";
        }
        String h = a.getHostAddress();
        return ("0.0.0.0".equals(h) || "::".equals(h)) ? "localhost" : h;
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        try {
            if (path.equals("/health")) {
                respond(ex, 200, "application/json",
                        MiniJson.object("status", "ok", "wsPort", wsPort).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals("/")) {
                path = "/index.html";
            }
            if (path.contains("..")) {
                respond(ex, 403, "text/plain", "Forbidden".getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] data = readResource(path);
            if (data == null) {
                respond(ex, 404, "text/plain", ("Not found: " + path).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals("/index.html")) {
                String html = new String(data, StandardCharsets.UTF_8);
                html = html.replace("{{WS_PORT}}", String.valueOf(wsPort));
                html = html.replace("{{APP_NAME}}", escapeHtml(appName));
                data = html.getBytes(StandardCharsets.UTF_8);
            }
            respond(ex, 200, contentType(path), data);
        } catch (Exception e) {
            e.printStackTrace();
            try {
                respond(ex, 500, "text/plain", "Internal error".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // connection already gone
            }
        }
    }

    private byte[] readResource(String path) throws IOException {
        try (var in = StaticServer.class.getResourceAsStream("/web" + path)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private void respond(HttpExchange ex, int code, String contentType, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }

    private static String contentType(String path) {
        if (path.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (path.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        if (path.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (path.endsWith(".json")) {
            return "application/json";
        }
        if (path.endsWith(".png")) {
            return "image/png";
        }
        if (path.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (path.endsWith(".ico")) {
            return "image/x-icon";
        }
        return "application/octet-stream";
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}