package dev.swinginweb;

import org.java_websocket.WebSocket;
import org.java_websocket.framing.Framedata;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * WebSocket bridge. Browser clients connect here; binary messages outbound are
 * JPEG frames, text messages carry metadata. Inbound JSON text messages carry
 * mouse/key events which are delegated to the {@link InputController}.
 */
final class BridgeWebSocket extends WebSocketServer {

    private final Main.Options opts;
    private final InputController input = new InputController();
    private final Set<WebSocket> clients = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean forceNextFrame = new AtomicBoolean(true);
    private final java.util.concurrent.CountDownLatch started =
            new java.util.concurrent.CountDownLatch(1);

    /** Last known frame geometry, published by the frame pump for new clients. */
    private volatile int lastWidth = 1440;
    private volatile int lastHeight = 900;
    private volatile int lastOffsetX = 0;
    private volatile int lastOffsetY = 0;

    BridgeWebSocket(InetSocketAddress address, Main.Options opts) {
        super(address);
        this.opts = opts;
        // Without SO_REUSEADDR, client connections the bridge closed first
        // (e.g. after a connection-lost timeout) sit in TIME_WAIT on this
        // local port for ~60s and make an immediate restart fail to bind.
        setReuseAddr(true);
        setConnectionLostTimeout(30);
    }

    @Override
    public void onStart() {
        started.countDown();
        System.out.println("[swinginweb] WebSocket bridge listening on port " + getPort());
    }

    /** True once the listening socket is bound (set in {@link #onStart()}). */
    boolean awaitStarted(long millis) throws InterruptedException {
        return started.await(millis, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        clients.add(conn);
        forceNextFrame.set(true); // make sure the new client gets a full frame
        sendMeta(conn);
        System.out.println("[swinginweb] client connected (" + clients.size() + " online)");
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        clients.remove(conn);
        System.out.println("[swinginweb] client disconnected (" + clients.size() + " online)");
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        try {
            var msg = MiniJson.parse(message);
            String type = String.valueOf(msg.get("type"));
            switch (type) {
                case "mouse" -> input.mouse(msg);
                case "key" -> input.key(msg);
                case "ping" -> conn.send("pong");
                default -> {
                    // ignore unknown message types
                }
            }
        } catch (Exception e) {
            System.err.println("[swinginweb] Bad client message: " + e.getMessage());
        }
    }

    @Override
    public void onMessage(WebSocket conn, ByteBuffer message) {
        // Reserved for a future binary input protocol; currently unused.
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        System.err.println("[swinginweb] WebSocket error: " + ex);
    }

    /** Broadcast one JPEG frame to every connected client. */
    void broadcastFrame(byte[] jpeg) {
        if (clients.isEmpty()) {
            return;
        }
        broadcast(jpeg);
    }

    /** Tell all clients the frame geometry changed (canvas aspect + offset). */
    void broadcastMeta(int width, int height, int offsetX, int offsetY) {
        String meta = MiniJson.object("type", "meta", "width", width, "height", height,
                "ox", offsetX, "oy", offsetY);
        for (WebSocket c : clients) {
            try {
                c.send(meta);
            } catch (Exception ignored) {
            }
        }
    }

    private void sendMeta(WebSocket conn) {
        try {
            conn.send(MiniJson.object("type", "meta", "width", lastWidth, "height", lastHeight,
                    "ox", lastOffsetX, "oy", lastOffsetY));
        } catch (Exception ignored) {
        }
    }

    void setFrameInfo(int width, int height, int offsetX, int offsetY) {
        this.lastWidth = width;
        this.lastHeight = height;
        this.lastOffsetX = offsetX;
        this.lastOffsetY = offsetY;
    }

    /** True once per requested force (new client joined, or explicit reset). */
    boolean consumeForce() {
        return forceNextFrame.getAndSet(false);
    }

    void releaseAllHeldInput() {
        input.releaseAll();
    }
}