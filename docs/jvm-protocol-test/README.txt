Standalone test of the real PeerLink / Crypto code with two simulated devices (not part of the Gradle build).
Compile with kotlinc: Shims.kt PairingShim.kt ../../app/.../core/crypto/Crypto.kt ../../app/.../core/net/{Protocol,PeerInfo,PeerLink}.kt Test.kt
Then: java -cp out:kotlin-stdlib.jar TestKt
