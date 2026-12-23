#!/usr/bin/env bash
# Checks the launcher on a running Android TV emulator: it survives a reboot as the home app, opens
# the auto-launch app once per boot or wake, and does not when Home is pressed or its process was killed.
# Changes the device's home app, so do not run it against a real TV.
set -euo pipefail
cd "$(dirname "$0")/.."

readonly LAUNCHER=fr.bsodium.tvlauncher
readonly SPOTIFY=com.spotify.tv.android
readonly APK=app/build/outputs/apk/release/app-release.apk
readonly OUT=build/emulator-test
mkdir -p "$OUT"

foreground() {
    adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|ResumedActivity:' || true
}

# expect_foreground <package> <seconds>
expect_foreground() {
    for ((i = 0; i < $2; i++)); do
        if [[ "$(foreground)" == *"$1/"* ]]; then
            echo "ok: $1 is in the foreground"
            return
        fi
        sleep 1
    done
    echo "FAILED: expected $1, got: $(foreground)" >&2
    adb exec-out screencap -p > "$OUT/failure.png"
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null && adb exec-out cat /sdcard/ui.xml |
        grep -oE '<node [^>]*focused="true"[^>]*>' >&2 || true
    adb logcat -d > "$OUT/logcat.txt"
    exit 1
}

wait_for_boot() {
    timeout 120 adb wait-for-device
    timeout 300 bash -c 'until [[ "$(adb shell getprop sys.boot_completed 2>/dev/null)" == 1* ]]; do sleep 2; done'
}

build_tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-36* | sort -V | head -1)
"$build_tools/aapt2" link -o "$OUT/fake-spotify.apk" -I "$platform/android.jar" \
    --manifest scripts/fake-spotify/AndroidManifest.xml
"$build_tools/apksigner" sign --ks app/debug.keystore --ks-pass pass:android "$OUT/fake-spotify.apk"

wait_for_boot
if [[ "$(adb shell getprop ro.kernel.qemu; adb shell getprop ro.boot.qemu)" != *1* ]]; then
    echo "Not an emulator" >&2
    exit 1
fi

adb install -r "$OUT/fake-spotify.apk"
adb install -r "$APK"

echo "== Take over Home"
home_activity() {
    adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1
}
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell cmd package set-home-activity --user 0 "$LAUNCHER/.MainActivity"
for stock in com.google.android.tvlauncher com.google.android.apps.tv.launcherx; do
    if [[ -n "$(adb shell pm list packages "$stock")" ]]; then adb shell pm disable-user --user 0 "$stock"; fi
done
echo "Home is $(home_activity)"

echo "== Reboot"
# Not "adb reboot": it skips the regular shutdown, which loses recently disabled packages.
adb shell svc power reboot || true
sleep 15
wait_for_boot
echo "Disabled: $(adb shell pm list packages -d | tr '\n' ' ')"
echo "Home is $(home_activity)"
expect_foreground "$SPOTIFY" 90

echo "== Home returns to the launcher and stays there"
adb shell input keyevent KEYCODE_HOME
expect_foreground "$LAUNCHER" 10
sleep 5
expect_foreground "$LAUNCHER" 1
adb exec-out screencap -p > "$OUT/home.png"

echo "== So does Home after the launcher's process was killed"
adb shell am start -W -n "$SPOTIFY/android.app.Activity"
expect_foreground "$SPOTIFY" 10
adb shell am force-stop "$LAUNCHER"
adb shell input keyevent KEYCODE_HOME
expect_foreground "$LAUNCHER" 10
sleep 5
expect_foreground "$LAUNCHER" 1

echo "== Waking from standby opens it again"
adb shell input keyevent KEYCODE_SLEEP
sleep 5
expect_foreground "$LAUNCHER" 1
adb shell input keyevent KEYCODE_WAKEUP
expect_foreground "$SPOTIFY" 15
adb shell input keyevent KEYCODE_HOME
expect_foreground "$LAUNCHER" 10

echo "== The settings button works"
sleep 3 # Until the transition ends, keys go to the previous window.
adb shell input keyevent KEYCODE_DPAD_UP
adb shell input keyevent KEYCODE_DPAD_CENTER
expect_foreground com.android.tv.settings 10

echo "All checks passed"
