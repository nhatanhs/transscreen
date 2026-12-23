package com.screendialogue.translator.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.screendialogue.translator.core.FontFitter
import com.screendialogue.translator.core.IntRect
import kotlin.math.max
import kotlin.math.min

/** Một khung đã dịch, tọa độ theo toàn màn hình. */
data class TranslatedBox(
    val bounds: IntRect,
    val text: String,
    val backgroundColor: Int,
    val vertical: Boolean,
    val glyphSize: Int
)

class DialogueOverlayView(context: Context) : View(context) {

    private class Prepared(val rect: RectF, val layout: StaticLayout, val fill: Int)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val location = IntArray(2)
    private var prepared: List<Prepared> = emptyList()

    var onDismiss: (() -> Unit)? = null

    val hasContent: Boolean get() = prepared.isNotEmpty()

    /** Tính sẵn toàn bộ StaticLayout ở đây để onDraw chỉ việc vẽ. */
    fun setBoxes(boxes: List<TranslatedBox>, screenWidth: Int, screenHeight: Int) {
        prepared = boxes.map { prepare(it, screenWidth, screenHeight) }
        invalidate()
    }

    fun clear() {
        if (prepared.isEmpty()) return
        prepared = emptyList()
        invalidate()
    }

    private fun prepare(box: TranslatedBox, screenWidth: Int, screenHeight: Int): Prepared {
        val padding = dp(4f)
        var width = box.bounds.width + padding * 2
        val height = box.bounds.height + padding * 2
        // Cột chữ dọc quá hẹp cho tiếng Việt viết ngang nên nới rộng ra hai bên.
        if (box.vertical) width = max(width, min((height * 0.8f).toInt(), (screenWidth * 0.45f).toInt()))
        width = max(width, dp(72f)).coerceAtMost(screenWidth)

        val left = (box.bounds.centerX - width / 2).coerceIn(0, screenWidth - width)
        val textWidth = max(1, width - padding * 2)
        val textHeight = max(1, height - padding * 2)

        val minSize = sp(9f)
        val upper = if (box.vertical) box.glyphSize else (box.glyphSize * 1.15f).toInt()
        val maxSize = max(minSize, min(upper, sp(36f)))
        val words = box.text.split(Regex("\\s+"))

        val size = FontFitter.largestFitting(minSize, maxSize) { candidate ->
            val paint = textPaint(candidate, box.backgroundColor)
            words.all { paint.measureText(it) <= textWidth } &&
                buildLayout(box.text, paint, textWidth).height <= textHeight
        } ?: minSize

        val layout = buildLayout(box.text, textPaint(size, box.backgroundColor), textWidth)
        val finalHeight = max(height, layout.height + padding * 2)
        val top = (box.bounds.top - padding).coerceIn(0, max(0, screenHeight - finalHeight))
        val rect = RectF(
            left.toFloat(),
            top.toFloat(),
            (left + width).toFloat(),
            (top + finalHeight).toFloat()
        )
        return Prepared(rect, layout, box.backgroundColor or Color.BLACK)
    }

    private fun textPaint(sizePx: Int, background: Int): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx.toFloat()
            // 0.179 là điểm mà chữ đen và chữ trắng có độ tương phản bằng nhau.
            color = if (ColorUtils.calculateLuminance(background or Color.BLACK) > 0.179) {
                Color.BLACK
            } else {
                Color.WHITE
            }
        }

    private fun buildLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(true)
            .build()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Trừ vị trí thật của view (status bar, tai thỏ) để tọa độ OCR khớp màn hình.
        getLocationOnScreen(location)
        canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        val radius = dp(8f).toFloat()
        for (item in prepared) {
            fillPaint.color = item.fill
            canvas.drawRoundRect(item.rect, radius, radius, fillPaint)
            canvas.save()
            canvas.translate(
                item.rect.left + (item.rect.width() - item.layout.width) / 2f,
                item.rect.top + (item.rect.height() - item.layout.height) / 2f
            )
            item.layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) onDismiss?.invoke()
        return true
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics
    ).toInt()

    private fun sp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics
    ).toInt()
}
