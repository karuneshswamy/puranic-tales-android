package com.puranictales.analyzer

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var offlineOverlay: LinearLayout
    private lateinit var retryButton: MaterialButton

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var hasMainFrameError = false
    private lateinit var targetUrl: String

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback ?: return@registerForActivityResult
            val results: Array<Uri>? = when {
                result.resultCode != RESULT_OK || result.data == null -> null
                result.data?.clipData != null -> {
                    val clip = result.data!!.clipData!!
                    Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                }
                result.data?.data != null -> arrayOf(result.data!!.data!!)
                else -> null
            }
            callback.onReceiveValue(results)
            filePathCallback = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        targetUrl = getString(R.string.target_url)

        val rootContainer = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        swipeRefresh = findViewById(R.id.swipeRefresh)
        webView = findViewById(R.id.webView)
        loadingOverlay = findViewById(R.id.loadingOverlay)
        offlineOverlay = findViewById(R.id.offlineOverlay)
        retryButton = findViewById(R.id.retryButton)

        setupSwipeRefresh()
        setupWebView()
        setupBackNavigation()

        retryButton.setOnClickListener {
            loadTarget(webView.url?.takeIf { it.startsWith("http") } ?: targetUrl)
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            loadingOverlay.visibility = View.GONE
        } else {
            loadTarget(targetUrl)
        }
    }

    private fun setupSwipeRefresh() {
        swipeRefresh.setProgressBackgroundColorSchemeColor(Color.parseColor("#161B22"))
        swipeRefresh.setColorSchemeColors(Color.parseColor("#F59E0B"))
        swipeRefresh.setOnRefreshListener {
            if (!isNetworkAvailable()) {
                swipeRefresh.isRefreshing = false
                showOffline()
            } else {
                hasMainFrameError = false
                offlineOverlay.visibility = View.GONE
                webView.reload()
            }
        }
        // Only allow pull-to-refresh when both WebView and inner Streamlit containers are at the top.
        webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            swipeRefresh.isEnabled = scrollY == 0
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setBackgroundColor(Color.parseColor("#0E1117"))

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            loadWithOverviewMode = true
            useWideViewPort = true
            allowFileAccess = true
            allowContentAccess = true
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            builtInZoomControls = false
            displayZoomControls = false
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(BlobDownloader(this), "AndroidBlobDownloader")
        webView.addJavascriptInterface(ScrollBridge(), "AndroidScrollBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") {
                    val host = uri.host?.lowercase() ?: ""
                    if (host.endsWith("streamlit.app") || host.endsWith("streamlit.io")) {
                        return false
                    }
                    return openExternal(uri)
                }
                return openExternal(uri)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                if (!hasMainFrameError) {
                    loadingOverlay.visibility = View.GONE
                    offlineOverlay.visibility = View.GONE
                }
                injectInnerScrollGuard(view)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    hasMainFrameError = true
                    swipeRefresh.isRefreshing = false
                    showOffline()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 90 && !hasMainFrameError) {
                    loadingOverlay.visibility = View.GONE
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                val acceptTypes = fileChooserParams?.acceptTypes
                    ?.filter { it.isNotBlank() }
                    ?.toTypedArray()

                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = if (acceptTypes != null && acceptTypes.size == 1) {
                        acceptTypes[0]
                    } else {
                        "*/*"
                    }
                    if (acceptTypes != null && acceptTypes.size > 1) {
                        putExtra(Intent.EXTRA_MIME_TYPES, acceptTypes)
                    }
                    if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }

                return try {
                    fileChooserLauncher.launch(Intent.createChooser(intent, "Select file"))
                    true
                } catch (_: ActivityNotFoundException) {
                    this@MainActivity.filePathCallback = null
                    Toast.makeText(this@MainActivity, "No file picker found", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            handleDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    private fun handleDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String
    ) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            if (url.startsWith("data:")) {
                saveDataUrl(url, fileName, mimeType)
            } else {
                val safeUrl = url.replace("'", "\\'")
                val safeName = fileName.replace("'", "\\'")
                val safeMime = mimeType.replace("'", "\\'")
                val js = """
                    (function() {
                        fetch('$safeUrl')
                            .then(function(r) { return r.blob(); })
                            .then(function(blob) {
                                var reader = new FileReader();
                                reader.onloadend = function() {
                                    AndroidBlobDownloader.saveBase64(reader.result, '$safeName', '$safeMime' || blob.type);
                                };
                                reader.readAsDataURL(blob);
                            })
                            .catch(function() {
                                AndroidBlobDownloader.onError();
                            });
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
            }
            return
        }

        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) {
                    addRequestHeader("cookie", cookies)
                }
                addRequestHeader("User-Agent", userAgent)
                setDescription("Downloading from PuranicTales")
                setTitle(fileName)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Downloading $fileName…", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveDataUrl(dataUrl: String, fileName: String, fallbackMime: String) {
        try {
            val commaIndex = dataUrl.indexOf(',')
            if (commaIndex == -1) return
            val header = dataUrl.substring(0, commaIndex)
            val base64Part = dataUrl.substring(commaIndex + 1)
            val detectedMime = header
                .removePrefix("data:")
                .substringBefore(";")
                .ifBlank { fallbackMime.ifBlank { "application/octet-stream" } }
            val bytes = Base64.decode(base64Part, Base64.DEFAULT)
            val resolvedName = ensureExtension(fileName, detectedMime)
            saveBytesToDownloads(bytes, resolvedName, detectedMime)
        } catch (_: Exception) {
            Toast.makeText(this, "Could not save file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureExtension(name: String, mimeType: String): String {
        if (name.contains('.') && !name.endsWith(".bin")) return name
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: return name
        val base = name.substringBeforeLast('.')
        return "$base.$ext"
    }

    private fun saveBytesToDownloads(bytes: ByteArray, fileName: String, mimeType: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                Toast.makeText(this, "Saved $fileName to Downloads", Toast.LENGTH_SHORT).show()
            }
        } else {
            val downloadsDir =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadsDir.exists()) downloadsDir.mkdirs()
            val outFile = File(downloadsDir, fileName)
            FileOutputStream(outFile).use { it.write(bytes) }
            Toast.makeText(this, "Saved $fileName to Downloads", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternal(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun loadTarget(url: String) {
        if (!isNetworkAvailable()) {
            showOffline()
            return
        }
        hasMainFrameError = false
        offlineOverlay.visibility = View.GONE
        loadingOverlay.visibility = View.VISIBLE
        webView.loadUrl(url)
    }

    private fun showOffline() {
        loadingOverlay.visibility = View.GONE
        offlineOverlay.visibility = View.VISIBLE
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private fun injectInnerScrollGuard(view: WebView?) {
        val js = """
            (function() {
                if (window.__ptScrollGuardInstalled) return;
                window.__ptScrollGuardInstalled = true;
                function checkTop() {
                    var atTop = (window.scrollY || 0) <= 0;
                    var scrollers = document.querySelectorAll(
                        '[data-testid="stAppViewContainer"], [data-testid="stSidebarContent"], section.main, [data-testid="stMain"]'
                    );
                    for (var i = 0; i < scrollers.length; i++) {
                        if (scrollers[i].scrollTop > 0) {
                            atTop = false;
                            break;
                        }
                    }
                    if (window.AndroidScrollBridge) {
                        window.AndroidScrollBridge.setAtTop(atTop);
                    }
                }
                window.addEventListener('scroll', checkTop, true);
                document.addEventListener('touchstart', checkTop, { passive: true });
                checkTop();
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    inner class ScrollBridge {
        @JavascriptInterface
        fun setAtTop(atTop: Boolean) {
            runOnUiThread {
                swipeRefresh.isEnabled = atTop && webView.scrollY == 0
            }
        }
    }

    inner class BlobDownloader(private val context: Context) {
        @JavascriptInterface
        fun saveBase64(dataUrl: String, fileName: String, mimeType: String) {
            runOnUiThread {
                saveDataUrl(dataUrl, fileName, mimeType)
            }
        }

        @JavascriptInterface
        fun onError() {
            runOnUiThread {
                Toast.makeText(context, "Download failed", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
