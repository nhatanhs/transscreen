package com.screendialogue.translator.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.hypot

/** Nút tròn nổi: kéo thả, chạm, chạm đúp và nhấn giữ. */
@SuppressLint("ViewConstructor")
class FloatingButtonView(
    context: Context,
    private val windowManager: WindowManager,
    private val onTap: () -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onLongPress: () -> Unit
) : TextView(context) {

    enum class State(val color: Int) {
        FULL_SCREEN(Color.WHITE),
        REGION_LOCKED(Color.parseColor("#FFFFD600")),
        AUTO_RUNNING(Color.parseColor("#FF00E676")),
        OFFLINE_FALLBACK(Color.parseColor("#FFFF1744"))
    }

    val sizePx: Int = dp(52f)

    val layoutParamsForWindow: WindowManager.LayoutParams = OverlayWindows.params(
        sizePx,
        sizePx,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    ).apply {
        x = 0
        y = dp(160f)
    }

    private val tapHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val ring = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor("#CC263238"))
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var longPressFired = false
    private var secondTap = false
    private var pendingTap: Runnable? = null

    private val longPressRunnable = Runnable {
        longPressFired = true
        secondTap = false
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLongPress()
    }

    init {
        text = "VI"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        gravity = Gravity.CENTER
        background = ring
        setState(State.FULL_SCREEN)
    }

    fun setState(state: State) {
        ring.setStroke(dp(4f), state.color)
        invalidate()
    }

    fun setBusy(busy: Boolean) {
        text = if (busy) "…" else "VI"
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val params = layoutParamsForWindow
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
                longPressFired = false
                secondTap = pendingTap != null
                pendingTap?.let(tapHandler::removeCallbacks)
                pendingTap = null
                tapHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && !longPressFired && hypot(dx, dy) > touchSlop) {
                    dragging = true
                    tapHandler.removeCallbacks(longPressRunnable)
                }
                if (dragging) {
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    keepOnScreen()
                }
            }
            MotionEvent.ACTION_UP -> {
                tapHandler.removeCallbacks(longPressRunnable)
                if (!dragging && !longPressFired) handleTap()
            }
            MotionEvent.ACTION_CANCEL -> tapHandler.removeCallbacks(longPressRunnable)
        }
        return true
    }

    private fun handleTap() {
        if (secondTap) {
            secondTap = false
            onDoubleTap()
            return
        }
        val tap = Runnable {
            pendingTap = null
            onTap()
        }
        pendingTap = tap
        tapHandler.postDelayed(tap, ViewConfiguration.getDoubleTapTimeout().toLong())
    }

    fun keepOnScreen() {
        if (!isAttachedToWindow) return
        val metrics = resources.displayMetrics
        val params = layoutParamsForWindow
        params.x = params.x.coerceIn(0, (metrics.widthPixels - sizePx).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (metrics.heightPixels - sizePx).coerceAtLeast(0))
        windowManager.updateViewLayout(this, params)
    }

    override fun onDetachedFromWindow() {
        tapHandler.removeCallbacksAndMessages(null)
        pendingTap = null
        super.onDetachedFromWindow()
    }

    /** Ẩn tạm bằng alpha để không phải layout lại cửa sổ khi chụp màn hình. */
    fun setHiddenForCapture(hidden: Boolean) {
        alpha = if (hidden) 0f else 1f
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics
    ).toInt()

    private companion object {
        const val LONG_PRESS_MS = 500L
    }
}
