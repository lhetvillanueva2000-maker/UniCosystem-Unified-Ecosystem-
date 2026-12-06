# What was verified, and how

| Area | Method | Result |
|---|---|---|
| Kotlin sources (about 10,800 lines) | kotlinc 2.0.20 in Kotlin 1.9 language mode against the real Android 34 `android.jar` + generated `R.java` | compiles with 0 errors |
| Manifest + all resources + adaptive icon + themes | `aapt2 compile` / `aapt2 link` against API 34 | links cleanly |
| Liquid-glass AGSL shader | compiled with Skia's runtime-effect compiler | OK |
| Encryption + pairing protocol | Real `PeerLink` / `Crypto` code run on a JVM with two simulated devices: first-time pairing with matching 6-digit code, reconnect by secret, one side forgets, user declines, 3 MB message, tamper and replay rejection | 20/20 pass |
| Gesture engine (offline copy of AirGesture Studio) | Headless Chromium + fake camera fed with the two "Sharing Gestures" photos, rotated and unrotated, normal and low-power mode | open hand -> OPEN_PALM, fist -> FIST, open then close -> OPEN then CLOSED |
| Share-sheet gesture page | same harness | OPEN then CLOSED events fire; a fist without an open hand first does nothing |

Not verifiable without a device: Gradle packaging, rendering of the glass UI on screen, Shizuku, MediaProjection,
lock-screen behaviour on a specific Samsung build.
