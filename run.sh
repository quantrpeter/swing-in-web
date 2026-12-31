#!/usr/bin/env bash
# SwingInWeb launcher — builds if needed, ensures Xvfb, runs the server.
#
# Usage:
#   ./run.sh                          # start the bundled SwingPaint demo
#   ./run.sh com.example.MyApp arg1   # run your own Swing app from the classpath
#
# Environment overrides:
#   HTTP_PORT (8080), WS_PORT (8081), DISPLAY_NUM (:99), SCREEN (1440x900)
set -euo pipefail
cd "$(dirname "$0")"

HTTP_PORT="${HTTP_PORT:-8080}"
WS_PORT="${WS_PORT:-8081}"
DISPLAY_NUM="${DISPLAY_NUM:-:99}"
SCREEN="${SCREEN:-1440x900}"
JAR="target/swinginweb.jar"

# Build if the fat jar is missing or older than the sources.
if [ ! -f "$JAR" ] || [ -n "$(find src pom.xml -newer "$JAR" 2>/dev/null | head -1)" ]; then
  echo "[run.sh] Building (mvn package)…"
  mvn -q -DskipTests package
fi

# Start Xvfb unless the display socket already exists.
SOCKET="/tmp/.X11-unix/X${DISPLAY_NUM#:}"
XVFB_PID=""
if [ ! -S "$SOCKET" ]; then
  if ! command -v Xvfb >/dev/null 2>&1; then
    echo "[run.sh] ERROR: Xvfb not found. Install it first: sudo apt install xvfb" >&2
    exit 1
  fi
  echo "[run.sh] Starting Xvfb on $DISPLAY_NUM ($SCREEN)"
  Xvfb "$DISPLAY_NUM" -screen 0 "${SCREEN}x24" -nolisten tcp >/tmp/swinginweb-xvfb.log 2>&1 &
  XVFB_PID=$!
  for _ in $(seq 1 50); do
    [ -S "$SOCKET" ] && break
    sleep 0.1
  done
  if [ ! -S "$SOCKET" ]; then
    echo "[run.sh] ERROR: Xvfb failed to start; see /tmp/swinginweb-xvfb.log" >&2
    exit 1
  fi
fi

cleanup() {
  if [ -n "$XVFB_PID" ]; then
    kill "$XVFB_PID" 2>/dev/null || true
    wait "$XVFB_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

export DISPLAY="$DISPLAY_NUM"
echo "[run.sh] Open http://localhost:${HTTP_PORT} in your browser"

# Neutralize inherited _JAVA_OPTIONS (e.g. a scaled UI) for deterministic rendering.
exec env -u _JAVA_OPTIONS java -jar "$JAR" \
  --http-port "$HTTP_PORT" --ws-port "$WS_PORT" \
  --screen "$SCREEN" --display "$DISPLAY_NUM" "$@"