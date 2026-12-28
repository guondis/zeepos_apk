# Keep JavascriptInterface methods for WebView bridge
-keepclassmembers class com.zeepos.btbridge.BtBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.zeepos.btbridge.LocalTxBridge {
    @android.webkit.JavascriptInterface <methods>;
}
