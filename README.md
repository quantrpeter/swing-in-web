# SwingInWeb

![SwingInWeb — run Java Swing in the browser](docs/banner.png)

**Run Java Swing applications in the browser** — a compact, open implementation of the
"WebSwing" concept.

The Swing application runs **unchanged** inside a JVM on the server, rendered on a virtual
X display (Xvfb). SwingInWeb captures the rendered UI, streams it to any browser as JPEG
frames over a WebSocket, and injects the browser's mouse/keyboard events back into the
Swing component hierarchy. The user sees and uses a normal desktop app — in a browser tab.

```
┌──────────────────────────────── Server ────────────────────────────────┐
│                                                                        │
│   ┌─────────────┐  pixels   ┌─────────────┐   JPEG    ┌─────────────┐  │
│   │  Swing app  │──────────▶│ FramePump   │──────────▶│ Bridge      │  │
│   │  (JVM+Xvfb) │  (Robot)  │ change-diff │ broadcast │ WebSocket   │  │
│   └──────▲──────┘           └─────────────┘           └──────▲──────┘  │
│          │ AWT events (dispatched on the EDT)                │         │
│   ┌──────┴───────┐    mouse/keyboard JSON              ┌─────┴─────┐   │
│   │ InputController│◀──────────────────────────────────│  Browser  │   │
│   └──────────────┘                                    │  <canvas> │   │
│                                                        └───────────┘   │
│   StaticServer (JDK HttpServer) serves the web client on :8080         │
└────────────────────────────────────────────────────────────────────────┘
```

No Swing code changes, no applet, no browser plugin — the app just *is* a stream,
like WebSwing, VNC, or xpra do for desktops.

## Quick start

```bash
# 1. one-time: install the virtual X server
sudo apt install xvfb

# 2. build + run (the script builds automatically if needed)
./run.sh

# 3. open
#    http://localhost:8080
```

You should see the bundled **SwingPaint** demo drawing app. Draw on the canvas, pick
colors, open menus, type in the text field — everything round-trips through the bridge.

## Running your own Swing app

Put your app (and its dependencies) on the classpath and name the main class:

```bash
java -cp target/swinginweb.jar:path/to/your-app.jar:path/to/deps/* \
     dev.swinginweb.Main com.example.MySwingApp
```

`./run.sh` also accepts the main class and forwards it:

```bash
./run.sh com.example.MySwingApp --some-app-arg
```

Any Swing/AWT application works: `JFrame`-based tools, dialogs, menus, sliders, tables,
custom painting — the capture happens at the display level, so even `JDialog`s, color
choosers and tooltips are streamed.

## Options

| Option | Default | Meaning |
|---|---|---|
| `--http-port N` | `8080` | Port serving the web client |
| `--ws-port N` | `8081` | WebSocket port for the frame stream / input |
| `--host ADDR` | `127.0.0.1` | Bind address (`0.0.0.0` to expose on the LAN) |
| `--fps N` | `20` | Capture rate (frames are only sent when pixels change) |
| `--quality N` | `80` | JPEG quality (10–100) |
| `--screen WxH` | `1440x900` | Virtual display size |
| `--display D` | `:99` | X display; auto-started via Xvfb when headless |

Environment: `HTTP_PORT`, `WS_PORT`, `DISPLAY_NUM`, `SCREEN` for `run.sh`.

If no `DISPLAY` is set and Xvfb is installed, the server starts Xvfb and re-execs itself
automatically — `java -jar target/swinginweb.jar` works on a headless box as-is.

## How it works

1. **Launch** — your app's `main` runs on its own thread inside the server JVM; the Swing
   EDT renders the UI onto the virtual display.
2. **Capture** — `FramePump` uses an AWT `Robot` to grab the union of all showing window
   bounds up to `--fps` times per second. A pixel diff decides whether the frame changed;
   unchanged UIs cost ~0 bandwidth (only a blinking caret or animation triggers frames).
3. **Stream** — changed frames are JPEG-encoded and broadcast to every connected browser
   over the WebSocket. A small JSON `meta` message tells clients the frame geometry and
   its origin on the virtual screen (the capture is cropped to the app window).
4. **Input** — the browser maps canvas pixels back to screen coordinates and sends
   mouse/keyboard events as JSON. `InputController` finds the deepest Swing component
   under the point and dispatches real AWT `MouseEvent`/`KeyEvent`s on the EDT — so focus,
   key bindings, menu accelerators, tooltips and painting all behave exactly like local
   hardware input. No window manager is involved, so the bridge compensates where the
   missing X focus would otherwise bite: hit-testing respects Swing's layered panes
   (open popups and dialogs win over the content beneath), clicks move logical focus like
   a window manager would, and `KEY_TYPED` is synthesized for text insertion (the native
   event pump does it; direct dispatch does not).

## Features

- Any Swing/AWT app, unmodified — including dialogs, popups and tooltips
- Change-detecting capture (static UIs stay static)
- Full mouse support: move, click, double-click, drag, right-click, wheel
- Full keyboard support: layout-independent key mapping, modifiers, accelerators,
  key bindings, text input, held-key release on window blur
- Multiple browser tabs share one app session; auto-reconnect with backoff
- Letterboxed responsive canvas, custom cursor overlay, FPS/resolution readout,
  fullscreen mode
- Headless-friendly: auto-starts and owns an Xvfb lifecycle

## Limitations (v1)

- One app per server instance — run several instances on different ports for several apps
- No clipboard, sound, drag & drop or multi-monitor passthrough (yet)
- JPEG streaming rather than a real video codec — fine for UIs, not for video playback
- Input is injected into the Swing hierarchy directly; apps that rely on native window
  focus behavior may need tweaks

## Comparison with Webswing

[WebSwing](https://webswing.org) is a commercial middleware that does exactly this for
enterprise Java desktop apps (Swing/JavaFX/SWT/NetBeans), with session management,
clustering, security, etc. SwingInWeb is a clean-room mini implementation of the same
architecture in ~1500 lines of dependency-light Java — useful for understanding how such
systems work, for demos, or as a starting point.

## Development

```bash
mvn package                 # build the fat jar
./run.sh                    # run the demo
node test/wstest.js         # headless smoke test: drives the app over the
                            # WebSocket and saves frames to test/frames/*.jpg
                            # (restart the server first: the demo keeps state
                            # across connections)
```

For verbose diagnostics — every injected mouse/key event, the component it was
dispatched to, and a tap of every AWT mouse event the toolkit delivers — run with
`JAVA_TOOL_OPTIONS=-Dswinginweb.debug=true ./run.sh`.

The smoke test acts as a minimal browser client: it connects, draws a stroke, picks a
color, types into the text field, triggers Ctrl+N, opens the Help menu and the About
dialog — then saves every captured frame so the round trip can be verified visually.

## Project layout

```
pom.xml                              Maven build (fat jar via shade plugin)
run.sh                               Launcher: build + Xvfb + run
src/main/java/dev/swinginweb/
  Main.java                          Entry point, options, app launch
  XvfbManager.java                   Virtual display management (+ re-exec)
  StaticServer.java                  Web client delivery (JDK HttpServer)
  BridgeWebSocket.java               WebSocket bridge (frames out, input in)
  FramePump.java                     Robot capture, pixel diff, JPEG encode
  InputController.java               AWT event injection on the EDT
  KeyMap.java                        Browser key codes -> AWT VK codes
  MiniJson.java                      Tiny JSON parser/builder (no deps)
  demo/SwingPaint.java               Bundled demo drawing app
src/main/resources/web/              Browser client (index.html, client.js, style.css)
test/wstest.js                       Headless end-to-end smoke test
```

## License

MIT — do whatever you want with it.