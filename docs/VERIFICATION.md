# v2.2.0 additions

- `./gradlew testDebugUnitTest assembleDebug lintDebug` passes. 12 unit tests: the 6 voice tests, 3
  pairing-code tests and 3 new link tests (links in shared text incl. "www." and bare
  "site.com/path", plain text and "e.g." not taken for links, video vs plain link for YouTube /
  TikTok / reels / .mp4, YouTube Music not a video). Lint: no new errors (the same 4
  MissingPermission entries as 2.1). Lint found two problems in new code that were fixed before
  release: a call that exists only on Android 13+ (would have crashed shortcuts on Android 11/12) and
  the old tile "open app" call.
- The built APK's manifest was checked: version 2.2.0 (22), the 4 quick-panel tiles, Device controls
  service, 3 widgets, the widget setup screen, shortcut runner, shared-link buttons, app window
  pick-up and typing screens.
- Not tested on a phone from here: virtual displays through Shizuku (app windows), video streaming of
  a window and touch on it, the 15-second pick-up, Device controls on Samsung's quick panel, widgets on
  a specific launcher, opening a video "in the same app" (depends on which apps are installed), and the
  external island apps (inspected only; they were not run).

# v2.1.0 additions

- `./gradlew testDebugUnitTest assembleDebug lintDebug` passes. 6 unit tests (voice features with
  deltas, stricter acceptance, "words to ignore", length check, clear-winner rule, wake phrase
  splitting). Lint: no new errors (the 4 MissingPermission entries are the older, permission-checked
  call answer / end paths).
- The built APK's manifest was checked for the share-target shortcuts file, the catch screen, the
  Share sheet filters and version 2.1.0 (21).
- Not tested on a phone from here: the glass blur window, the split bubble, notification shade
  detection (System UI window titles differ between makers), Quick Share launching (Samsung and
  Google package names are looked up at run time), catching through the camera, and the wake phrase
  with real voices.

# What was verified, and how (v2.0.0)

| Area | Method | Result |
|---|---|---|
| Whole app | `./gradlew assembleDebug` (Gradle 8.5, AGP 8.2.2, Kotlin 1.9.24, SDK 34) | builds, APK produced |
| Android 11 safety | Android Lint `NewApi` check; API 31/33-only calls (TelephonyCallback, exact alarms, AGSL shader) now guarded | 0 NewApi errors |
| Voice matcher | JVM unit tests (`app/src/test`): MFCC + DTW on synthetic words, sample calibration, phrase scoring | 3/3 pass (same word ≈3.3–3.9, different word ≈19.7, threshold ≈5.6) |
| Edited web pages (share gesture, Studio) | every inline script parsed with Node (`node --check`) | no syntax errors |
| v1 protocol (unchanged) | real `PeerLink` / `Crypto` on a JVM with two simulated devices (see `jvm-protocol-test`) | 20/20 pass in v1 |

Not verifiable without real devices: on-screen rendering, the transfer ring and island animations,
Shizuku, MediaProjection screen sharing between two phones, camera / microphone / speech recogniser
behaviour, location, background-start rules of a specific phone maker.
