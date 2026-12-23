package com.screendialogue.translator.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.screendialogue.translator.core.OcrLanguage
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException

class OfflineTranslator : Closeable {

    private val translators = HashMap<OcrLanguage, Translator>()

    /** Tải model (một lần, cần mạng). Ném IOException nếu quá thời gian. */
    suspend fun ensureModel(language: OcrLanguage, timeoutMs: Long = 30_000L) {
        val translator = translatorFor(language)
        withTimeoutOrNull(timeoutMs) {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            true
        } ?: throw IOException("Chưa tải được model dịch Offline")
    }

    suspend fun translate(language: OcrLanguage, text: String): String {
        ensureModel(language)
        return translatorFor(language).translate(text).await()
    }

    @Synchronized
    private fun translatorFor(language: OcrLanguage): Translator = translators.getOrPut(language) {
        val source = when (language) {
            // ML Kit cần một ngôn ngữ nguồn cụ thể: chữ Latin được coi là tiếng Anh.
            OcrLanguage.LATIN -> TranslateLanguage.ENGLISH
            OcrLanguage.JAPANESE -> TranslateLanguage.JAPANESE
            OcrLanguage.CHINESE -> TranslateLanguage.CHINESE
            OcrLanguage.KOREAN -> TranslateLanguage.KOREAN
        }
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                .build()
        )
    }

    @Synchronized
    override fun close() {
        translators.values.forEach { it.close() }
        translators.clear()
    }
}
