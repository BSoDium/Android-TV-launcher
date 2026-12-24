#!/usr/bin/env bash
# Checks the service on a running Android TV emulator that keeps its stock launcher: it opens the app
# once per boot and wake, Home still works, and Back cancels the countdown.
set -euo pipefail
cd "$(dirname "$0")/.."

readonly APP=fr.bsodium.tvautostart
readonly SPOTIFY=com.spotify.tv.android
readonly CAST=fr.bsodium.fakecast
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

countdown_shown() {
    [[ "$(adb shell dumpsys window windows)" == *"package=$APP "* ]]
}

wait_for_boot() {
    timeout 120 adb wait-for-device
    timeout 300 bash -c 'until [[ "$(adb shell getprop sys.boot_completed 2>/dev/null)" == 1* ]]; do sleep 2; done'
}

build_tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-36* | sort -V | head -1)
for fake in fake-spotify fake-cast; do
    "$build_tools/aapt2" link -o "$OUT/$fake.apk" -I "$platform/android.jar" \
        --manifest "scripts/$fake/AndroidManifest.xml"
    "$build_tools/apksigner" sign --ks app/debug.keystore --ks-pass pass:android "$OUT/$fake.apk"
done

wait_for_boot
if [[ "$(adb shell getprop ro.kernel.qemu; adb shell getprop ro.boot.qemu)" != *1* ]]; then
    echo "Not an emulator" >&2
    exit 1
fi

adb install -r "$OUT/fake-spotify.apk"
adb install -r "$OUT/fake-cast.apk"
adb install -r "$APK"

readonly SERVICE=$APP/$APP.AutoStartService
readonly HOME_APP=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c android.intent.category.HOME | tail -1 | cut -d/ -f1)
echo "The stock launcher is $HOME_APP"

echo "== Turn the service on"
adb shell settings put secure enabled_accessibility_services "$SERVICE"
adb shell settings put secure accessibility_enabled 1
expect_foreground "$SPOTIFY" 20

echo "== Reboot"
# Not "adb reboot": it skips the regular shutdown, which loses recent changes.
adb shell svc power reboot || true
sleep 15
wait_for_boot
expect_foreground "$SPOTIFY" 90
sleep 15
expect_foreground "$SPOTIFY" 1

echo "== Home returns to the stock launcher and stays there"
adb shell input keyevent KEYCODE_HOME
expect_foreground "$HOME_APP" 10
sleep 5
expect_foreground "$HOME_APP" 1

echo "== Waking from standby opens it again"
adb shell input keyevent KEYCODE_SLEEP
sleep 5
adb shell input keyevent KEYCODE_WAKEUP
sleep 1
adb exec-out screencap -p > "$OUT/countdown.png"
expect_foreground "$SPOTIFY" 15

echo "== Waking with it already open shows no message"
sleep 3
adb shell input keyevent KEYCODE_SLEEP
sleep 5
adb shell input keyevent KEYCODE_WAKEUP
for ((end = SECONDS + 5; SECONDS < end;)); do
    if countdown_shown; then
        echo "FAILED: the countdown showed over the open app" >&2
        adb logcat -d > "$OUT/logcat.txt"
        exit 1
    fi
done
expect_foreground "$SPOTIFY" 1

echo "== It does not cover a cast that wakes the TV, or open after it"
adb shell input keyevent KEYCODE_HOME
expect_foreground "$HOME_APP" 10
sleep 3
adb shell input keyevent KEYCODE_SLEEP
sleep 5
adb shell am start -n "$CAST/android.app.Activity"
sleep 8
expect_foreground "$CAST" 1
adb shell input keyevent KEYCODE_HOME
sleep 6
expect_foreground "$HOME_APP" 1

echo "== It does not cover a cast if the service restarts around the wake"
sleep 3
adb shell input keyevent KEYCODE_SLEEP
sleep 5
adb shell settings delete secure enabled_accessibility_services
adb shell am start -n "$CAST/android.app.Activity"
sleep 3
adb shell settings put secure enabled_accessibility_services "$SERVICE"
adb shell settings put secure accessibility_enabled 1
sleep 18
expect_foreground "$CAST" 1

echo "== Back cancels it"
# A virtual remote, because accessibility services do not get the keys from "input keyevent".
coproc REMOTE { adb shell uinput - 2>&1; }
# 100 and 101 are UI_SET_EVBIT and UI_SET_KEYBIT. The event is EV_KEY (1), KEY_BACK (158).
echo '{"id":1,"command":"register","name":"Remote","vid":6353,"pid":1,"bus":"usb","configuration":[{"type":100,"data":[1]},{"type":101,"data":[158]}]}' >&"${REMOTE[1]}"
press_back() {
    echo '{"id":1,"command":"inject","events":[1,158,1,0,0,0]}{"id":1,"command":"inject","events":[1,158,0,0,0,0]}' >&"${REMOTE[1]}"
}
sleep 3
adb shell input keyevent KEYCODE_HOME
expect_foreground "$HOME_APP" 10
for attempt in {1..12}; do
    sleep 3
    adb shell input keyevent KEYCODE_SLEEP
    sleep 5
    adb shell input keyevent KEYCODE_WAKEUP
    shown=; t0=$(date +%s%N); polls=0
    for ((end = SECONDS + 5; SECONDS < end;)); do
        polls=$((polls + 1))
        if countdown_shown; then
            echo "STAT after $((($(date +%s%N) - t0) / 1000000)) ms, $polls polls"
            shown=yes
            break
        fi
    done
    if [[ -z "$shown" ]]; then
        echo "FAILED: the countdown did not show" >&2
        adb logcat -d -b events | grep -E 'wm_|screen_toggled' | tail -40
        adb logcat -d > "$OUT/logcat.txt"
        exit 1
    fi
    echo "ok: the countdown is showing"
    press_back
    sleep 8
    expect_foreground "$HOME_APP" 1
done

echo "All checks passed"
