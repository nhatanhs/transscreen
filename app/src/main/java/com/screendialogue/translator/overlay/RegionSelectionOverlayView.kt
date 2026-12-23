package com.screendialogue.translator.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.screendialogue.translator.R
import com.screendialogue.translator.core.IntRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class RegionSelectionOverlayView(
    context: Context,
    private val onManual: (IntRect) -> Unit,
    private val onAuto: (IntRect) -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private val dimColor = Color.parseColor("#80000000")
    private val clearPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f).toFloat()
        color = Color.parseColor("#FF40C4FF")
        setShadowLayer(dp(6f).toFloat(), 0f, 0f, color)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(16f).toFloat()
        textAlign = Paint.Align.CENTER
    }

    private val location = IntArray(2)
    private val selection = RectF()
    private var startX = 0f
    private var startY = 0f

    private val manualButton = actionButton(R.string.region_manual) { region()?.let(onManual) }
    private val autoButton = actionButton(R.string.region_auto) { region()?.let(onAuto) }
    private val cancelButton = actionButton(R.string.region_cancel) { onCancel() }

    private val buttonBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(manualButton)
        addView(autoButton)
        addView(cancelButton)
    }

    init {
        setWillNotDraw(false)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        addView(buttonBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        setButtonsEnabled(false)
    }

    /** Vùng đã chọn theo tọa độ màn hình, null nếu quá nhỏ. */
    private fun region(): IntRect? {
        if (selection.width() < dp(32f) || selection.height() < dp(24f)) return null
        return IntRect(
            selection.left.toInt(),
            selection.top.toInt(),
            selection.right.toInt(),
            selection.bottom.toInt()
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        positionButtons()
    }

    /** Đặt thanh nút ngay dưới khung; hết chỗ thì đặt phía trên hoặc trong khung. */
    private fun positionButtons() {
        if (width == 0) return
        getLocationOnScreen(location)
        val barWidth = buttonBar.measuredWidth
        val barHeight = buttonBar.measuredHeight
        val margin = dp(8f)
        val x: Int
        val y: Int
        if (region() == null) {
            x = (width - barWidth) / 2
            y = height - barHeight - dp(48f)
        } else {
            val top = (selection.top - location[1]).toInt()
            val bottom = (selection.bottom - location[1]).toInt()
            x = ((selection.centerX() - location[0]).toInt() - barWidth / 2)
            y = when {
                bottom + margin + barHeight <= height -> bottom + margin
                top - margin - barHeight >= 0 -> top - margin - barHeight
                else -> bottom - barHeight - margin
            }
        }
        val clampedX = x.coerceIn(0, max(0, width - barWidth))
        val clampedY = y.coerceIn(0, max(0, height - barHeight))
        buttonBar.layout(clampedX, clampedY, clampedX + barWidth, clampedY + barHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        getLocationOnScreen(location)
        canvas.drawColor(dimColor)
        if (selection.isEmpty) {
            canvas.drawText(
                context.getString(R.string.region_hint),
                width / 2f,
                height / 3f,
                hintPaint
            )
            return
        }
        canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        val radius = dp(8f).toFloat()
        canvas.drawRoundRect(selection, radius, radius, clearPaint)
        canvas.drawRoundRect(selection, radius, radius, borderPaint)
        canvas.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.rawX
        val y = event.rawY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = x
                startY = y
                selection.setEmpty()
                buttonBar.visibility = View.INVISIBLE
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(x - startX) > 1 && abs(y - startY) > 1) {
                    selection.set(min(startX, x), min(startY, y), max(startX, x), max(startY, y))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (region() == null) selection.setEmpty()
                setButtonsEnabled(region() != null)
                buttonBar.visibility = View.VISIBLE
                requestLayout()
                invalidate()
            }
        }
        return true
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        manualButton.isEnabled = enabled
        autoButton.isEnabled = enabled
        manualButton.alpha = if (enabled) 1f else 0.4f
        autoButton.alpha = if (enabled) 1f else 0.4f
    }

    private fun actionButton(textRes: Int, action: () -> Unit): Button =
        Button(context).apply {
            setText(textRes)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            stateListAnimator = null
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10f), 0, dp(10f), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(Color.parseColor("#F0263238"))
                setStroke(dp(1f), Color.parseColor("#FF40C4FF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(44f)
            ).apply { marginStart = dp(3f); marginEnd = dp(3f) }
            setOnClickListener { action() }
        }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics
    ).toInt()
}
