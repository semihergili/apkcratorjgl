package com.gantilo.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Bridge between the native shell and the Gantilo server:
 * - caches the FCM device token and registers it with the server (once per
 *   token+session pair, so a resume/page-load does not spam the API),
 * - stores the latest push summary for the home-screen widget.
 */
object DeviceSync {

    const val EXTRA_URL = "url"
    const val CHANNEL_ID = "gantilo_alerts"

    private const val TAG = "GantiloDeviceSync"
    private const val PREFS = "ganti_push"
    private const val KEY_TOKEN = "fcm_token"
    private const val KEY_SYNC_KEY = "last_sync_key"
    private const val KEY_WIDGET_TITLE = "widget_title"
    private const val KEY_WIDGET_BODY = "widget_body"
    private const val KEY_WIDGET_UNREAD = "widget_unread"
    private const val KEY_LAST_SUMMARY_AT = "last_summary_at"
    const val KEY_WIDGET_CONFIG_JSON = "widget_config_json"
    private const val KEY_WIDGET_CONFIG_AT = "widget_config_at"
    private const val KEY_CUSTOM_BASE_URL = "custom_base_url"
    private const val SUMMARY_THROTTLE_MS = 60_000L

    private val executor = Executors.newSingleThreadExecutor()

    fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getToken(context: Context): String =
        prefs(context).getString(KEY_TOKEN, "") ?: ""

    fun saveToken(context: Context, token: String) {
        val previous = getToken(context)
        prefs(context).edit().putString(KEY_TOKEN, token).apply()
        if (previous != token) sync(context)
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Gantilo bildirimleri",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = "Görev ve proje bildirimleri" }
                manager.createNotificationChannel(channel)
            }
        }
    }

    /** Save the push summary for the widget and refresh it. */
    fun saveWidgetSummary(context: Context, title: String, body: String, unreadCount: Int) {
        prefs(context).edit()
            .putString(KEY_WIDGET_TITLE, title)
            .putString(KEY_WIDGET_BODY, body)
            .putInt(KEY_WIDGET_UNREAD, unreadCount)
            .apply()
        GantiWidgetProvider.updateAll(context)
    }

    /**
     * Effective server origin. The user can point the shell at a dev tunnel /
     * LAN address at runtime (long-press dialog) so web changes preview on a
     * real phone without rebuilding the APK. Setting it requires physically
     * long-pressing the app; the adb intent override stays debug-only.
     */
    fun effectiveBaseUrl(context: Context): String {
        val custom = prefs(context).getString(KEY_CUSTOM_BASE_URL, "")?.trim().orEmpty()
        return custom.ifBlank { BuildConfig.BASE_URL }
    }

    fun hasCustomBaseUrl(context: Context): Boolean =
        prefs(context).getString(KEY_CUSTOM_BASE_URL, "").isNullOrBlank().not()

    fun setCustomBaseUrl(context: Context, rawUrl: String): Boolean {
        val normalized = rawUrl.trim().removeSuffix("/")
        val parsed = try { Uri.parse(normalized) } catch (_: Exception) { null }
        val schemeOk = parsed?.scheme == "http" || parsed?.scheme == "https"
        if (!schemeOk || parsed?.host.isNullOrBlank()) return false
        prefs(context).edit().putString(KEY_CUSTOM_BASE_URL, "$normalized/").apply()
        return true
    }

    fun clearCustomBaseUrl(context: Context) {
        prefs(context).edit().remove(KEY_CUSTOM_BASE_URL).apply()
    }

    /** Only allow in-app relative URLs from push payloads to be opened. */
    fun buildAppUrl(context: Context, rawUrl: String?): String {
        val base = effectiveBaseUrl(context)
        if (rawUrl.isNullOrBlank()) return base
        return try {
            val parsed = Uri.parse(rawUrl)
            when {
                parsed.isRelative -> base.removeSuffix("/") + "/" + rawUrl.removePrefix("/")
                parsed.host == Uri.parse(base).host -> rawUrl
                else -> base
            }
        } catch (_: Exception) {
            base
        }
    }

    /**
     * Register the FCM token with the server when a session cookie exists.
     * Runs check-and-register at most once per (token, session) pair.
     */
    fun sync(context: Context) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                // Widget design config is public (no auth needed) — refresh it
                // regardless of session state so design changes apply at once.
                fetchWidgetConfigIfStale(appContext)

                // Session cookie has Path=/api — it is only returned for URLs
                // under /api/, so query a path below /api/ when reading it.
                val cookieHeader = CookieManager.getInstance().getCookie(effectiveBaseUrl(appContext) + "api/") ?: ""
                if (!cookieHeader.contains("ganti_session=")) return@execute

                // Keep the widget fresh whenever the app is opened, even
                // before Firebase/push is configured on this device.
                fetchSummaryIfStale(appContext, cookieHeader)

                val token = getToken(appContext)
                if (token.isEmpty()) return@execute

                val syncKey = token + ":" + sha256Hex(cookieHeader)
                if (prefs(appContext).getString(KEY_SYNC_KEY, "") == syncKey) return@execute

                val body = JSONObject()
                    .put("token", token)
                    .put("platform", "android")

                val connection = (URL(effectiveBaseUrl(appContext) + "api/devices").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 10000
                    doOutput = true
                    setRequestProperty("Cookie", cookieHeader)
                    setRequestProperty("X-Ganti-Request", "1")
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                connection.disconnect()
                if (code in 200..299) {
                    prefs(appContext).edit().putString(KEY_SYNC_KEY, syncKey).apply()
                } else {
                    Log.w(TAG, "Cihaz kaydı sunucu cevabı: $code")
                }
            } catch (err: Exception) {
                Log.w(TAG, "Cihaz kaydı başarısız", err)
            }
        }
    }

    fun fetchWidgetConfigAsync(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        executor.execute { fetchWidgetConfigIfStale(appContext, force) }
    }

    /** Refresh the server-driven widget design config (GET /api/widget-config). */
    fun fetchWidgetConfigIfStale(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        val runFetch = {
            try {
                val connection = (URL(effectiveBaseUrl(appContext) + "api/widget-config")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                }
                val code = connection.responseCode
                if (code in 200..299) {
                    val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    JSONObject(text) // validate before caching
                    prefs(appContext).edit()
                        .putString(KEY_WIDGET_CONFIG_JSON, text)
                        .putLong(KEY_WIDGET_CONFIG_AT, System.currentTimeMillis())
                        .apply()
                    GantiWidgetProvider.updateAll(appContext)
                } else {
                    Log.w(TAG, "Widget config sunucu cevabı: $code")
                }
                connection.disconnect()
            } catch (err: Exception) {
                Log.w(TAG, "Widget config alınamadı", err)
            }
        }
        if (force) {
            runFetch()
        } else {
            val lastAt = prefs(appContext).getLong(KEY_WIDGET_CONFIG_AT, 0L)
            if (System.currentTimeMillis() - lastAt >= SUMMARY_THROTTLE_MS) runFetch()
        }
    }

    /** Refresh widget contents from GET /api/home (throttled to 60s). */
    private fun fetchSummaryIfStale(context: Context, cookieHeader: String) {
        val now = System.currentTimeMillis()
        val prefs = prefs(context)
        if (now - prefs.getLong(KEY_LAST_SUMMARY_AT, 0L) < SUMMARY_THROTTLE_MS) return
        prefs.edit().putLong(KEY_LAST_SUMMARY_AT, now).apply()

        try {
            val connection = (URL(effectiveBaseUrl(context) + "api/home")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("Cookie", cookieHeader)
                setRequestProperty("X-Ganti-Request", "1")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "Widget özeti sunucu cevabı: $code")
                connection.disconnect()
                return
            }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            connection.disconnect()

            val (title, body, effectiveCount) = summaryFromHomeJson(JSONObject(text))
            saveWidgetSummary(context, title, body, effectiveCount)
        } catch (err: Exception) {
            Log.w(TAG, "Widget özeti alınamadı", err)
        }
    }

    /**
     * Entry point for the WebView bridge: the page itself fetched /api/home
     * (same-origin fetch sends the HttpOnly session cookie reliably), and
     * hands the slimmed-down result here to update the widget.
     */
    fun applyWidgetDataFromWeb(context: Context, jsonText: String) {
        try {
            val (title, body, effectiveCount) = summaryFromHomeJson(JSONObject(jsonText))
            prefs(context).edit()
                .putLong(KEY_LAST_SUMMARY_AT, System.currentTimeMillis())
                .apply()
            saveWidgetSummary(context, title, body, effectiveCount)
        } catch (err: Exception) {
            Log.w(TAG, "Widget verisi (web) işlenemedi", err)
        }
    }

    private fun summaryFromHomeJson(json: JSONObject): Triple<String, String, Int> {
        val unread = json.optInt("unreadNotificationCount", 0)

        // Prefer an open task assigned to me when there is one (even if its
        // notification was already read on the web).
        var assignedCount = json.optInt("assignedCount", 0)
        var assignedTitle: String? = null
        var assignedDue: String = ""
        val tasks = json.optJSONObject("dashboardSummary")?.optJSONArray("tasks")
            ?: json.optJSONArray("tasks")
        if (tasks != null) {
            var counted = 0
            for (i in 0 until tasks.length()) {
                val task = tasks.optJSONObject(i) ?: continue
                if (!task.optBoolean("assignedToMe", false)) continue
                if (task.optString("status") == "Tamamlandı") continue
                counted++
                if (assignedTitle == null) {
                    assignedTitle = task.optString("title").takeIf { it.isNotBlank() }
                    val due = task.optString("dueDate")
                    if (due.isNotBlank() && due != "null") assignedDue = due
                }
            }
            if (counted > assignedCount) assignedCount = counted
        }

        val items = json.optJSONArray("notifications")
        val first = items?.optJSONObject(0)
        val title: String
        val body: String
        if (assignedTitle != null) {
            title = assignedTitle
            body = buildString {
                append("Sana atanan $assignedCount açık görev")
                if (assignedDue.isNotBlank()) append(" · Son tarih $assignedDue")
            }
        } else {
            title = first?.optString("title")?.takeIf { it.isNotBlank() } ?: "Yeni bildirim yok"
            body = first?.optString("body")?.takeIf { it.isNotBlank() } ?: "Görevlerini görmek için dokun"
        }
        val effectiveCount = if (unread > 0) unread else assignedCount
        return Triple(title, body, effectiveCount)
    }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
