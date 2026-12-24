# Android TV auto-start

Opens an app (Spotify by default) when an Android TV boots or wakes from standby. The TV keeps its own launcher.
After a wake, the app only opens over the home screen: it does not cover a cast or an app that was left open.

It is one accessibility service with no screens and no runtime libraries. Android starts such services at boot,
keeps them running, and lets them open apps from the background, which it does not allow ordinary apps to do.
The service cannot read the screen. It only listens to the remote from standby until the 2-second countdown ends,
so that Back can cancel it. It also follows which app comes to the front, so that it only acts on the home screen.

The app to open and the delay are set in [`config.xml`](app/src/main/res/values/config.xml).

## Build

Needs JDK 17+ and the Android SDK (platform 36). CI attaches the same APK to every run as `autostart-apk`.

```sh
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

Builds are signed with `app/debug.keystore`, a throwaway key kept in the repository so that any build can
update an installed one. Use a private key before distributing the app to anyone else.

## Install

On the TV, turn on developer options and network debugging, then:

```sh
adb connect <tv-ip>:5555    # or "adb pair" first, if the TV asks for a pairing code
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell settings get secure enabled_accessibility_services
```

If the last command prints `null` or nothing, turn the service on:

```sh
adb shell settings put secure enabled_accessibility_services fr.bsodium.tvautostart/fr.bsodium.tvautostart.AutoStartService
adb shell settings put secure accessibility_enabled 1
```

If it prints other services, keep them: put that value first, then a colon, then the service above.
The app opens once right away, which shows that it works.

To remove it, run `adb uninstall fr.bsodium.tvautostart`. Nothing else on the TV changes.

## Test

CI runs `scripts/emulator-test.sh` on Android TV and Google TV emulators that keep their stock launcher. It checks
boot, wake, Home, Back, and a wake by another app, as casting does.
