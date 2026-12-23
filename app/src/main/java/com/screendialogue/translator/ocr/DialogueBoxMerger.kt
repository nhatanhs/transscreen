package com.screendialogue.translator.ocr

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.screendialogue.translator.core.IntRect
import com.screendialogue.translator.core.OcrBlock
import com.screendialogue.translator.core.OcrLanguage
import com.screendialogue.translator.core.OcrLine
import com.screendialogue.translator.core.ReadingOrder
import com.screendialogue.translator.core.SpatialClusterer
import com.screendialogue.translator.core.TextRules
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.io.Closeable
import kotlin.math.max

/** Một khung thoại hoàn chỉnh, tọa độ theo toàn màn hình. */
data class DialogueBox(
    val id: Int,
    val text: String,
    val bounds: IntRect,
    val backgroundColor: Int,
    val vertical: Boolean,
    val glyphSize: Int
)

class DialogueBoxMerger : Closeable {

    private val mutex = Mutex()
    private var recognizer: TextRecognizer? = null
    private var recognizerLanguage: OcrLanguage? = null

    /**
     * OCR và gom cụm. [offsetX]/[offsetY] là góc trên trái của vùng đã cắt,
     * được cộng lại để ra tọa độ màn hình.
     */
    suspend fun recognize(
        bitmap: Bitmap,
        language: OcrLanguage,
        order: ReadingOrder,
        offsetX: Int,
        offsetY: Int
    ): List<DialogueBox> = mutex.withLock {
        val result = recognizerFor(language).process(InputImage.fromBitmap(bitmap, 0)).await()
        SpatialClusterer.cluster(toBlocks(result), language, order)
            .filterNot { TextRules.isJunk(it.text) }
            .mapIndexed { index, cluster ->
                DialogueBox(
                    id = index + 1,
                    text = cluster.text,
                    bounds = cluster.bounds.offset(offsetX, offsetY),
                    backgroundColor = borderColor(bitmap, cluster.bounds, cluster.glyphSize),
                    vertical = cluster.vertical,
                    glyphSize = cluster.glyphSize
                )
            }
    }

    private fun recognizerFor(language: OcrLanguage): TextRecognizer {
        recognizer?.let { if (recognizerLanguage == language) return it }
        recognizer?.close()
        val created = TextRecognition.getClient(
            when (language) {
                OcrLanguage.LATIN -> TextRecognizerOptions.DEFAULT_OPTIONS
                OcrLanguage.JAPANESE -> JapaneseTextRecognizerOptions.Builder().build()
                OcrLanguage.CHINESE -> ChineseTextRecognizerOptions.Builder().build()
                OcrLanguage.KOREAN -> KoreanTextRecognizerOptions.Builder().build()
            }
        )
        recognizer = created
        recognizerLanguage = language
        return created
    }

    private fun toBlocks(text: Text): List<OcrBlock> = text.textBlocks.mapNotNull { block ->
        val bounds = block.boundingBox ?: return@mapNotNull null
        val lines = block.lines.mapNotNull { line ->
            line.boundingBox?.let { OcrLine(line.text, it.toIntRect()) }
        }
        OcrBlock(lines, bounds.toIntRect())
    }

    private fun Rect.toIntRect() = IntRect(left, top, right, bottom)

    /** Màu trung bình dọc viền ngay bên ngoài khung chữ. */
    private fun borderColor(bitmap: Bitmap, bounds: IntRect, glyphSize: Int): Int {
        val pad = max(3, glyphSize / 4)
        val left = (bounds.left - pad).coerceIn(0, bitmap.width - 1)
        val right = (bounds.right + pad).coerceIn(0, bitmap.width - 1)
        val top = (bounds.top - pad).coerceIn(0, bitmap.height - 1)
        val bottom = (bounds.bottom + pad).coerceIn(0, bitmap.height - 1)

        var red = 0L
        var green = 0L
        var blue = 0L
        var count = 0
        fun sample(x: Int, y: Int) {
            val pixel = bitmap.getPixel(x, y)
            red += Color.red(pixel)
            green += Color.green(pixel)
            blue += Color.blue(pixel)
            count++
        }
        for (x in left..right step 4) {
            sample(x, top)
            sample(x, bottom)
        }
        for (y in top..bottom step 4) {
            sample(left, y)
            sample(right, y)
        }
        return Color.rgb((red / count).toInt(), (green / count).toInt(), (blue / count).toInt())
    }

    override fun close() {
        recognizer?.close()
        recognizer = null
        recognizerLanguage = null
    }
}
