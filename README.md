# UniCosystem

**One ecosystem for all your Android devices.**

After an 8-month project, I present to you UniCosystem — an app that unifies all your devices,
whether a phone or a tablet or maybe a laptop (as long as it is not an Apple device). It links them
together and makes them feel like one big ecosystem.

Copy on your phone and paste on your tablet. Watch your tablet's screen on your phone and tap it from
there. Throw a file across the room with your hand. Open a link on whichever device has the battery to
spare. Drag an app off the edge of one screen and catch it on another.

**Everything stays in your home.** Your devices talk straight to each other over your own Wi-Fi or
hotspot, end-to-end encrypted. There is no account, no server, no cloud, and nothing to pay for.

<br>

## Download

Install the **same version on every device** you want to link — an older one can't understand the
newer messages. **Start with 2.3.0** unless you have a reason not to.

| Version | What it adds | Download |
|---|---|---|
| **2.3.0** | Battery modes, app lock, Always accept, grab sends what's playing, exact Handoff, smart widget, white transfers | [Download](https://www.mediafire.com/file/we9sijhl8fexldk/UniCosystem-2.3.0.apk/file) · [notes](docs/release-notes/v2.3.0.md) |
| 2.2.0 | Shared links open, app windows you can throw to another device, shortcuts / widgets / tiles | [Download](https://www.mediafire.com/file/kb4djrhg18ikgfa/UniCosystem-2.2.0.apk/file) · [notes](docs/release-notes/v2.2.0.md) |
| 2.1.0 | New island engine, wake phrase for voice, grab-to-share | [Download](https://www.mediafire.com/file/swi8hzp6x602uh5/UniCosystem-2.1.0.apk/file) · [notes](docs/release-notes/v2.1.0.md) |
| 2.0.0 | Tablet layout, remote control of 32 things, voice gestures | [Download](https://www.mediafire.com/file/6iuka0zhwn5obqy/UniCosystem-2.0.0.apk/file) · [notes](docs/release-notes/v2.0.0.md) |
| 1.0.0 | The first release — the whole feature list is written out in its notes | [Download](https://www.mediafire.com/file/vhfmuh6w5wld1d8/UniCosystem-Project.apk/file) · [notes](docs/release-notes/v1.0.0.md) |

Every APK is hosted on MediaFire (on its page, tap the green **Download** button). Each version's
notes say what changed in it; the 1.0.0 notes list **every** feature the app started with, and the
later ones list only what they added.

Short version of each change is in [`CHANGELOG.md`](CHANGELOG.md), and the full notes for every
version are in [`docs/release-notes/`](docs/release-notes).

<br>

## What it can do

### Linking your devices
- A **radar** screen shows every device on your Wi-Fi or hotspot, sorted into *Linked*, *Nearby* and *Paired*.
- **Pair once** with a QR code or a one-time 7-character code that expires in 3 minutes, and they stay paired.
- They **re-link by themselves** whenever they see each other, and start with the phone after a restart.
- No Wi-Fi? **Bluetooth** keeps them linked instead — slower, and the app says so.
- Or type an **IP address** by hand.
- Encrypted end to end: ECDH on P-256, AES-256-GCM, each device holding the other's key. Nothing leaves your network.

### Clipboard
- **Send what you copied** to one device or all of them.
- Or let it go **automatically**, every time you copy.
- **Clipboard history** across all your devices, with an *Open link here* / *Open on \<device\>* button on anything that is a link.

### Screens
- **View another device's screen** in a floating window and **touch it from there** — real multi-touch when Shizuku is running.
- Quality adapts to your Wi-Fi by itself; you can also set resolution, frame rate and bitrate, and keep capturing in the background.
- More than one device can watch at once, and you decide whether watchers are allowed to touch.

### Files
- Send **any file** to a linked device, with a ring animation while it travels.
- Your devices sit in the **top row of Android's own Share sheet**, next to Quick Share.
- **Browse the other device's files** from here — thumbnails, open, pull a copy over.
- **Grab to share:** open your hand and close it to grab the file, then open your hand at another
  device's camera to catch it. For a phone without UniCosystem it falls back to Quick Share.
- Sharing starts on its own after 2 seconds for files, 3 for links.

### Shared links and videos
- A shared link arrives with an **Open** button — not just as text on the clipboard.
- Videos open **in the app they came from**: YouTube, TikTok, Instagram, Twitch, Netflix, Spotify, Facebook, Reddit, X, Vimeo, Dailymotion.
- Plain text is just copied, which is all it should be.
- Switch on **Open shared things automatically** and links, videos and files open the moment they land.
- Switch on **Play on the device that shared it** and that device does the work on its own battery, while this screen only shows the picture.

### App windows
- Open **any app in a floating window** (needs Shizuku).
- **Drag it off the left or right edge** and it flies to another device, which gets **15 seconds** to catch it.
- The app keeps running on the original phone — only its picture and your touches travel. Type into it, rotate it, send it back.
- You can also reach over and open **one of another device's apps** as a window here. It asks there first.

### Controlling your other devices
Pick a device and you get: **find it** (ring + last location), view its screen, its files, its camera,
a screenshot, lock, wake, **keyboard and mouse**, open a link on it, launch an app, intercom, set a
timer, a status report, media keys and quick toggles.

Each of the 32 remote features has its own **Allow / Ask me / Never** setting on the device being
controlled, and a label saying *Supported / Limited / Experimental / Unavailable* with the reason and
a button to fix it.

### Find my device
Ring it, see where it was last seen even while it is offline, get told when it comes back, turn on
lost mode, or follow a hot/cold meter to it.

### Shortcuts, widgets and tiles
- Ready-made ones: ring each device, send clipboard, lock my other devices, play/pause everywhere, quiet everything.
- Or **build your own** out of as many steps as you like — ring, lock, wake, brightness, screenshot,
  media keys, volume, torch, Do Not Disturb, ringer, Wi-Fi, Bluetooth, open a link, open an app, type
  text, set a timer, send the clipboard, wait — each step pointed at this device, one other, or all of them.
- A shortcut can **repeat up to 50 times** with whatever gap you choose.
- Put it on a **quick-panel tile**, in **Device controls**, on a **home-screen widget** (one, a grid of
  up to 8, or *My devices* showing everyone's battery) or as a **home-screen icon**.

### The island
- A capsule at the top of the screen that grows into live cards, in **Black**, **Frosted glass** or **Liquid glass**.
- It shows music and video controls, message peeks, calls you can answer and hang up, navigation,
  timers and stopwatches from any app, ringing alarms with their buttons, the torch, ring/vibrate/silent,
  charging, Bluetooth, headphones, and your **other devices' battery**.
- Choose which apps may appear, how big it is, where it sits, how it moves, and what long-press, swipe-up and tap do.
- Already using **Dynamic Island** or **Material Capsule**? UniCosystem hands its events to that app instead of drawing its own.

### Notifications from everywhere
The **Alerts** tab lists your devices; tap one and you see all of its notifications. Reply, open,
snooze or dismiss them from where you are sitting.

### Handoff
"Continue on this device?" — pick up what you were doing on the screen you just walked over to.

### Air gestures
- Control the phone with your hand in front of the camera: closed fist, open palm, index flick forward
  and back, two-finger moves up / down / left / right, pinch tap.
- Any gesture can run: home, back, notification shade, quick settings, lock, play/pause, next or
  previous track, answer or end a call, page forward or back, flash the island.
- **Offscreen mode** keeps watching in the background, with *open palm to arm* so it never fires by accident.
- Speed modes: fastest, balanced, battery saver. Plus an **Experimental Lab** to try the raw tracking.
- The hand model is **bundled in the app** — it runs on the phone, needs no internet, and no camera frame ever leaves it.

### Voice gestures
Say your **wake phrase**, hear the chime, then the command — or say it all in one breath. It uses the
phone's own speech recogniser, or voice samples you record yourself. Nothing is sent anywhere, and it
pauses while the screen is off.

### Lock screen and always-on
- A software **always-on display**: 6 clock faces (analog, dot matrix, neon, orbit, stacked, thin), or
  your own GIF or picture, with seconds, date and battery, and three battery-saving stages.
- A **fingerprint target** that appears over the lock screen after your face scan — 6 looks, 5
  animations, placed wherever your sensor is, with breathing, haptics and opacity to taste.

### Keeping the phone healthy
**Quick clean** for background apps, **deep clean** for app caches with Shizuku, a list of the
heaviest apps, and a live RAM / CPU / battery / thermal readout on the home screen.

### The look
Frosted glass or liquid glass, your accent colour, an animated aurora background, springy
transitions, an interface-size slider, and custom or GIF icons. It lays itself out for a phone or a
big tablet on its own.

<br>

## Install
1. Download the APK from the [Download](#download) table above onto each phone or tablet and tap it.
2. If Android asks, allow *Install unknown apps* for your file manager, then tap **Install**.
3. If an older UniCosystem is already on there and it says "App not installed", uninstall that one first.

> The APKs are **debug-signed**, so Android will warn you about an unknown developer. That is normal
> for an app that isn't on the Play Store. You can also build it yourself — see below.

## First run
Open the app and it takes you to **Setup**. Turn on, in this order:

1. **Notifications**, **Display over other apps**, **Background** — the three essentials.
2. **Accessibility** (touch control, voice gestures, island above the status bar) and **Notification access** (the island, the Alerts tab).
3. Optional: install **Shizuku** and start it, for live multi-touch, Wi-Fi/Bluetooth toggles, app
   windows and deeper cleaning. Shizuku is **not root**, and Android still asks you for some
   permissions yourself.

Install it on **both** devices. On one, open **Devices → Pair**: it shows a QR code and a
7-character code good for 3 minutes. Scan or type it on the other, and they're linked for good.

## Where everything lives
| Tab | What's in it |
|---|---|
| **Home** | Send clipboard, view a screen, send files, control or find a device, Gestures Studio, and a live RAM / battery / thermal pulse |
| **Devices** | The radar, your linked / nearby / paired devices, pair by QR or code, connect by IP |
| **Alerts** | Every device's notifications — reply, open, snooze, dismiss |
| **Control** | Pick a device and do things to it: find, screen, files, camera, screenshot, lock, wake, keyboard and mouse, open a link, apps, intercom, timer, report, media keys, toggles |
| **Tools** | All 32 features, what each device supports and why, and Allow / Ask me / Never for each |
| **Island** | The capsule: engine, shape, outline, colours, what it shows, gestures, shortcut apps |
| **Menu** | Display and lock screen, voice gestures, air gestures, modules, optimizer, settings, setup, diagnostics |

## Build it yourself
**Android Studio** — open this folder, then *Build → Build Bundle(s) / APK(s) → Build APK(s)*. The
file lands in `app/build/outputs/apk/debug/app-debug.apk`.

**Command line** — `./gradlew assembleDebug`.
Tests: `./gradlew testDebugUnitTest`. Code check: `./gradlew lintDebug`.

**No computer at all** — open the **Actions** tab here, pick **Build APK**, hit *Run workflow*, and
download the `UniCosystem-apk` artifact when it finishes.

Built with Gradle 8.5, Android Gradle Plugin 8.2.2, Kotlin 1.9.24, JDK 17, compileSdk 34,
minSdk 30 (Android 11). Kotlin and plain Android Views — no Compose, no AndroidX UI libraries. The
only dependency is the Shizuku API.

<br>

## Honest notes
These are the things it genuinely can't do, so nobody is surprised later.

* **Frame rate isn't a promise.** Screen sharing adapts to your Wi-Fi, and what you actually get
  depends on both devices' hardware encoder and screen. There is no guaranteed 1080p at 60–120 fps.
  *Settings → Compatibility mode* helps older chips.
* **Remote features only work between devices you paired.** "Ask me" pops Allow / Deny on the device
  being controlled, and an allowed request stays allowed for 10 minutes.
* **Wi-Fi and Bluetooth can only be toggled remotely with Shizuku** running on that device. That's an
  Android rule, not a missing feature.
* **Shizuku is not root**, and it can't silently grant every permission. Android will still ask you
  for some of them.
* **App windows** and *play on the device that shared it* need Shizuku on the device the app runs on.
  Only the picture travels, so the **sound plays on that device**. Some apps refuse to run on a second
  display or show black — protected video such as some Netflix content.
* **The always-on display is a software one** — an activity holding the screen on at low brightness.
  Android does not let an app replace the real system AOD.
* **The fingerprint target** only unlocks in the "face recognised, waiting for a swipe" state, so set
  your face unlock to *stay on the lock screen*.
* **Island apps** (Dynamic Island, Material Capsule) have no API for other apps, so UniCosystem posts
  its events as quiet notifications for them to pick up. Their notification access has to be on.
* **Tiles and Device controls** depend on your launcher and quick panel. Where a phone won't let the
  app add them, add them from the quick panel's edit screen or the widget list.
* **Voice and air gestures** run on the device. Audio and camera frames are never uploaded anywhere.
* **No iPhone or iPad.** There is no iOS app, and iOS doesn't allow this kind of linking.

<br>

## Third-party code
* **[Shizuku API](https://github.com/RikkaApps/Shizuku-API)** — Apache 2.0. The optional helper behind
  fast touch control, system toggles and app windows. Not root.
* **[MediaPipe Tasks Vision](https://github.com/google-ai-edge/mediapipe)** — Apache 2.0. The runtime
  (`com.google.mediapipe:tasks-vision`) and the bundled hand model `app/src/main/assets/hand_landmarker.task`
  under the HandSight engine (`com.handsight.engine`), used for air gestures. It runs entirely on the
  device.

Everything else is original code written for this project.

## Licence
[Apache License 2.0](LICENSE).
