#!/usr/bin/env node
/**
 * SwingInWeb end-to-end smoke test.
 *
 * Acts like a minimal browser client: connects to the WebSocket bridge,
 * captures streamed frames, and drives the Swing app with synthetic
 * mouse/keyboard input. Saves frames to disk so the round trip can be
 * verified visually.
 *
 * Usage:  node test/wstest.js [ws-url] [output-dir]
 * Env:    WS_URL (default ws://localhost:8081), OUT (default ./test/frames)
 *
 * Note: restart the server before each run — the Swing app keeps its state
 * (strokes, tool, dialogs) across connections, which would skew the frames.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const WS_URL = process.argv[2] || process.env.WS_URL || 'ws://localhost:8081';
const OUT = process.argv[3] || process.env.OUT || path.join(__dirname, 'frames');
fs.mkdirSync(OUT, { recursive: true });

let meta = null;
let latestFrame = null;
let frameCount = 0;
let savedCount = 0;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function saveLatest(label) {
  if (!latestFrame) {
    console.log(`  ! no frame yet for "${label}"`);
    return null;
  }
  const file = path.join(OUT, `${String(++savedCount).padStart(2, '0')}-${label}.jpg`);
  fs.writeFileSync(file, Buffer.from(latestFrame));
  console.log(`  saved ${file} (${latestFrame.byteLength} bytes)`);
  return file;
}

/** Wait briefly for a changed frame to arrive, then save it. */
async function grab(label, waitMs = 600) {
  await sleep(waitMs);
  return saveLatest(label);
}

function send(obj) {
  ws.send(JSON.stringify(obj));
}

function pt(fx, fy) {
  // fractional position inside the current frame -> screen coordinates
  const m = meta || { width: 1440, height: 900, ox: 0, oy: 0 };
  return {
    x: Math.round(m.ox + m.width * fx),
    y: Math.round(m.oy + m.height * fy),
  };
}

function local(lx, ly) {
  // position inside the app window (frame-local pixels) -> screen coordinates
  const m = meta || { width: 1440, height: 900, ox: 0, oy: 0 };
  return { x: m.ox + lx, y: m.oy + ly };
}

async function mouseMove(p) {
  send({ type: 'mouse', action: 'move', x: p.x, y: p.y });
  await sleep(60);
}

async function click(p, { button = 0, clicks = 1 } = {}) {
  await mouseMove(p);
  send({ type: 'mouse', action: 'press', x: p.x, y: p.y, button, clicks, mods: 0 });
  await sleep(80);
  send({ type: 'mouse', action: 'release', x: p.x, y: p.y, button, clicks, mods: 0 });
  await sleep(150);
}

async function typeText(text) {
  // physical codes for the non-alphanumeric characters we type
  const CODES = { ' ': 'Space', '!': 'Digit1' };
  for (const ch of text) {
    const shift = ch >= 'A' && ch <= 'Z';
    const code = CODES[ch] || ('Key' + ch.toUpperCase());
    const mods = shift ? 8 : 0;
    send({ type: 'key', action: 'press', code, key: ch, mods });
    await sleep(40);
    send({ type: 'key', action: 'release', code, key: ch, mods });
    await sleep(40);
  }
}

async function keyCombo(code, key, mods) {
  send({ type: 'key', action: 'press', code, key, mods });
  await sleep(60);
  send({ type: 'key', action: 'release', code, key, mods });
  await sleep(100);
}

const ws = new WebSocket(WS_URL);
ws.binaryType = 'arraybuffer';

ws.onmessage = (ev) => {
  if (typeof ev.data === 'string') {
    try {
      const m = JSON.parse(ev.data);
      if (m.type === 'meta') {
        meta = m;
        console.log(`meta: ${m.width}x${m.height} @ (${m.ox},${m.oy})`);
      }
    } catch { /* ignore */ }
    return;
  }
  frameCount++;
  latestFrame = ev.data;
};

ws.onerror = (e) => {
  console.error('websocket error:', e.message || e);
};

ws.onclose = () => {
  console.error('websocket closed');
  process.exitCode = 1;
};

ws.onopen = async () => {
  try {
    console.log(`connected to ${WS_URL}`);

    // 1. Initial render
    await sleep(2000);
    console.log('1) initial frame');
    await grab('initial', 300);

    if (!meta) {
      console.error('FATAL: never received meta message');
      process.exit(1);
    }

    // 2. Draw a wavy stroke on the canvas
    console.log('2) drawing a stroke');
    let p = pt(0.30, 0.55);
    await mouseMove(p);
    send({ type: 'mouse', action: 'press', x: p.x, y: p.y, button: 0, clicks: 1, mods: 0 });
    for (let i = 1; i <= 25; i++) {
      const q = pt(0.30 + i * 0.015, 0.55 + Math.sin(i / 3.5) * 0.08);
      send({ type: 'mouse', action: 'move', x: q.x, y: q.y });
      await sleep(25);
    }
    send({ type: 'mouse', action: 'release', x: p.x + 300, y: p.y, button: 0, clicks: 1, mods: 0 });
    await grab('after-draw');

    // 3. Click a color swatch in the toolbar, then draw again
    console.log('3) color swatch + second stroke');
    await click(local(163, 42)); // red swatch
    p = pt(0.55, 0.40);
    await mouseMove(p);
    send({ type: 'mouse', action: 'press', x: p.x, y: p.y, button: 0, clicks: 1, mods: 0 });
    for (let i = 1; i <= 12; i++) {
      const q = pt(0.55 + i * 0.02, 0.40 + i * 0.012);
      send({ type: 'mouse', action: 'move', x: q.x, y: q.y });
      await sleep(25);
    }
    send({ type: 'mouse', action: 'release', x: p.x + 200, y: p.y + 150, button: 0, clicks: 1, mods: 0 });
    await grab('after-color-stroke');

    // 4. Type into the "Type here" text field (status bar, bottom right)
    console.log('4) typing into text field');
    await click(local(860, 645));
    await sleep(200);
    await typeText('Hello Swing!');
    await grab('after-typing');

    // 5. Ctrl+N accelerator -> clears the canvas
    console.log('5) Ctrl+N (clear canvas via menu accelerator)');
    await click(local(490, 400)); // focus the canvas first
    await sleep(200);
    await keyCombo('KeyN', 'n', 2); // 2 = ctrl
    await grab('after-ctrl-n');

    // 6. Open the Help menu
    console.log('6) opening Help menu');
    await click(local(80, 10)); // Help menu in the menu bar
    await grab('help-menu-open', 800);

    // 7. Click About in the dropdown, then capture the dialog
    console.log('7) About dialog');
    await click(local(100, 42)); // "About" item under Help
    await grab('about-dialog', 900);

    // 8. Close the dialog with Enter, verify we're back
    console.log('8) closing dialog');
    await keyCombo('Enter', 'Enter', 0);
    await grab('dialog-closed', 800);

    console.log('');
    console.log(`DONE — received ${frameCount} frames, saved ${savedCount} to ${OUT}`);
    ws.close();
    process.exit(process.exitCode || 0);
  } catch (e) {
    console.error('TEST FAILED:', e);
    process.exit(1);
  }
};

setTimeout(() => {
  console.error('TIMEOUT: test did not finish in 60s');
  process.exit(1);
}, 60000);