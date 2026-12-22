package com.greyhaze.medialauncher

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class LinkViewerActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var tvDomain: TextView
    private lateinit var tvTitle: TextView
    private lateinit var btnBack: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvBlockedBanner: TextView

    private var session: DomainLockSession = DomainLockSession(null)
    private var currentUrl: String? = null
    private val bannerHandler = Handler(Looper.getMainLooper())
    private val hideBannerRunnable = Runnable {
        tvBlockedBanner.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_link_viewer)

        webView = findViewById(R.id.link_webview)
        tvDomain = findViewById(R.id.tv_link_domain)
        tvTitle = findViewById(R.id.tv_link_title)
        btnBack = findViewById(R.id.btn_link_back)
        progressBar = findViewById(R.id.link_progress_bar)
        tvBlockedBanner = findViewById(R.id.tv_link_blocked_banner)

        val btnReload: TextView = findViewById(R.id.btn_link_reload)
        val btnCopy: TextView = findViewById(R.id.btn_link_copy)
        val btnClose: TextView = findViewById(R.id.btn_link_close)

        btnBack.setOnClickListener {
            if (webView.canGoBack()) {
                webView.goBack()
            }
        }
        btnReload.setOnClickListener {
            webView.reload()
        }
        btnCopy.setOnClickListener {
            val urlToCopy = webView.url ?: currentUrl
            if (!urlToCopy.isNullOrBlank()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Link", urlToCopy))
                Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
            }
        }
        btnClose.setOnClickListener {
            finishAndRemoveTask()
        }

        configureWebView()
        loadIncomingIntent(intent, clearHistory = false)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadIncomingIntent(intent, clearHistory = true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                if (request == null || !request.isForMainFrame) {
                    return false
                }
                val url = request.url?.toString() ?: return true
                return when (session.evaluateNavigation(url, request.isRedirect, request.hasGesture())) {
                    DomainLockSession.Decision.ALLOW -> {
                        updateDomainLabel(url)
                        false
                    }
                    DomainLockSession.Decision.BLOCK_EXTERNAL -> {
                        val blockedHost = LinkDomainPolicy.extractHost(url) ?: "external link"
                        val locked = session.lockedBaseDomain ?: "this site"
                        showBlockedBanner("Locked to $locked • Blocked $blockedHost")
                        true
                    }
                    DomainLockSession.Decision.ALLOW_EXTERNAL_APP -> {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, request.url))
                        } catch (_: Exception) {
                            Toast.makeText(this@LinkViewerActivity, "No app to open link", Toast.LENGTH_SHORT).show()
                        }
                        true
                    }
                    DomainLockSession.Decision.IGNORE -> true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                currentUrl = url
                updateDomainLabel(url)
                updateBackButtonState()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                currentUrl = url
                session.onPageFinished(url)
                updateDomainLabel(url)
                updateBackButtonState()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                tvTitle.text = title ?: ""
            }
        }
    }

    private fun loadIncomingIntent(intent: Intent?, clearHistory: Boolean) {
        val url = intent?.dataString?.trim()
        val scheme = LinkDomainPolicy.extractScheme(url)
        if (url.isNullOrBlank() || (scheme != "http" && scheme != "https")) {
            Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show()
            finishAndRemoveTask()
            return
        }

        session = DomainLockSession(url)
        currentUrl = url
        hideBlockedBanner()
        tvTitle.text = ""
        updateDomainLabel(url)

        if (clearHistory) {
            webView.clearHistory()
        }
        webView.loadUrl(url)
        updateBackButtonState()
    }

    private fun updateDomainLabel(url: String?) {
        val display = session.lockedBaseDomain ?: LinkDomainPolicy.extractHost(url) ?: ""
        tvDomain.text = if (display.isNotEmpty()) "\uD83D\uDD12 $display" else ""
    }

    private fun updateBackButtonState() {
        btnBack.alpha = if (webView.canGoBack()) 1.0f else 0.35f
    }

    private fun showBlockedBanner(message: String) {
        bannerHandler.removeCallbacks(hideBannerRunnable)
        tvBlockedBanner.text = message
        tvBlockedBanner.visibility = View.VISIBLE
        bannerHandler.postDelayed(hideBannerRunnable, 3500L)
    }

    private fun hideBlockedBanner() {
        bannerHandler.removeCallbacks(hideBannerRunnable)
        tvBlockedBanner.visibility = View.GONE
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            finishAndRemoveTask()
        }
    }

    override fun onDestroy() {
        bannerHandler.removeCallbacks(hideBannerRunnable)
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }
}
