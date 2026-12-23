package com.screendialogue.translator.translate

import android.util.LruCache
import com.screendialogue.translator.core.OcrLanguage
import com.screendialogue.translator.core.TextRules

class TranslationCache(maxEntries: Int = 1_000) {

    private val cache = LruCache<String, String>(maxEntries)

    fun get(language: OcrLanguage, source: String): String? = cache.get(key(language, source))

    fun put(language: OcrLanguage, source: String, translated: String) {
        cache.put(key(language, source), translated)
    }

    private fun key(language: OcrLanguage, source: String): String =
        "${language.name}\u0001${TextRules.normalize(source)}"
}
