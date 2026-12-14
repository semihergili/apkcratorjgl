package com.gantilo.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.json.JSONObject

/**
 * Draws the home-screen widget as a bitmap from the server-driven design
 * config (GET /api/widget-config). Colors, texts, and button visibility come
 * from the config, so widget design changes ship from the server without an
 * APK rebuild. Falls back to the baked-in defaults when no config is cached.
 *
 * Drawing happens in a fixed 720x400 design space, scaled to the actual
 * widget size reported by the launcher.
 */
object WidgetRenderer {

    private const val DESIGN_W = 720f
    private const val DESIGN_H = 400f

    private data class Config(
        val brandText: String,
        val badgeIdleText: String,
        val badgeUnreadTemplate: String,
        val badgeColor: Int,
        val badgeEdgeColor: Int,
        val badgeTextColor: Int,
        val buttonText: String,
        val buttonColor: Int,
        val buttonEdgeColor: Int,
        val buttonTextColor: Int,
        val cardColor: Int,
        val cardEdgeColor: Int,
        val cardStrokeColor: Int,
        val titleColor: Int,
        val bodyColor: Int,
        val brandColor: Int,
        val showButton: Boolean,
    )

    private fun colorOr(json: JSONObject, key: String, fallback: Int): Int =
        try {
            Color.parseColor(json.optString(key, ""))
        } catch (_: Exception) {
            fallback
        }

    private fun loadConfig(context: Context): Config {
        val raw = DeviceSync.prefs(context).getString(DeviceSync.KEY_WIDGET_CONFIG_JSON, null)
        val json = try {
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        return Config(
            brandText = json.optString("brandText", "GANTILO"),
            badgeIdleText = json.optString("badgeIdleText", "✓ güncel"),
            badgeUnreadTemplate = json.optString("badgeUnreadTemplate", "🔥 {count} yeni"),
            badgeColor = colorOr(json, "badgeColor", Color.parseColor("#2563EB")),
            badgeEdgeColor = colorOr(json, "badgeEdgeColor", Color.parseColor("#1D4ED8")),
            badgeTextColor = colorOr(json, "badgeTextColor", Color.WHITE),
            buttonText = json.optString("buttonText", "GÖREVLERİ AÇ →"),
            buttonColor = colorOr(json, "buttonColor", Color.parseColor("#2563EB")),
            buttonEdgeColor = colorOr(json, "buttonEdgeColor", Color.parseColor("#1D4ED8")),
            buttonTextColor = colorOr(json, "buttonTextColor", Color.WHITE),
            cardColor = colorOr(json, "cardColor", Color.WHITE),
            cardEdgeColor = colorOr(json, "cardEdgeColor", Color.parseColor("#1D4ED8")),
            cardStrokeColor = colorOr(json, "cardStrokeColor", Color.parseColor("#DBEAFE")),
            titleColor = colorOr(json, "titleColor", Color.parseColor("#111827")),
            bodyColor = colorOr(json, "bodyColor", Color.parseColor("#6B7280")),
            brandColor = colorOr(json, "brandColor", Color.parseColor("#2563EB")),
            showButton = json.optBoolean("showButton", true),
        )
    }

    fun render(context: Context, title: String, body: String, unread: Int): Bitmap {
        val config = loadConfig(context)
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)

        var widthDp = 250
        var heightDp = 140
        try {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, GantiWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                val options = manager.getAppWidgetOptions(ids[0])
                widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
                    .coerceAtLeast(widthDp)
                heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
                    .coerceAtLeast(heightDp)
            }
        } catch (_: Exception) {
            // fall back to defaults
        }

        val widthPx = (widthDp * density).toInt().coerceAtLeast(480)
        val heightPx = (heightDp * density).toInt().coerceAtLeast(280)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(widthPx / DESIGN_W, heightPx / DESIGN_H)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        // Card: darker bottom edge peeking out from under the white surface.
        fill.color = config.cardEdgeColor
        canvas.drawRoundRect(RectF(0f, 10f, DESIGN_W, DESIGN_H), 56f, 56f, fill)
        fill.color = config.cardColor
        canvas.drawRoundRect(RectF(0f, 0f, DESIGN_W, DESIGN_H - 10f), 56f, 56f, fill)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = config.cardStrokeColor
        }
        canvas.drawRoundRect(RectF(2.5f, 2.5f, DESIGN_W - 5f, DESIGN_H - 15f), 54f, 54f, stroke)

        // Brand (top-left) — letter-spaced bold.
        text.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        text.textSize = 34f
        text.color = config.brandColor
        text.letterSpacing = 0.14f
        canvas.drawText(config.brandText, 44f, 82f, text)
        text.letterSpacing = 0f

        // Badge pill (top-right).
        val badgeText = if (unread > 0) {
            config.badgeUnreadTemplate.replace("{count}", unread.toString())
        } else {
            config.badgeIdleText
        }
        text.textSize = 36f
        val badgeTextWidth = text.measureText(badgeText)
        val badgeWidth = badgeTextWidth + 52f
        val badgeLeft = DESIGN_W - 44f - badgeWidth
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = config.badgeEdgeColor }
        canvas.drawRoundRect(RectF(badgeLeft, 42f, DESIGN_W - 44f, 108f), 33f, 33f, badgePaint)
        badgePaint.color = config.badgeColor
        canvas.drawRoundRect(RectF(badgeLeft, 36f, DESIGN_W - 44f, 102f), 33f, 33f, badgePaint)
        text.color = config.badgeTextColor
        canvas.drawText(badgeText, badgeLeft + 26f, 88f, text)

        // Title (bold, single line ellipsized).
        text.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        text.textSize = 54f
        text.color = config.titleColor
        canvas.drawText(ellipsize(title, text, DESIGN_W - 88f), 44f, 176f, text)

        // Body (regular, up to two wrapped lines).
        text.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        text.textSize = 38f
        text.color = config.bodyColor
        val lines = wrap(body, text, DESIGN_W - 88f, 2)
        var lineY = 226f
        for (line in lines) {
            canvas.drawText(line, 44f, lineY, text)
            lineY += 48f
        }

        // CTA button (Duolingo-style 3D green bar).
        if (config.showButton) {
            val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = config.buttonEdgeColor }
            canvas.drawRoundRect(RectF(44f, 292f, DESIGN_W - 44f, 372f), 40f, 40f, buttonPaint)
            buttonPaint.color = config.buttonColor
            canvas.drawRoundRect(RectF(44f, 282f, DESIGN_W - 44f, 362f), 40f, 40f, buttonPaint)
            text.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            text.textSize = 42f
            text.color = config.buttonTextColor
            val buttonTextWidth = text.measureText(config.buttonText)
            canvas.drawText(
                config.buttonText,
                (DESIGN_W - buttonTextWidth) / 2f,
                338f,
                text,
            )
        }

        return bitmap
    }

    private fun ellipsize(value: String, paint: Paint, maxWidth: Float): String {
        var result = value.trim()
        if (paint.measureText(result) <= maxWidth) return result
        while (result.isNotEmpty() && paint.measureText("$result…") > maxWidth) {
            result = result.dropLast(1)
        }
        return "$result…"
    }

    private fun wrap(value: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val words = value.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth || candidate == word) {
                current = candidate
            } else {
                lines.add(current)
                current = word
            }
            if (lines.size == maxLines) break
        }
        if (lines.size < maxLines && current.isNotEmpty()) lines.add(current)
        if (lines.size == maxLines) {
            lines[maxLines - 1] = ellipsize(lines[maxLines - 1], paint, maxWidth)
        }
        return lines
    }
}
