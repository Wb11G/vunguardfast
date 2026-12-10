#!/bin/sh
set -eu

awk -v target="${SCRCPY_TARGET:?set private ADB endpoint}" 'BEGIN {
    if (target !~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+:[0-9]+$/) exit 1
    split(target, a, /[.:]/)
    for (i = 1; i <= 4; i++) if (a[i] > 255) exit 1
    if (a[5] < 1 || a[5] > 65535) exit 1
    if (a[1] == 10 || (a[1] == 192 && a[2] == 168) ||
        (a[1] == 172 && a[2] >= 16 && a[2] <= 31)) exit 0
    exit 1
}' || { echo "Use a private ADB endpoint in IPv4:port format" >&2; exit 1; }

umask 077
mkdir -p "$HOME/.android"
cp /run/vendguard/adbkey "$HOME/.android/adbkey"
export ADB=/usr/bin/adb
export SDL_VIDEODRIVER=x11
export SDL_AUDIODRIVER=dummy
export DISPLAY=:91

cleanup() {
    for pid in "${scrcpy_pid:-}" "${web_pid:-}" "${vnc_pid:-}" "${display_pid:-}"; do
        if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || true; fi
    done
    timeout 3s "$ADB" disconnect "$SCRCPY_TARGET" >/dev/null 2>&1 || true
}
trap cleanup EXIT
trap 'exit 0' HUP INT TERM

timeout 10s "$ADB" connect "$SCRCPY_TARGET"
state="$(timeout 5s "$ADB" -s "$SCRCPY_TARGET" get-state)"
if [ "$state" != device ]; then
    echo "Android must already authorize the mounted ADB key" >&2
    exit 1
fi
actual_serial="$(timeout 5s "$ADB" -s "$SCRCPY_TARGET" shell getprop ro.serialno | tr -d '\r\n')"
if [ -z "$actual_serial" ] || [ "$actual_serial" != "${SCRCPY_DEVICE_SERIAL:?set Android firmware serial}" ]; then
    echo "Android serial did not match the pilot device" >&2
    exit 1
fi

Xvfb "$DISPLAY" -screen 0 600x960x24 -nolisten tcp -noreset &
display_pid=$!
for attempt in 1 2 3 4 5; do
    if xdpyinfo -display "$DISPLAY" >/dev/null 2>&1; then break; fi
    sleep 1
done
xdpyinfo -display "$DISPLAY" >/dev/null
x11vnc -display "$DISPLAY" -localhost -nopw -rfbport 5900 -once -timeout 45 -noshm -noclipboard -nosel &
vnc_pid=$!
dashboard_mode="${1:-}"
set -- /opt/scrcpy/scrcpy --serial "$SCRCPY_TARGET" --fullscreen \
    --window-title="VendGuard Scrcpy" --render-driver=software --max-size=1100 \
    --max-fps=20 --no-audio --no-clipboard-autosync
if [ "$dashboard_mode" != "--dashboard" ]; then
    set -- timeout 610s "$@" --time-limit=600
fi
"$@" &
scrcpy_pid=$!
# Xvfb has no window manager, so give the scrcpy window keyboard focus once it is visible.
for attempt in 1 2 3 4 5 6 7 8; do
    window="$(xwininfo -root -tree | awk '/"VendGuard Scrcpy"/ { print $1; exit }')"
    if [ -n "$window" ] && xwininfo -id "$window" | grep -q 'Map State: IsViewable'; then
        python3 - "$window" <<'PY'
import ctypes
import sys

x11 = ctypes.CDLL("libX11.so.6")
x11.XOpenDisplay.argtypes = [ctypes.c_char_p]
x11.XOpenDisplay.restype = ctypes.c_void_p
x11.XSetInputFocus.argtypes = [ctypes.c_void_p, ctypes.c_ulong, ctypes.c_int, ctypes.c_ulong]
x11.XCloseDisplay.argtypes = [ctypes.c_void_p]
display = x11.XOpenDisplay(None)
if display is None:
    sys.exit("Xvfb display unavailable")
x11.XSetInputFocus(display, int(sys.argv[1], 16), 1, 0)
x11.XCloseDisplay(display)
PY
        break
    fi
    if ! kill -0 "$scrcpy_pid" 2>/dev/null; then exit 1; fi
    sleep 1
done

websockify --web /usr/share/novnc 6080 127.0.0.1:5900 &
web_pid=$!

while kill -0 "$scrcpy_pid" 2>/dev/null && kill -0 "$vnc_pid" 2>/dev/null && kill -0 "$web_pid" 2>/dev/null; do
    sleep 1
done
