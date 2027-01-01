#!/usr/bin/env bash
# SwingInWeb launcher — builds if needed, ensures a display, runs the server.
#
# Usage:
#   ./run.sh                                 # start the bundled SwingPaint demo
#   ./run.sh path/to/app.jar                 # run your Swing JAR (Main-Class from the manifest)
#   ./run.sh path/to/app.jar com.example.App # JAR with an explicit main class
#   ./run.sh com.example.MyApp arg1          # run a main class already on the classpath
#   ./run.sh app.jar -- -f data.vcd          # pass dashed app arguments after --
#   ./run.sh --working-dir path/to/app app.jar
#
# Environment overrides:
#   HTTP_PORT (8080), WS_PORT (8081), DISPLAY_NUM (:99), SCREEN (1440x900)
#   WORKING_DIR — directory to run the Swing app from
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
ORIG_PWD="$PWD"
cd "$ROOT"

HTTP_PORT="${HTTP_PORT:-8080}"
WS_PORT="${WS_PORT:-8081}"
DISPLAY_NUM="${DISPLAY_NUM:-:99}"
SCREEN="${SCREEN:-1440x900}"
JAR="$ROOT/target/swinginweb.jar"
UNAME="$(uname -s)"

# Build if the fat jar is missing or older than the sources.
if [ ! -f "$JAR" ] || [ -n "$(find src pom.xml -newer "$JAR" 2>/dev/null | head -1)" ]; then
  echo "[run.sh] Building (mvn package)…"
  mvn -q -DskipTests package
fi

XVFB_PID=""
cleanup() {
  if [ -n "$XVFB_PID" ]; then
    kill "$XVFB_PID" 2>/dev/null || true
    wait "$XVFB_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

# Linux/headless: start Xvfb. macOS and Windows use the native desktop.
case "$UNAME" in
  Darwin|MINGW*|CYGWIN*|MSYS*|Windows_NT)
    unset DISPLAY || true
    echo "[run.sh] Using native desktop display"
    ;;
  *)
    SOCKET="/tmp/.X11-unix/X${DISPLAY_NUM#:}"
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
    export DISPLAY="$DISPLAY_NUM"
    ;;
esac

echo "[run.sh] Open http://localhost:${HTTP_PORT} in your browser"

# Keep the caller's working directory so relative JAR paths and app files resolve.
cd "$ORIG_PWD"

# Neutralize inherited _JAVA_OPTIONS (e.g. a scaled UI) for deterministic rendering.
JAVA_ARGS=(
  --http-port "$HTTP_PORT" --ws-port "$WS_PORT"
  --screen "$SCREEN" --display "$DISPLAY_NUM"
)
if [ -n "${WORKING_DIR:-}" ]; then
  JAVA_ARGS+=(--working-dir "$WORKING_DIR")
fi

exec env -u _JAVA_OPTIONS java -jar "$JAR" \
  "${JAVA_ARGS[@]}" "$@"
