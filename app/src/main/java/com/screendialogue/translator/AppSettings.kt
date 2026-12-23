package com.screendialogue.translator

import android.content.Context
import android.content.SharedPreferences
import com.screendialogue.translator.core.OcrLanguage
import com.screendialogue.translator.core.ReadingOrder
import java.time.LocalDate
import java.time.ZoneId

class AppSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var ocrLanguage: OcrLanguage
        get() = OcrLanguage.entries.firstOrNull { it.name == prefs.getString(KEY_LANGUAGE, null) }
            ?: OcrLanguage.LATIN
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.name).apply()

    var readingOrder: ReadingOrder
        get() = ReadingOrder.entries.firstOrNull { it.name == prefs.getString(KEY_ORDER, null) }
            ?: ReadingOrder.LEFT_TO_RIGHT
        set(value) = prefs.edit().putString(KEY_ORDER, value.name).apply()

    var scanIntervalMs: Long
        get() = prefs.getLong(KEY_INTERVAL, DEFAULT_INTERVAL_MS)
        set(value) = prefs.edit().putLong(KEY_INTERVAL, value).apply()

    var apiKeysText: String
        get() = prefs.getString(KEY_API_KEYS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_API_KEYS, value).apply()

    var selectedModel: String
        get() = prefs.getString(KEY_MODEL, null)?.takeIf { it in MODELS } ?: MODELS.first()
        set(value) = prefs.edit().putString(KEY_MODEL, value).apply()

    var customModel: String
        get() = prefs.getString(KEY_CUSTOM_MODEL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CUSTOM_MODEL, value).apply()

    var offlineMode: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE, false)
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE, value).apply()

    fun apiKeys(): List<String> = apiKeysText.lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** Tên model tự nhập được ưu tiên; chỉ giữ ký tự hợp lệ để ghép vào URL. */
    fun effectiveModel(): String {
        val custom = customModel.trim().removePrefix("models/")
        return if (custom.isNotEmpty() && MODEL_PATTERN.matches(custom)) custom else selectedModel
    }

    @Synchronized
    fun recordRequest() {
        val today = quotaDay()
        val count = if (prefs.getString(KEY_COUNT_DAY, null) == today) prefs.getInt(KEY_COUNT, 0) else 0
        prefs.edit().putString(KEY_COUNT_DAY, today).putInt(KEY_COUNT, count + 1).apply()
    }

    fun requestsToday(): Int =
        if (prefs.getString(KEY_COUNT_DAY, null) == quotaDay()) prefs.getInt(KEY_COUNT, 0) else 0

    /** Quota theo ngày của Gemini reset lúc nửa đêm giờ Pacific. */
    private fun quotaDay(): String = LocalDate.now(ZoneId.of("America/Los_Angeles")).toString()

    companion object {
        const val DEFAULT_INTERVAL_MS = 1_200L
        val MODELS = listOf("gemini-3.5-flash-lite", "gemini-2.5-flash-lite", "gemini-3.8-flash")
        private val MODEL_PATTERN = Regex("[A-Za-z0-9._-]+")

        private const val KEY_LANGUAGE = "ocr_language"
        private const val KEY_ORDER = "reading_order"
        private const val KEY_INTERVAL = "scan_interval_ms"
        private const val KEY_API_KEYS = "api_keys"
        private const val KEY_MODEL = "model"
        private const val KEY_CUSTOM_MODEL = "custom_model"
        private const val KEY_OFFLINE = "offline_mode"
        private const val KEY_COUNT = "request_count"
        private const val KEY_COUNT_DAY = "request_count_day"
    }
}
