# Keep JavascriptInterface methods for WebView bridge
-keepclassmembers class com.zeepos.btbridge.BtBridge {
    @android.webkit.JavascriptInterface <methods>;
}
