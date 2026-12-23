# Android TV launcher

A minimal Android TV home screen that opens an app (Spotify by default) when the TV boots or wakes from standby.

- Plain Android views in Kotlin, with no runtime libraries and no background services.
- Shows installed TV apps in a five-column grid, using their own banners.
- After a boot, or a wake to this home screen, opens the configured app once, after 2 seconds. Back cancels it.
  If the TV wakes into another app, that app stays open.
- The gear button opens the system settings, even when the stock launcher is disabled.

The app to open, the delay and whether to do it on wake are set in [`config.xml`](app/src/main/res/values/config.xml).

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```sh
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest
```

CI attaches the same APK to every run as `launcher-apk`.

Builds are signed with `app/debug.keystore`, a throwaway key kept in the repository so that any build can
update an installed one. Use a private key before distributing the app to anyone else.

## Install

On the TV, turn on developer options and network debugging, then:

```sh
adb connect <tv-ip>:5555    # or "adb pair" first, if the TV asks for a pairing code
adb install -r app/build/outputs/apk/release/app-release.apk
```

### 1. Make it the home app

```sh
adb shell cmd package set-home-activity --user 0 fr.bsodium.tvlauncher/.MainActivity
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

The second command should print `fr.bsodium.tvlauncher/.MainActivity`. Press Home on the remote and reboot the
TV. If both land on this launcher, stop here.

### 2. Disable the stock launcher, if it keeps taking over

Check first that the gear button opens the settings. Then disable the launcher your TV has:

```sh
adb shell pm list packages | grep -E 'launcherx|tvlauncher'
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx   # Google TV
adb shell pm disable-user --user 0 com.google.android.tvlauncher          # Android TV
```

Run the `resolve-activity` command again. On some Google TV builds the setup wizard
(`com.google.android.tungsten.setupwraith`) claims Home at this point. Disabling it is a last resort: it can own
the saved Wi-Fi network, which Android then forgets, and that also cuts off network debugging. On the Chromecast
with Google TV (HD), [casting reportedly stops working](https://github.com/Gathin23/cleanyourtv/pull/781) without
it too.

### Undo

```sh
adb shell pm enable com.google.android.apps.tv.launcherx   # or com.google.android.tvlauncher
adb uninstall fr.bsodium.tvlauncher
```

## Test the auto-launch without rebooting

```sh
adb shell pm clear fr.bsodium.tvlauncher
adb shell input keyevent KEYCODE_HOME
```

CI also runs `scripts/emulator-test.sh`, which reboots an Android TV emulator and checks that a stand-in for
Spotify opens once per boot and wake.
