package com.screendialogue.translator.translate

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.screendialogue.translator.AppSettings
import com.screendialogue.translator.core.ApiKeyPool
import com.screendialogue.translator.core.GeminiProtocol
import com.screendialogue.translator.core.OcrLanguage
import com.screendialogue.translator.core.RequestGate
import com.screendialogue.translator.core.TextRules
import com.screendialogue.translator.ocr.DialogueBox
import com.screendialogue.translator.ocr.DialogueBoxMerger
import com.screendialogue.translator.overlay.TranslatedBox
import kotlinx.coroutines.CancellationException
import java.io.Closeable
import java.io.IOException

class OcrAndTranslateManager(private val settings: AppSettings) : Closeable {

    /**
     * [limitRemainingMs] khác null nghĩa là đang dùng Offline vì mọi key đều chạm limit.
     * [error] là thông báo để hiện cho người dùng.
     */
    data class Outcome(
        val boxes: List<TranslatedBox>,
        val limitRemainingMs: Long? = null,
        val error: String? = null
    )

    private val merger = DialogueBoxMerger()
    private val cache = TranslationCache()
    private val gemini = GeminiClient()
    private val offline = OfflineTranslator()
    private val keys = ApiKeyPool(clock = SystemClock::elapsedRealtime)
    private val gate = RequestGate(clock = SystemClock::elapsedRealtime)

    private class GeminiResult(
        val translations: Map<Int, String>,
        val useOffline: Boolean,
        val error: String?
    )

    suspend fun recognize(bitmap: Bitmap, offsetX: Int, offsetY: Int): List<DialogueBox> =
        merger.recognize(bitmap, settings.ocrLanguage, settings.readingOrder, offsetX, offsetY)

    /** Tra cache trước, chỉ dịch phần còn thiếu rồi ghép lại theo đúng id. */
    suspend fun translate(boxes: List<DialogueBox>): Outcome {
        if (boxes.isEmpty()) return Outcome(emptyList())
        val language = settings.ocrLanguage
        val translations = HashMap<Int, String>()
        val misses = mutableListOf<DialogueBox>()
        for (box in boxes) {
            val cached = cache.get(language, box.text)
            if (cached != null) translations[box.id] = cached else misses.add(box)
        }

        var error: String? = null
        if (misses.isNotEmpty()) {
            var useOffline = settings.offlineMode
            if (!useOffline) {
                val result = translateWithGemini(language, misses)
                translations.putAll(result.translations)
                useOffline = result.useOffline
                error = result.error
            }
            if (useOffline) {
                try {
                    for (box in misses) {
                        if (box.id !in translations) {
                            translations[box.id] = offline.translate(language, box.text)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Offline translation failed", e)
                    error = "Dịch Offline lỗi: ${e.message}"
                }
            }
        }

        val translated = boxes.mapNotNull { box ->
            translations[box.id]?.let {
                TranslatedBox(box.bounds, it, box.backgroundColor, box.vertical, box.glyphSize)
            }
        }
        val limitRemaining = if (settings.offlineMode) null else keys.rateLimitRemainingMs()
        return Outcome(translated, limitRemaining, error)
    }

    private suspend fun translateWithGemini(
        language: OcrLanguage,
        misses: List<DialogueBox>
    ): GeminiResult {
        keys.setKeys(settings.apiKeys())
        if (keys.size == 0) return offlineResult("Chưa nhập Gemini API Key, đang dùng Offline")
        if (keys.current() == null) return offlineResult(null)

        // Các khung trùng chữ chỉ gửi một lần.
        val groups = misses.groupBy { TextRules.normalize(it.text) }.values.toList()
        val items = groups.map { GeminiProtocol.Item(it.first().id, it.first().text) }
        val model = settings.effectiveModel()

        gate.awaitTurn()
        var includeThinking = true
        var lastError: String? = null
        var attempts = 0
        while (attempts++ <= keys.size + 1) {
            val key = keys.current() ?: break
            try {
                settings.recordRequest()
                val request = GeminiProtocol.buildRequest(items, language, model, includeThinking)
                val parsed = GeminiProtocol.parseResponse(gemini.generate(key, model, request))
                val result = HashMap<Int, String>()
                for (group in groups) {
                    val text = parsed[group.first().id] ?: continue
                    cache.put(language, group.first().text, text)
                    group.forEach { result[it.id] = text }
                }
                return GeminiResult(result, useOffline = false, error = null)
            } catch (e: GeminiHttpException) {
                Log.w(TAG, "Gemini HTTP ${e.code}: ${e.body.take(300)}")
                gate.markCall()
                when {
                    e.code == 429 -> {
                        keys.markRateLimited(key)
                        lastError = null
                    }
                    e.code == 400 && includeThinking && e.body.contains("thinking", ignoreCase = true) -> {
                        includeThinking = false
                    }
                    e.code == 401 || e.code == 403 || e.body.contains("API_KEY_INVALID") -> {
                        keys.markRejected(key)
                        lastError = "Một API Key bị từ chối (HTTP ${e.code})"
                    }
                    e.code == 404 -> return offlineResult("Model \"$model\" không dùng được với key này")
                    else -> return offlineResult("Gemini lỗi HTTP ${e.code}, tạm dùng Offline")
                }
            } catch (e: IOException) {
                Log.w(TAG, "Gemini network error", e)
                return offlineResult("Lỗi mạng khi gọi Gemini, tạm dùng Offline")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Gemini bad response", e)
                return offlineResult(e.message)
            }
        }
        return offlineResult(lastError)
    }

    private fun offlineResult(error: String?) = GeminiResult(emptyMap(), useOffline = true, error = error)

    override fun close() {
        merger.close()
        offline.close()
    }

    private companion object {
        const val TAG = "OcrAndTranslate"
    }
}
