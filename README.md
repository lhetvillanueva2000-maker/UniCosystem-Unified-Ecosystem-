# UniCosystem 2.1

One ecosystem for all your Android devices: clipboard, screen sharing with touch control, any-file
sharing with a hand gesture, remote control of your other devices, a capsule island, voice-activated
gestures and more, in a Frosted / Liquid glass UI that fits phones and tablets.

* Package: `com.unicosystem.app` · Android 11+ (API 30) · built for Android 14 (target 34)
* Kotlin, plain Android Views. Only dependency: Shizuku API (optional helper, **not root**)
* Everything is local: devices talk over your Wi-Fi / hotspot with end-to-end encryption
  (ECDH P-256, AES-256-GCM, 6-digit code check). Nothing goes to a server.

## New in 2.1

- **Screen control fixed.** Touching a shared screen no longer flashes black; the viewer only
  moves its window to the front when you let go of the title bar.
- **New island engine.** Content sits left and right of the camera, a second live activity splits
  off into a bubble (tap it to open it), and the body can be **Black**, **Frosted glass** or
  **Liquid glass** (real blur behind the island on Android 12+ when the phone allows it; tinted
  glass otherwise). New sources: navigation, timers and stopwatches from any app, ringing alarms
  with their buttons, calls from calling apps, notification buttons, flashlight (tap to turn off),
  ring / vibrate / silent, unlock. It hides while the notification shade is down (needs the
  accessibility service). This is original code; nothing was copied from other apps.
- **Wake phrase for voice gestures (required).** Say it, hear the chime, then the command (or
  "hey uni scroll down" in one go with the speech recogniser). Matching is stricter: delta features,
  a nearest-sample limit, a length check, two-sample agreement and optional "words to ignore".
  Old samples must be recorded again.
- **Grab to share.** Share → UniCosystem, open your hand and close it to grab. On another linked
  device show a closed hand to its camera and open it to catch. For a phone without UniCosystem,
  close your hand 3 more times, then open it: the files go to Quick Share (set to Everyone on that
  phone). Linked devices also appear in the top row of Android's Share sheet.

## Install (on the phone)
1. Copy `UniCosystem-2.0.0.apk` to each phone / tablet and tap it.
2. If Android asks, allow "Install unknown apps" for your file manager, then tap **Install**.
3. If you had version 1 installed and it says "App not installed", uninstall v1 first
   (each build machine signs debug APKs with its own key).

## First run
Open the app → **Setup**. Turn on Notifications, Display over other apps and Background first.
Then Accessibility (touch control, voice gestures, island above the status bar) and Notification access.
Shizuku is optional: faster touch control, Wi-Fi / Bluetooth toggles, deeper cleaning. It is not root,
and Android still asks you for some permissions yourself.

Install on **both** devices, open **Devices**, tap the other one, check the 6-digit code matches on both.

## Tabs
| Tab | What it has |
|---|---|
| Home | Quick tiles: send clipboard, view a screen, send files, control / find a device, Gestures Studio |
| Devices | Radar, linked / nearby / paired devices, connect by IP |
| Control | Pick a linked device: find (ring + location), view screen, files, camera, screenshot, lock, wake, keyboard, touchpad, open link, apps, intercom, timer, report, media keys, quick toggles |
| Tools | All 32 features with a label per device: **Supported / Limited / Experimental / Unavailable**, why, a fix button, and Allow / Ask me / Never for what other devices may do here |
| Island | Capsule engine (or Classic), camera cover shape / outline / colours, timers, progress, sliders, shortcut apps, gestures |
| Menu | Display & lock screen, voice gestures, air gestures, modules, optimizer, settings (incl. Interface size and custom / GIF icons), setup, diagnostics |

## Building it yourself (optional)
Android Studio → Open this folder → Build → Build APK(s). Or upload the folder to a GitHub repository
and run **Actions → Build APK**. Gradle 8.5, AGP 8.2.2, Kotlin 1.9.24, JDK 17.

## Honest notes
* Screen sharing adapts quality to your Wi-Fi; the frame rate you get depends on both phones' hardware,
  so there is no fixed promise of 1080p at 60–120 fps. Settings → Compatibility mode helps older encoders.
* Remote features only work between devices you paired. "Ask me" shows Allow / Deny on the device being
  controlled; an allowed request stays allowed for 10 minutes.
* Wi-Fi and Bluetooth can only be switched remotely with Shizuku running on that device (Android rule).
* Voice gestures use the phone's speech recogniser (on-device when the phone has one) or your own recorded
  samples. "Keep listening" uses only your samples, never sends audio anywhere, and pauses when the screen is off.
* The AOD is a software always-on screen; Android does not let apps replace the system AOD.
