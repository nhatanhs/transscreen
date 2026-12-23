package com.screendialogue.translator.core

import kotlin.math.max
import kotlin.math.min

/** Hình chữ nhật thuần Kotlin để logic lõi chạy test được trên JVM. */
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    fun union(other: IntRect): IntRect = IntRect(
        min(left, other.left),
        min(top, other.top),
        max(right, other.right),
        max(bottom, other.bottom)
    )

    fun offset(dx: Int, dy: Int): IntRect = IntRect(left + dx, top + dy, right + dx, bottom + dy)

    fun intersects(other: IntRect): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

enum class OcrLanguage(
    val joinsWithoutSpace: Boolean,
    val englishName: String,
    val displayName: String
) {
    LATIN(false, "English or another Latin-script language", "Anh/Latin"),
    JAPANESE(true, "Japanese", "Tiếng Nhật"),
    CHINESE(true, "Chinese", "Tiếng Trung"),
    KOREAN(false, "Korean", "Tiếng Hàn")
}

enum class ReadingOrder(val displayName: String) {
    LEFT_TO_RIGHT("Trái sang Phải (game/web)"),
    RIGHT_TO_LEFT("Phải sang Trái (manga)")
}

data class OcrLine(val text: String, val bounds: IntRect)

data class OcrBlock(val lines: List<OcrLine>, val bounds: IntRect)

data class TextCluster(
    val text: String,
    val bounds: IntRect,
    val vertical: Boolean,
    val glyphSize: Int
)
