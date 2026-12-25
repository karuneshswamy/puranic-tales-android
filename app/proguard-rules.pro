# Keep WebView JS interface methods intact if minification is ever enabled.
-keepclassmembers class com.puranictales.analyzer.MainActivity$BlobDownloader {
    @android.webkit.JavascriptInterface <methods>;
}
