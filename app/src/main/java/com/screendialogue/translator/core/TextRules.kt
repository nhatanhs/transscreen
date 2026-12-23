package com.screendialogue.translator.core

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

object TextRules {
    private val whitespace = Regex("\\s+")

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .replace(whitespace, " ")
            .trim()

    fun isCjk(char: Char): Boolean = when (Character.UnicodeScript.of(char.code)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL -> true
        else -> false
    }

    /** Rác: chỉ có số/ký hiệu, hoặc ngắn hơn 2 ký tự mà không phải CJK. */
    fun isJunk(text: String): Boolean {
        val normalized = normalize(text)
        if (normalized.none { it.isLetter() }) return true
        if (normalized.any { isCjk(it) }) return false
        return normalized.length < 2
    }

    /** Độ tương đồng 0..1 dựa trên khoảng cách Levenshtein, không phân biệt hoa thường. */
    fun similarity(first: String, second: String): Double {
        val a = first.lowercase()
        val b = second.lowercase()
        if (a == b) return 1.0
        val longest = max(a.length, b.length)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = min(substitution, min(previous[j] + 1, current[j - 1] + 1))
            }
            val swap = previous
            previous = current
            current = swap
        }
        return 1.0 - previous[b.length].toDouble() / longest
    }
}
