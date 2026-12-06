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
