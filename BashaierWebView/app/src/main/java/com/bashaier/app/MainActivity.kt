package com.bashaier.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var errorText: TextView
    private lateinit var debugText: TextView
    private val debugLines = mutableListOf<String>()
    private var isDebug = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    companion object {
        private const val HOME_URL = "https://bashiermarket.com/"
        private val INTERNAL_HOSTS = setOf("bashiermarket.com", "www.bashiermarket.com")
        private const val FILE_REQUEST = 1001
        private val GREEN = android.graphics.Color.rgb(15, 81, 50)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isDebug = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        window.statusBarColor = GREEN
        window.navigationBarColor = GREEN

        val root = FrameLayout(this)
        // Green behind the system bars: on Android 15+ the app draws edge-to-edge
        // and statusBarColor is ignored, so this keeps the same look on every version.
        root.setBackgroundColor(GREEN)
        applyInsets(root)

        webView = WebView(this)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progressDrawable.setTint(android.graphics.Color.rgb(242, 120, 12))
        }
        errorText = TextView(this).apply {
            text = "تعذر الاتصال بالإنترنت.\nتأكد من اتصالك ثم اضغط هنا لإعادة المحاولة."
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(GREEN)
            setBackgroundColor(android.graphics.Color.WHITE)
            visibility = View.GONE
            setOnClickListener { loadHome() }
        }
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(progress, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP))
        root.addView(errorText, FrameLayout.LayoutParams(-1, -1))
        debugText = TextView(this).apply {
            textSize = 11f
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.argb(210, 0, 0, 0))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
            setOnClickListener { visibility = View.GONE }
        }
        root.addView(debugText, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)

        if (isDebug) WebView.setWebContentsDebuggingEnabled(true)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true // Required for the store cart (bashaier_cart) and site state.
            databaseEnabled = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "$userAgentString BashaierAndroidApp/1.0"
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                errorText.visibility = View.GONE
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                errorText.visibility = View.GONE
                CookieManager.getInstance().flush()
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                debugLog("HTTP ${errorResponse?.statusCode} ${request?.url}")
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                debugLog("ERR ${error?.description} ${request?.url}")
                if (request?.isForMainFrame == true) {
                    progress.visibility = View.GONE
                    errorText.visibility = View.VISIBLE
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                return routeUri(uri)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    debugLog("JS: ${consoleMessage.message()}")
                }
                return false
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }

            // Links opened with target="_blank": internal pages load in the main WebView,
            // external ones go to the matching app.
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popup = WebView(this@MainActivity)
                popup.settings.javaScriptEnabled = true
                popup.webViewClient = object : WebViewClient() {
                    private var handled = false

                    private fun handle(v: WebView?, uri: Uri?) {
                        if (handled || uri == null) return
                        val scheme = uri.scheme?.lowercase()
                        if (scheme == null || scheme == "about" || scheme == "blob" || scheme == "data") return
                        handled = true
                        if (!routeUri(uri)) webView.loadUrl(uri.toString())
                        v?.stopLoading()
                        v?.post { v.destroy() }
                    }

                    override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                        handle(v, request?.url)
                        return true
                    }

                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                        if (url != null) handle(v, Uri.parse(url))
                    }
                }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            // File and image upload buttons inside the site.
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                    startActivityForResult(intent, FILE_REQUEST)
                    true
                } catch (_: Exception) {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = null
                    Toast.makeText(this@MainActivity, "تعذر فتح اختيار الملفات", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }

        if (savedInstanceState != null) webView.restoreState(savedInstanceState) else loadHome()
    }

    // Debug builds only: shows failed requests and JS errors at the bottom. Tap it to hide.
    private fun debugLog(msg: String) {
        if (!isDebug) return
        runOnUiThread {
            debugLines.add(msg.take(160))
            while (debugLines.size > 8) debugLines.removeAt(0)
            debugText.text = debugLines.joinToString("\n")
            debugText.visibility = View.VISIBLE
        }
    }

    private fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            val pad = systemInsets(insets)
            v.setPadding(pad[0], pad[1], pad[2], pad[3])
            insets
        }
    }

    @Suppress("DEPRECATION")
    private fun systemInsets(insets: WindowInsets): IntArray {
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            return intArrayOf(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
        }
        return intArrayOf(
            insets.systemWindowInsetLeft,
            insets.systemWindowInsetTop,
            insets.systemWindowInsetRight,
            insets.systemWindowInsetBottom
        )
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_REQUEST) {
            val result = if (resultCode == RESULT_OK) {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else null
            fileCallback?.onReceiveValue(result)
            fileCallback = null
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun routeUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return true
        if (scheme == "https" || scheme == "http") {
            val host = uri.host?.lowercase().orEmpty()
            if (host in INTERNAL_HOSTS && scheme == "https") return false
            return openExternal(uri)
        }
        return openExternal(uri)
    }

    private fun openExternal(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "لا يوجد تطبيق مناسب لفتح الرابط", Toast.LENGTH_SHORT).show()
            true
        } catch (_: Exception) {
            true
        }
    }

    private fun loadHome() {
        errorText.visibility = View.GONE
        webView.loadUrl(HOME_URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
