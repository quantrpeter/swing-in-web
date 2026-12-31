/* SwingInWeb web client — renders streamed JPEG frames and forwards input. */
(() => {
  'use strict';

  // ----- DOM -----
  const canvas = document.getElementById('screen');
  const ctx = canvas.getContext('2d', { alpha: false });
  const stage = document.getElementById('stage');
  const wrap = document.getElementById('screenWrap');
  const cursor = document.getElementById('cursor');
  const overlay = document.getElementById('overlay');
  const overlayText = document.getElementById('overlayText');
  const dot = document.getElementById('dot');
  const statusText = document.getElementById('statusText');
  const fpsEl = document.getElementById('fps');
  const resEl = document.getElementById('res');
  const fsBtn = document.getElementById('fsBtn');

  // ----- state -----
  const WS_URL = `ws://${location.hostname}:${window.SWINGINWEB_WS_PORT || 8081}`;
  let ws = null;
  let connected = false;
  let reconnectDelay = 1000;
  let meta = null;            // { width, height, ox, oy } of the captured frame
  let pendingFrame = null;    // newest ArrayBuffer awaiting decode
  let decoding = false;
  let frames = 0;
  let firstFrameDrawn = false;
  const heldButtons = new Set();
  let lastServerPos = { x: 0, y: 0 };

  // ----- status -----
  function setStatus(text, color) {
    statusText.textContent = text;
    dot.className = 'dot ' + color;
  }

  // ----- websocket -----
  function connect() {
    setStatus('connecting…', 'yellow');
    try {
      ws = new WebSocket(WS_URL);
    } catch (e) {
      scheduleReconnect();
      return;
    }
    ws.binaryType = 'arraybuffer';

    ws.onopen = () => {
      connected = true;
      reconnectDelay = 1000;
      setStatus('connected', 'green');
    };

    ws.onclose = () => {
      connected = false;
      setStatus('disconnected — retrying…', 'red');
      overlayText.textContent = 'Connection lost — reconnecting…';
      overlay.hidden = false;
      scheduleReconnect();
    };

    ws.onerror = () => { /* onclose follows */ };

    ws.onmessage = (ev) => {
      if (typeof ev.data === 'string') {
        handleMeta(ev.data);
      } else {
        pendingFrame = ev.data; // keep only the newest frame
      }
    };
  }

  function scheduleReconnect() {
    setTimeout(connect, reconnectDelay);
    reconnectDelay = Math.min(reconnectDelay * 2, 5000);
  }

  function send(obj) {
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(obj));
    }
  }

  function handleMeta(text) {
    try {
      const m = JSON.parse(text);
      if (m.type === 'meta' && m.width > 0 && m.height > 0) {
        meta = m;
        if (canvas.width !== m.width || canvas.height !== m.height) {
          canvas.width = m.width;
          canvas.height = m.height;
        }
        resEl.textContent = `${m.width}×${m.height}`;
        layout();
      }
    } catch (e) { /* ignore malformed meta */ }
  }

  // ----- frame rendering (rAF pump, newest frame wins) -----
  function pump() {
    if (pendingFrame && !decoding) {
      const buf = pendingFrame;
      pendingFrame = null;
      decoding = true;
      createImageBitmap(new Blob([buf], { type: 'image/jpeg' }))
        .then((bmp) => {
          if (canvas.width !== bmp.width || canvas.height !== bmp.height) {
            canvas.width = bmp.width;
            canvas.height = bmp.height;
            layout();
          }
          ctx.drawImage(bmp, 0, 0);
          bmp.close();
          frames++;
          if (!firstFrameDrawn) {
            firstFrameDrawn = true;
            overlay.hidden = true;
          }
        })
        .catch((e) => {
          // Surface decode failures instead of swallowing them silently.
          console.error('[swinginweb] frame decode failed:', e);
          if (!firstFrameDrawn) {
            overlayText.textContent = 'Frame decode failed: ' + e;
            overlay.hidden = false;
          }
        })
        .finally(() => { decoding = false; });
    }
    requestAnimationFrame(pump);
  }
  requestAnimationFrame(pump);

  setInterval(() => {
    fpsEl.textContent = String(frames);
    frames = 0;
  }, 1000);

  // ----- layout: letterbox the canvas inside the stage -----
  function layout() {
    const w = canvas.width || (meta && meta.width) || 1440;
    const h = canvas.height || (meta && meta.height) || 900;
    const availW = Math.max(120, stage.clientWidth - 32);
    const availH = Math.max(120, stage.clientHeight - 32);
    const scale = Math.min(availW / w, availH / h);
    canvas.style.width = `${Math.round(w * scale)}px`;
    canvas.style.height = `${Math.round(h * scale)}px`;
  }
  window.addEventListener('resize', layout);
  layout();

  // ----- coordinate mapping: canvas pixels -> server screen pixels -----
  // The captured frame is cropped to the app window's bounds; meta.ox/oy is
  // the window origin on the virtual screen, so canvas pixels map to
  // screen coordinates as: screen = offset + canvasPixel.
  function toServer(e) {
    const r = canvas.getBoundingClientRect();
    if (r.width === 0 || r.height === 0) return null;
    const ox = (meta && meta.ox) || 0;
    const oy = (meta && meta.oy) || 0;
    return {
      x: ox + Math.round(((e.clientX - r.left) / r.width) * canvas.width),
      y: oy + Math.round(((e.clientY - r.top) / r.height) * canvas.height),
    };
  }

  // ----- mouse -----
  canvas.addEventListener('mousemove', (e) => {
    const p = toServer(e);
    if (!p) return;
    lastServerPos = p;
    send({ type: 'mouse', action: 'move', x: p.x, y: p.y, mods: e.modifiers });

    const wr = wrap.getBoundingClientRect();
    cursor.hidden = false;
    cursor.style.left = `${e.clientX - wr.left}px`;
    cursor.style.top = `${e.clientY - wr.top}px`;
  });

  canvas.addEventListener('mousedown', (e) => {
    e.preventDefault();
    const p = toServer(e);
    if (!p) return;
    lastServerPos = p;
    heldButtons.add(e.button);
    send({
      type: 'mouse', action: 'press', x: p.x, y: p.y,
      button: e.button, clicks: e.detail || 1, mods: e.modifiers,
    });
  });

  window.addEventListener('mouseup', (e) => {
    if (!heldButtons.has(e.button)) return;
    heldButtons.delete(e.button);
    const p = toServer(e) || lastServerPos;
    send({
      type: 'mouse', action: 'release', x: p.x, y: p.y,
      button: e.button, clicks: e.detail || 1, mods: e.modifiers,
    });
  });

  canvas.addEventListener('mouseleave', () => {
    cursor.hidden = true;
    // Release any buttons still held (use last known position).
    for (const b of [...heldButtons]) {
      heldButtons.delete(b);
      send({ type: 'mouse', action: 'release', x: lastServerPos.x, y: lastServerPos.y, button: b, clicks: 1, mods: 0 });
    }
  });

  canvas.addEventListener('wheel', (e) => {
    e.preventDefault();
    const p = toServer(e);
    if (!p) return;
    send({ type: 'mouse', action: 'wheel', x: p.x, y: p.y, dy: e.deltaY, mods: e.modifiers });
  }, { passive: false });

  canvas.addEventListener('contextmenu', (e) => e.preventDefault());
  canvas.addEventListener('dragstart', (e) => e.preventDefault());

  // ----- keyboard -----
  const PREVENT_DEFAULT = new Set([
    'Tab', 'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight',
    'Space', 'Home', 'End', 'PageUp', 'PageDown', 'Backspace',
  ]);

  window.addEventListener('keydown', (e) => {
    if (!connected) return;
    if (PREVENT_DEFAULT.has(e.code)) e.preventDefault();
    send({ type: 'key', action: 'press', code: e.code, key: e.key, mods: e.modifiers });
  });

  window.addEventListener('keyup', (e) => {
    if (!connected) return;
    send({ type: 'key', action: 'release', code: e.code, key: e.key, mods: e.modifiers });
  });

  window.addEventListener('blur', () => {
    send({ type: 'key', action: 'releaseAll' });
    send({ type: 'mouse', action: 'releaseAll' });
    heldButtons.clear();
  });

  // ----- fullscreen -----
  fsBtn.addEventListener('click', () => {
    if (!document.fullscreenElement) {
      if (document.documentElement.requestFullscreen) {
        document.documentElement.requestFullscreen().catch(() => {});
      }
    } else if (document.exitFullscreen) {
      document.exitFullscreen();
    }
    fsBtn.blur();
    setTimeout(layout, 120);
  });
  document.addEventListener('fullscreenchange', () => setTimeout(layout, 60));

  // Small diagnostics hook for tests / troubleshooting.
  window.swinginweb = {
    stats: () => ({
      connected,
      hasMeta: !!meta,
      frames,
      firstFrameDrawn,
      overlayHidden: overlay.hidden,
      canvas: canvas.width + 'x' + canvas.height,
    }),
  };

  connect();
})();