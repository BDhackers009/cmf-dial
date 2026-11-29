#!/system/bin/sh
# Magisk / KernelSU module entry point. Started at boot as root.
#
# The daemon is the bridge between the LSPosed hook (which only writes logcat
# lines inside com.android.bluetooth) and the accessibility app:
#   logcat CMFRotate / CMFMediaKey -> focus (dumpsys) -> am broadcast -> app
# It also publishes cmf.scroll.focus, which gates the system-server volume block.

MODDIR=${0%/*}
LOG=/data/adb/cmf_media.log

case "$(uname -m)" in
  aarch64)          ABI=arm64 ;;
  armv7l|armv8l)    ABI=arm ;;
  *)                exit 0 ;;
esac

BIN_DIR="$MODDIR/bin/$ABI"
BIN="$BIN_DIR/cmf_media_daemon"
[ -x "$BIN" ] || exit 0

export LD_LIBRARY_PATH="$BIN_DIR"

# Keep the log bounded across restarts.
if [ -f "$LOG" ] && [ "$(stat -c %s "$LOG")" -gt 1048576 ]; then
  mv "$LOG" "$LOG.1"
fi

(
  while true; do
    "$BIN" >> "$LOG" 2>&1
    # Fail closed while the daemon is down.
    /system/bin/setprop cmf.scroll.enabled 0
    sleep 5
  done
) &
