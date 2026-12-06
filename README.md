# UniCosystem

One ecosystem for all your Android devices: clipboard, screen sharing with touch control, file sharing,
air gestures, always-on display, fingerprint target and a Dynamic Island, wrapped in a minimal
Frosted / Liquid glass UI.

* Package: `com.unicosystem.app` · Android 11+ (API 30) · built for Android 14 (target 34)
* Language: Kotlin, plain Android Views (no Compose, no AndroidX UI libraries)
* Only dependency: Shizuku API (optional runtime helper)
* Everything is local: devices talk to each other over your Wi-Fi / hotspot with end-to-end encryption.
  Nothing goes to a server. The gesture camera model is bundled, no internet needed.

## Build the APK

### Option A: Android Studio (PC / Mac / Chromebook)
1. Unzip this folder.
2. Android Studio -> **Open** -> choose the `UniCosystem` folder (the one with `settings.gradle.kts`).
3. Wait for "Gradle sync" to finish (first time downloads about 1 GB).
4. **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.
5. The file is `app/build/outputs/apk/debug/app-debug.apk`. Copy it to the phones and install it.

### Option B: an Android IDE app on the phone
Open the folder as a Gradle project and run **assembleDebug**. The project uses
Gradle 8.5, Android Gradle Plugin 8.2.2, Kotlin 1.9.24, JDK 17, compileSdk 34.
Apps that cannot run AGP 8.x will not be able to build it.

### Option C: let GitHub build it for you (no Android Studio)
Create a free GitHub account, make a new repository, upload the contents of this folder
(keep the `.github` folder), open the **Actions** tab -> **Build APK** -> **Run workflow**.
After a few minutes download `UniCosystem-apk` from the run page.

## First run (2 minutes)
Open the app -> it walks you to **Setup**. Turn on, in this order:
1. Notifications, Display over other apps, Background (the first three are the essentials).
2. Accessibility (remote touch and air-gesture actions) and Notification access (Dynamic Island).
3. Optional but recommended: install **Shizuku**, start it, then tap Shizuku in Setup.
   With Shizuku you get live multi-touch remote control, silent permission setup and deep memory cleaning.

Install the app on **both** devices. Open **Devices**: they appear on the radar. Tap one, compare the
6-digit code on both screens, tap *It matches* on both. They stay paired.

## What is where
| Tab / screen | What it has |
|---|---|
| Home | Status, **Connections** and **Modules** buttons, quick actions, live RAM/CPU/battery |
| Devices | The radar, linked / nearby / paired lists, connect by IP, per-device actions |
| Display | **Always-on** (6 clock faces, GIF/picture, profiles, 3 optimisation stages) and **Fingerprint** (6 looks, 5 animations, placement, stages) |
| Island | Preview, size/position/motion, what it shows, gestures, app filter |
| Menu | Air gestures (+ Experimental Lab), Modules, Optimizer, Settings (Frosted / Liquid glass), Setup, Diagnostics |

## Honest notes
* **Not compiled by Gradle in the environment that produced it** (no Android SDK was reachable there).
  The Kotlin was type-checked against the Android 34 framework and the resources/manifest were linked with
  aapt2, and the encryption/pairing protocol was executed on a JVM with two simulated devices
  (see `docs/VERIFICATION.md`). If Gradle reports an error, send me the first red lines.
* The AOD is a software always-on screen (an activity that keeps the screen on at very low brightness).
  Android does not let apps replace the system AOD.
* The fingerprint target unlocks only when `isDeviceLocked` is false while the lock screen is still showing,
  which is the "face recognised, waiting for swipe" state. Set your face unlock to *stay on the lock screen*.
* Screen sharing runs at the resolution/fps you choose (up to 1440p and 120 fps) but the real rate depends on
  the phone's screen refresh rate and hardware encoder; quality adapts automatically to the Wi-Fi.
* iPhone is not supported (there is no iOS app). Files show up in the Android Share sheet next to Quick Share.
* The "Gestures" folder from the spec was not in the zip, so the offscreen gesture set comes from AirGesture
  Studio (fist, open palm, two-finger swipe / scroll, three-finger flick, index flick, pinch tap) and every
  gesture can be re-assigned in Menu -> Air gestures.
