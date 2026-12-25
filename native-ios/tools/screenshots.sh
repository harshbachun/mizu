#!/bin/bash
# Pictures of the app in the iPhone simulator, one per look: tools/screenshots.sh <Mizu.app> <folder> [simulator]
# The simulator has no motion sensor, so the app makes up a drive there (see SimulatedDrive.swift).
set -euo pipefail
app="$1"; out="$2"; phone="${3:-iPhone 17}"; id=com.mizu.ios
mkdir -p "$out"
xcrun simctl boot "$phone" 2>/dev/null || true
xcrun simctl bootstatus "$phone" -b >/dev/null
xcrun simctl install "$phone" "$app"
xcrun simctl privacy "$phone" grant location "$id"
xcrun simctl status_bar "$phone" override --time 9:41 --batteryState charged --batteryLevel 100 --cellularBars 4 --wifiBars 3

# name, dark or light, seconds to wait, then launch arguments
shot() {
  local name="$1" look="$2" wait="$3"; shift 3
  xcrun simctl terminate "$phone" "$id" 2>/dev/null || true
  xcrun simctl ui "$phone" appearance "$look"
  xcrun simctl launch "$phone" "$id" "$@" >/dev/null
  sleep "$wait"
  xcrun simctl io "$phone" screenshot --type png "$out/$name.png" >/dev/null 2>&1
  echo "$name"
}

shot 01-parked-dark dark 9 -drive parked
shot 02-parked-light light 9 -drive parked
shot 03-corner-dark dark 9 -drive corner
shot 04-corner-clear dark 9 -drive corner -clear YES
shot 05-spill-dark dark 9 -drive brake
shot 06-spill-clear-light light 9 -drive brake -clear YES
shot 07-fast-dark dark 12 -drive fast
shot 08-fast-light light 12 -drive fast
shot 09-water-panel-dark dark 9 -panel YES
shot 10-water-panel-light light 9 -panel YES -clear YES
shot 11-no-scenery-dark dark 9 -scenery NO
shot 12-no-scenery-light light 9 -scenery NO
shot 13-settings-dark dark 6 -settings YES
shot 14-settings-light light 6 -settings YES
xcrun simctl terminate "$phone" "$id" 2>/dev/null || true
