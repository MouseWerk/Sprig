#!/bin/zsh
# Puts a sync code (sprig-sync://…, first argument) into the clipboard of the
# running emulator, which has no window to paste into: types it into the deck
# search field of Sprig, selects all and cuts it out again.
A=${ADB:-/opt/homebrew/share/android-commandlinetools/platform-tools/adb}
[[ "$1" == sprig-sync://* ]] || { echo "usage: $0 'sprig-sync://v1?…'"; exit 1; }
$A shell am start -a android.intent.action.VIEW -d sprig://deck com.mousewerk.sprig >/dev/null 2>&1; sleep 2
at() { $A shell uiautomator dump /sdcard/sprig-ui.xml >/dev/null; $A exec-out cat /sdcard/sprig-ui.xml | tr '>' '\n' | grep 'class="android.widget.EditText"' | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}'; }
P=$(at); [ -n "$P" ] || { echo "no search field on the screen"; exit 1; }
$A shell input tap $P; sleep 1
$A shell "input text '$1'"; sleep 4   # a busy emulator is still typing
$A shell input keycombination 113 29; sleep 0.5   # Ctrl+A
$A shell input keycombination 113 52; sleep 0.5   # Ctrl+X
$A shell rm -f /sdcard/sprig-ui.xml
echo "In Sprig now: Settings > Sync with Another Device > Scan Code > Paste Code"
