# Minification is off by default. If you turn it on, keep the Shizuku user service and the JS bridge.
-keep class com.unicosystem.app.core.shizuku.PrivService { *; }
-keepclassmembers class com.unicosystem.app.feature.gestures.AirBridge { @android.webkit.JavascriptInterface <methods>; }
