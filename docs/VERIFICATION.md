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
