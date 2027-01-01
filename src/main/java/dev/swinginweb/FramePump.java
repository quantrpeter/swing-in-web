package dev.swinginweb;

import java.awt.AWTException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import javax.swing.SwingUtilities;

/**
 * Captures the rendered application UI and streams it as JPEG frames.
 *
 * On a virtual X display the union of all showing Swing windows is captured
 * with a Robot. On a native desktop (macOS/Windows) the same windows are
 * painted into an offscreen image so overlapping desktop windows never leak
 * into the stream. Frames are only encoded and sent when the pixels actually
 * changed (plus a forced frame for newly connected clients), which keeps
 * bandwidth and CPU low for mostly-static UIs.
 */
final class FramePump {

    private final BridgeWebSocket bridge;
    private final Main.Options opts;
    private final boolean paintWindows = XvfbManager.usesNativeDesktop();

    private Robot robot;
    private Thread thread;
    private volatile boolean running = true;

    // Pixel diffing buffers (reused across frames to avoid GC churn).
    private int[] bufA;
    private int[] bufB;
    private boolean havePrev;
    private int lastW = -1;
    private int lastH = -1;

    FramePump(BridgeWebSocket bridge, Main.Options opts) {
        this.bridge = bridge;
        this.opts = opts;
    }

    void start() {
        if (!paintWindows) {
            try {
                this.robot = new Robot();
            } catch (AWTException e) {
                throw new IllegalStateException(
                        "Cannot create AWT Robot — is a display available? (DISPLAY="
                                + System.getenv("DISPLAY") + ")", e);
            }
        }
        this.thread = new Thread(this::loop, "frame-pump");
        this.thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void loop() {
        long framePeriodNanos = 1_000_000_000L / Math.max(1, opts.fps);
        while (running) {
            long t0 = System.nanoTime();
            try {
                captureAndSend();
            } catch (Throwable t) {
                System.err.println("[swinginweb] frame capture failed: " + t);
                sleep(1000);
            }
            long elapsed = System.nanoTime() - t0;
            long sleepNanos = framePeriodNanos - elapsed;
            if (sleepNanos > 0) {
                sleep(sleepNanos / 1_000_000, (int) (sleepNanos % 1_000_000));
            }
        }
    }

    private void captureAndSend() throws Exception {
        Rectangle bounds = appBounds();
        BufferedImage img = paintWindows ? paintApp(bounds) : robot.createScreenCapture(bounds);
        int w = img.getWidth();
        int h = img.getHeight();

        boolean geometryChanged = w != lastW || h != lastH
                || bounds.x != lastX || bounds.y != lastY;
        boolean forced = bridge.consumeForce();
        boolean changed = geometryChanged || forced || pixelsChanged(img, w, h);
        if (!changed) {
            return;
        }

        lastW = w;
        lastH = h;
        lastX = bounds.x;
        lastY = bounds.y;
        bridge.setFrameInfo(w, h, bounds.x, bounds.y);
        bridge.broadcastFrame(encodeJpeg(img, opts.quality / 100f));
        if (InputController.DEBUG) {
            System.out.println("[debug] frame sent " + w + "x" + h + " @" + bounds.x + "," + bounds.y
                    + " geometryChanged=" + geometryChanged + " forced=" + forced);
        }
        if (geometryChanged) {
            bridge.broadcastMeta(w, h, bounds.x, bounds.y);
        }
    }

    /** Union of all showing windows; full virtual screen (or a blank canvas) as fallback. */
    private Rectangle appBounds() {
        Rectangle union = null;
        for (Window w : showingWindows()) {
            Rectangle b = w.getBounds();
            union = (union == null) ? new Rectangle(b) : union.union(b);
        }
        if (union == null) {
            if (paintWindows) {
                // Never photograph the user's real desktop while the app is starting.
                return new Rectangle(0, 0, Math.max(1, opts.width), Math.max(1, opts.height));
            }
            // App window not up yet: capture the whole virtual screen.
            return java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice().getDefaultConfiguration().getBounds();
        }
        return union;
    }

    private List<Window> showingWindows() {
        List<Window> windows = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (!w.isShowing()) {
                continue;
            }
            Rectangle b = w.getBounds();
            if (b.width <= 0 || b.height <= 0) {
                continue;
            }
            windows.add(w);
        }
        windows.sort((a, b) -> Integer.compare(stackOrder(a), stackOrder(b)));
        return windows;
    }

    /** Higher values are painted later (on top). Dialogs must cover their owners. */
    private static int stackOrder(Window w) {
        int n = 0;
        if (w.getOwner() != null) {
            n += 1;
        }
        if (w instanceof java.awt.Dialog) {
            n += 2;
        }
        if (w.isActive() || w.isFocused()) {
            n += 1;
        }
        if (w.isAlwaysOnTop()) {
            n += 4;
        }
        return n;
    }

    /** Paint showing Swing windows into an image; used on native desktops. */
    private BufferedImage paintApp(Rectangle bounds) throws Exception {
        BufferedImage img = new BufferedImage(Math.max(1, bounds.width), Math.max(1, bounds.height),
                BufferedImage.TYPE_INT_RGB);
        List<Window> windows = showingWindows();
        List<BufferedImage> layers = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            for (Window w : windows) {
                layers.add(paintWindow(w));
            }
        });
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(new Color(0x1e1e1e));
            g.fillRect(0, 0, img.getWidth(), img.getHeight());
            for (int i = 0; i < windows.size(); i++) {
                Window w = windows.get(i);
                BufferedImage layer = layers.get(i);
                if (layer == null) {
                    continue;
                }
                g.drawImage(layer, w.getX() - bounds.x, w.getY() - bounds.y, null);
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private BufferedImage paintWindow(Window w) {
        if (!w.isShowing() || w.getWidth() <= 0 || w.getHeight() <= 0) {
            return null;
        }
        BufferedImage layer = new BufferedImage(w.getWidth(), w.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D wg = layer.createGraphics();
        try {
            w.printAll(wg);
        } finally {
            wg.dispose();
        }
        return layer;
    }

    private boolean pixelsChanged(BufferedImage img, int w, int h) {
        int n = w * h;
        if (bufA == null || bufA.length != n) {
            bufA = new int[n];
            bufB = new int[n];
            havePrev = false;
        }
        img.getRGB(0, 0, w, h, bufB, 0, w);
        boolean changed = !havePrev || !Arrays.equals(bufA, bufB);
        int[] tmp = bufA;
        bufA = bufB;
        bufB = tmp;
        havePrev = true;
        return changed;
    }

    private int lastX = Integer.MIN_VALUE;
    private int lastY = Integer.MIN_VALUE;

    private byte[] encodeJpeg(BufferedImage img, float quality) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(1 << 16);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (MemoryCacheImageOutputStream mos = new MemoryCacheImageOutputStream(baos)) {
            writer.setOutput(mos);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    private void sleep(long ms) {
        sleep(ms, 0);
    }

    private void sleep(long ms, int ns) {
        try {
            Thread.sleep(ms, ns);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}