#!/bin/sh
# Builds the agent and the phone app, installs both and starts the agent at login.
# Safe to run again after an update. Options:
#   --home   make the panel the home screen of the phone
#   --sound  play Banana Labs Connected when the cable is connected
set -eu
cd "$(dirname "$0")"
ROOT=$(pwd)
LABEL=com.bananalabs.macchipmeter
APP=com.bananalabs.macchipmeter
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
LOG="$HOME/Library/Logs/mac-chip-meter.log"

fail() {
    echo "$1" >&2
    exit 1
}

for option in "$@"; do
    case $option in --home | --sound) ;; *) fail "Unknown option: $option" ;; esac
done
[ "$(uname)" = Darwin ] || fail "Mac Chip Meter only runs on macOS."
NODE=$(command -v node) || fail "Node.js not found. Install it, for example: brew install node"
ADB=$(command -v adb) || fail "adb not found. Install it, for example: brew install android-platform-tools"
xcrun --find clang >/dev/null 2>&1 || fail "Compiler not found. Run: xcode-select --install"
"$ADB" get-state >/dev/null 2>&1 || fail "No phone found. Connect one phone with USB debugging on and accept the prompt on its screen."

[ -f config.json ] || cp config.example.json config.json

echo "Building the sensor reader"
xcrun clang -O2 -o agent/sensors agent/sensors.c -framework IOKit -framework CoreFoundation -framework CoreGraphics -lIOReport

echo "Building the phone app"
sh android/build.sh

echo "Installing on the phone"
"$ADB" install -r android/out/mac-chip-meter.apk
# Lets the panel hide the question about the USB mode that some phones show after each connection.
"$ADB" shell appops set "$APP" SYSTEM_ALERT_WINDOW allow || true
for option in "$@"; do
    case $option in
        --home) "$ADB" shell cmd package set-home-activity "$APP/.MainActivity" ;;
        --sound)
            "$ADB" push sound/banana-labs-connected.m4a "/sdcard/Android/data/$APP/files/connected.m4a"
            # Otherwise the charging sound of Android plays over it.
            "$ADB" shell settings put global charging_sounds_enabled 0
            ;;
    esac
done

echo "Starting the agent"
mkdir -p "$(dirname "$PLIST")"
cat > "$PLIST" <<PLIST_END
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key><string>$LABEL</string>
    <key>ProgramArguments</key>
    <array><string>$NODE</string><string>$ROOT/agent/server.js</string></array>
    <key>EnvironmentVariables</key>
    <dict><key>ADB</key><string>$ADB</string></dict>
    <key>RunAtLoad</key><true/>
    <key>KeepAlive</key><true/>
    <key>AbandonProcessGroup</key><true/>
    <key>StandardOutPath</key><string>$LOG</string>
    <key>StandardErrorPath</key><string>$LOG</string>
</dict>
</plist>
PLIST_END
plutil -lint -s "$PLIST"
launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
# launchd needs a moment to let go of the previous instance.
attempt=0
until launchctl bootstrap "gui/$(id -u)" "$PLIST" 2>/dev/null; do
    attempt=$((attempt + 1))
    [ "$attempt" -lt 10 ] || fail "The agent could not be started. See $LOG"
    sleep 1
done

"$ADB" shell am start -n "$APP/.MainActivity" >/dev/null
echo "Done. Edit $ROOT/config.json to choose what the panel shows."
