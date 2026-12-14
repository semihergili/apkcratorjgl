package com.gantilo.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.WindowInsets
import android.widget.EditText
import com.google.firebase.messaging.FirebaseMessaging

/**
 * Thin WebView shell around the responsive Gantilo web app.
 *
 * Platform notes:
 * - Session cookies persist in the WebView cookie store across restarts
 *   (we never clear them), so closing/reopening the app keeps the user signed in.
 * - Google sign-in cannot complete inside an embedded WebView, so external
 *   hosts (accounts.google.com) are handed to the system browser.
 * - The JS bridge exposes only the FCM token/platform to the site's own JS.
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView

    inner class WebAppInterface {
        @JavascriptInterface
        fun getPushToken(): String = DeviceSync.getToken(this@MainActivity)

        @JavascriptInterface
        fun getPlatform(): String = "android"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        DeviceSync.ensureNotificationChannel(this)
        requestNotificationPermissionIfNeeded()

        webView = findViewById(R.id.webview)
        // Android 15 (targetSdk 35) enforces edge-to-edge: pad the CONTAINER
        // by the system-bar insets so the WebView viewport itself starts
        // below the status bar and above the gesture bar. (Padding the
        // WebView directly does not shrink its layout viewport reliably.)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val container = findViewById<android.view.View>(R.id.app_container)
            container.setOnApplyWindowInsetsListener { view, windowInsets ->
                val bars = windowInsets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            }
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportZoom(true)
            builtInZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(WebAppInterface(), "GantiNative")
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                val allowedHosts = setOf(
                    Uri.parse(BuildConfig.BASE_URL).host,
                    Uri.parse(DeviceSync.effectiveBaseUrl(this@MainActivity)).host,
                )
                return if (uri.host in allowedHosts) {
                    false // same host: let the WebView handle it
                } else {
                    // External (e.g. Google OAuth): open in the system browser.
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                CookieManager.getInstance().flush()
                DeviceSync.sync(this@MainActivity)
            }
        }

        // Dev loop: long-press anywhere to point the shell at a tunnel/LAN
        // server URL without rebuilding the APK. Manual (physical) action
        // only — other apps cannot trigger this dialog.
        webView.setOnLongClickListener {
            showDevServerDialog()
            true
        }

        fetchFcmToken()
        loadInitialUrl(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadInitialUrl(intent)
    }

    override fun onResume() {
        super.onResume()
        CookieManager.getInstance().flush()
        DeviceSync.sync(this)
        // Dev-loop convenience: when a custom (tunnel/LAN) server is active,
        // reload the page on return so fresh web code shows up immediately.
        if (::webView.isInitialized && DeviceSync.hasCustomBaseUrl(this)) {
            webView.reload()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun loadInitialUrl(intent: Intent?) {
        // adb dev override: am start ... --es debug_url https://<tunnel>
        intent?.getStringExtra("debug_url")?.let { url ->
            if (BuildConfig.DEBUG) DeviceSync.setCustomBaseUrl(this, url)
        }
        val target = DeviceSync.buildAppUrl(this, intent?.getStringExtra(DeviceSync.EXTRA_URL))
        webView.loadUrl(target)
    }

    private fun showDevServerDialog() {
        val input = EditText(this).apply {
            hint = "https://xxx.trycloudflare.com"
            setText(DeviceSync.effectiveBaseUrl(this@MainActivity))
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Dev server adresi")
            .setMessage("Tünel/LAN adresini yapıştır. Oturum adrese özgüdür; yeni adreste tekrar giriş yapman gerekebilir.")
            .setView(input)
            .setPositiveButton("Tamam") { _, _ ->
                if (DeviceSync.setCustomBaseUrl(this, input.text.toString())) {
                    webView.loadUrl(DeviceSync.effectiveBaseUrl(this))
                }
            }
            .setNeutralButton("Sıfırla") { _, _ ->
                DeviceSync.clearCustomBaseUrl(this)
                webView.loadUrl(DeviceSync.effectiveBaseUrl(this))
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun fetchFcmToken() {
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    task.result?.let { DeviceSync.saveToken(this, it) }
                } else {
                    Log.w(TAG, "FCM token alınamadı", task.exception)
                }
            }
        } catch (err: Exception) {
            // No google-services.json configured yet: shell still works as a
            // plain WebView, push stays disabled until Firebase is set up.
            Log.w(TAG, "Firebase başlatılamadı (google-services.json yok olabilir)", err)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        private const val TAG = "GantiloShell"
        private const val REQ_POST_NOTIFICATIONS = 1001
    }
}
