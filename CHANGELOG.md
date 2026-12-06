# Changelog

Every released version of UniCosystem, newest first. Install the same version on every device you
link: an older one cannot understand the newer messages.

---

## 2.2.0

### Shared links and videos actually open
Before this version a link you shared to another device only landed on its clipboard as text. Now:

- A link or video arrives with an **Open** button, on the island and in the notification, next to
  **Copy**. A video also gets **Play here** and **Play on \<device\>**.
- Anything starting with `http`, `https` or `www` counts as a link, even in the middle of a longer
  message.
- Videos open in the app they came from — YouTube, TikTok, Instagram, Twitch, Netflix, Spotify,
  Facebook, Reddit, X, Vimeo, Dailymotion — and fall back to the browser.
- Plain text is still just copied.
- Received **files** get an **Open** button too.

Two new switches in **Settings → Shared links, videos and files**:

1. **Open shared things automatically** — links, videos and files open on arrival, with no tap.
2. **Play links and videos on the device that shared them** — the sending device does the work and
   spends its own battery; this screen only shows the picture in a window. Sound plays on the sending
   device. Needs Shizuku there. It does not ask for permission again for a link that device shared in
   the last few minutes.

### App windows
**Tools → App windows** (needs Shizuku): open any app in a floating window, then **drag it off the
left or right edge** to send it to another device. That device has **15 seconds** to tap Open, or the
window comes back. The app keeps running on the phone — only its picture and your touches travel.
You can type into it, rotate it, bring it back, or close it. You can also open one of another
device's apps as a window here; it asks on that device first.

### Shortcuts, widgets, tiles and Device controls
**Tools → Shortcuts**:

- Ready-made ones: Ring each device, Send clipboard, Lock my other devices, Play / pause everywhere,
  Quiet everything.
- Your own, with as many steps as you like — ring, lock, wake, brightness, screenshot, media keys,
  volume, torch, Do Not Disturb, ringer, Wi-Fi, Bluetooth, open a link, open an app, type text, set a
  timer, send the clipboard, wait — each step aimed at this device, one other device, or all of them.
  A shortcut can repeat up to **50 times** with a gap you choose.
- Put a shortcut on **4 quick-panel tiles**, in **Device controls** (the Samsung quick panel and the
  Android power menu), on a **home-screen widget** (one shortcut, a grid of up to 8, or "My devices"
  with each device's battery and link state), or as a **home-screen icon**.

### Everything else new in 2.2
- **Alerts tab** — pick a device, see all of its notifications; reply, open, snooze or dismiss them.
- **Clipboard history** shared across devices, with "Open link here" and "Open on \<device\>".
- **Handoff** — "Continue on this device?" for what you were doing.
- **Find my device**, stronger: last known location while offline, ring, tell me when it comes back,
  lost mode and a hot/cold meter.
- **Battery of your other devices** on the island.
- **Island apps** — with Dynamic Island (`com.akira.island`) or Material Capsule
  (`com.pryshedko.mtisland`) installed and given notification access, UniCosystem hands its events to
  that app instead of drawing its own island. Choose it in Island tab → Island engine.
- **Keyboard and mouse** is one button now instead of two.
- **Pairing** by QR code or a one-time 7-character code, valid 3 minutes.
- **Bluetooth** keeps devices linked with no Wi-Fi — slower, and it warns you.
- **Sharing starts by itself** after 2 seconds for files and 3 seconds for links.

---

## 2.1.0

- **Screen control fixed.** Touching a shared screen no longer flashes black. The viewer only brings
  its window to the front when you let go of the title bar.
- **New island engine.** Content sits to the left and right of the camera, a second live activity
  splits off into a bubble you can tap, and the body can be **Black**, **Frosted glass** or **Liquid
  glass** (real blur behind the island on Android 12+ where the phone allows it, tinted glass
  otherwise). New sources: navigation, timers and stopwatches from any app, ringing alarms with their
  buttons, calls, notification buttons, flashlight (tap to turn it off), ring / vibrate / silent, and
  unlock. It hides while the notification shade is down. Original code; nothing copied from other apps.
- **Wake phrase for voice gestures, now required.** Say it, hear the chime, then the command — or say
  "hey uni scroll down" in one go. Matching is stricter: delta features, a nearest-sample limit, a
  length check, two-sample agreement and an optional "words to ignore" list. Samples recorded on an
  older version have to be recorded again.
- **Grab to share.** Share → UniCosystem, open your hand and close it to grab. On another linked
  device, show a closed hand to its camera and open it to catch. For a phone without UniCosystem,
  close your hand 3 more times then open it and the files go to Quick Share. Linked devices also
  appear in the top row of Android's own Share sheet.

---

## 2.0.0

- **Fits tablets.** Automatic layout: columns, interface scale, safe areas and a capped content width,
  so the same screens work on a phone and on a big tablet.
- **Screen sharing reworked.** A priority queue, quality that adapts to the Wi-Fi, a decoder check
  before it starts, a frame limit, proper locks, and more than one viewer at a time.
- **Any file shared**, with a transfer ring animation while it moves.
- **Capsule island engine** alongside the classic one.
- **Remote control bus with 32 features**, each with Allow / Ask me / Never per device, plus the
  Tools and Control pages that show what every device supports and why.
- **Voice-activated gestures** — run a gesture action by speaking.
- Fixes: multiple handlers per message type, stop-sharing when the viewer closes, and music and the
  camera now stop when you leave Gestures Studio.

---

## 1.0.0

The first release. Its APK is hosted on
[MediaFire](https://www.mediafire.com/file/bv8dq43reen4oz2/UniCosystem-Project.apk/file) — the
original first build, not a rebuild. See [`docs/release-notes/v1.0.0.md`](docs/release-notes/v1.0.0.md)
for the full list of what the app does — clipboard, screen sharing with touch control, file sharing, air gestures, the
always-on display, the fingerprint target and the Dynamic Island, with local end-to-end encrypted
links between devices.
