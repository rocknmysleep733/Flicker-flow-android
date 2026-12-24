# Flicker Flow Android Companion

This native Android companion wraps the published Flicker Flow studio and adds Cync device control through OpenCync 0.8.0.

## Why this route

OpenCync 0.8.0 explicitly added Cync wall-switch and dimmer objects. Its release notes say the state layout is confirmed on the four-wire dimmer device type 48. The app lists only devices returned by OpenCync as CyncSwitch devices with the Dimming capability. It does not pretend an unsupported device is controllable.

## Build

Open this folder in Android Studio with JDK 17 and Android SDK 36. Sync Gradle, then run the app or build the debug APK using Gradle 8.13.

A GitHub Actions workflow is included at .github/workflows/build-apk.yml. If you place the contents of this folder at the root of a GitHub repository, push them, and run the workflow, it builds and uploads app-debug.apk as a downloadable workflow artifact. APK output: app/build/outputs/apk/debug/app-debug.apk.

Chaquopy 17.2 embeds Python 3.13. The build installs OpenCync 0.8.0 and uses the Chaquopy Android wheel index for aiohttp.

## First run

1. Install and open the companion.
2. Tap Connect Cync in the device panel.
3. Enter the Cync account email and password.
4. Enter the emailed verification code if Cync requests it.
5. Choose the dimmer from the supported device list.
6. Press Play to send the selected pattern to the physical switch.

The password is not persisted. It remains in process memory only.

## Important constraints

- This is a first hardware-integration prototype, not a validated production release.
- The Cync protocol is reverse-engineered and unofficial.
- OpenCync documents that only one active connection per Cync account is supported. Connecting may disconnect the official Cync app or another integration using the same account.
- A Wi-Fi-connected Cync device in the home is required.
- Pattern output is a stream of cloud brightness commands. Actual response rate and smoothness must be measured on the user's switch; this prototype limits command frequency to avoid flooding.
- The app controls the device only while the companion remains open. Background execution is not yet enabled.
- OpenCync is GPL-3.0-or-later. Distribution must comply with that license.