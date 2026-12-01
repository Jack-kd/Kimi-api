# 保留 WebView 的 JS 接口（KimiEngine 的内部类），避免混淆导致 JS 回调失效。
-keepclassmembers class dev.kimi2api.engine.KimiEngine$* {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *JavascriptInterface*
