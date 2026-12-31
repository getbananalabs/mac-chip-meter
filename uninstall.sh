#!/bin/sh
# Removes the agent from login items and the app from the connected phone.
set -eu
LABEL=com.bananalabs.macchipmeter
launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
rm -f "$HOME/Library/LaunchAgents/$LABEL.plist" "$HOME/Library/Logs/mac-chip-meter.log"
if adb get-state >/dev/null 2>&1; then
    adb uninstall com.bananalabs.macchipmeter || true
    adb reverse --remove tcp:8765 2>/dev/null || true
else
    echo "No phone connected; remove the app on the phone itself."
fi
echo "Mac Chip Meter was removed. This folder was left in place."
