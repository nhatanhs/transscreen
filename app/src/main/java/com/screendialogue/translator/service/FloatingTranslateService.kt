package com.screendialogue.translator.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.hardware.input.InputManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.screendialogue.translator.AppSettings
import com.screendialogue.translator.MainActivity
import com.screendialogue.translator.R
import com.screendialogue.translator.capture.ScreenCaptureHelper
import com.screendialogue.translator.core.IntRect
import com.screendialogue.translator.ocr.DialogueBox
import com.screendialogue.translator.overlay.DialogueOverlayView
import com.screendialogue.translator.overlay.FloatingButtonView
import com.screendialogue.translator.overlay.OverlayWindows
import com.screendialogue.translator.overlay.RegionSelectionOverlayView
import com.screendialogue.translator.translate.OcrAndTranslateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class FloatingTranslateService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Không cho hiện lớp dịch trong lúc đang ẩn nó để chụp. */
    private val screenMutex = Mutex()

    private lateinit var settings: AppSettings
    private lateinit var windowManager: WindowManager
    private lateinit var manager: OcrAndTranslateManager
    private lateinit var controller: AutoTranslateController

    private var capture: ScreenCaptureHelper? = null
    private var dialogueView: DialogueOverlayView? = null
    private var dialogueContainer: FrameLayout? = null
    private var dialogueParams: WindowManager.LayoutParams? = null
    private var button: FloatingButtonView? = null
    private var selectionView: RegionSelectionOverlayView? = null

    @Volatile
    private var selectedRegion: IntRect? = null
    private var isAutoMode = false
    private var autoPaused = false
    private var limitFallback = false

    private var translationJob: Job? = null
    private var cooldownJob: Job? = null
    private var lastError: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        windowManager = getSystemService(WindowManager::class.java)
        manager = OcrAndTranslateManager(settings)
        controller = AutoTranslateController(
            scope = scope,
            intervalMs = { settings.scanIntervalMs },
            recognize = { selectedRegion?.let { recognizeRegion(it) } },
            onClear = { withContext(Dispatchers.Main) { clearTranslation() } },
            onTranslate = { boxes -> withContext(Dispatchers.Main) { translateAuto(boxes) } }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Android 14+: phải có quyền chụp màn hình trước, rồi vào foreground, rồi mới lấy MediaProjection.
        startInForeground()
        if (capture != null) return START_NOT_STICKY

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val projection = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(resultCode, data) ?: error("MediaProjection null")
            val helper = ScreenCaptureHelper(this, projection) {
                scope.launch {
                    toast(getString(R.string.toast_projection_stopped))
                    stopSelf()
                }
            }
            capture = helper
            helper.start()
            addWindows()
            isRunning = true
        } catch (e: Exception) {
            Log.e(TAG, "Cannot start", e)
            toast("Không khởi động được: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---- Cửa sổ ----

    private fun addWindows() {
        val helper = capture ?: return
        val view = DialogueOverlayView(this).apply {
            onDismiss = { clearTranslation() }
        }
        val container = FrameLayout(this).apply {
            addView(view)
            visibility = View.GONE
        }
        val params = OverlayWindows.params(
            helper.width,
            helper.height,
            OverlayWindows.FULL_SCREEN_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        windowManager.addView(container, params)
        dialogueView = view
        dialogueContainer = container
        dialogueParams = params
        addButton()
    }

    /** Thêm sau cùng để nút luôn nằm trên lớp dịch. */
    private fun addButton() {
        val view = FloatingButtonView(
            context = this,
            windowManager = windowManager,
            onTap = ::handleTap,
            onDoubleTap = ::handleDoubleTap,
            onLongPress = ::handleLongPress
        )
        windowManager.addView(view, view.layoutParamsForWindow)
        button = view
        updateButtonState()
    }

    private fun showTranslation(outcome: OcrAndTranslateManager.Outcome) {
        val view = dialogueView ?: return
        val container = dialogueContainer ?: return
        val params = dialogueParams ?: return
        val helper = capture ?: return

        handleFallbackState(outcome)
        if (outcome.boxes.isEmpty()) {
            clearTranslation()
            return
        }

        // Auto: chạm xuyên qua. Android 12+ chỉ cho xuyên qua khi độ đục <= mức hệ thống (0.8).
        var flags = OverlayWindows.FULL_SCREEN_FLAGS
        var alpha = 1f
        if (isAutoMode) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alpha = getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
            }
        }
        params.flags = flags
        params.alpha = alpha
        params.width = helper.width
        params.height = helper.height
        view.setBoxes(outcome.boxes, helper.width, helper.height)
        view.visibility = View.VISIBLE
        container.visibility = View.VISIBLE
        windowManager.updateViewLayout(container, params)
    }

    private fun clearTranslationViews() {
        val container = dialogueContainer ?: return
        val params = dialogueParams ?: return
        dialogueView?.clear()
        if (container.visibility == View.GONE) return
        container.visibility = View.GONE
        params.flags = OverlayWindows.FULL_SCREEN_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        windowManager.updateViewLayout(container, params)
    }

    /** Hủy request đang chờ và ẩn lớp dịch. */
    private fun clearTranslation() {
        translationJob?.cancel()
        translationJob = null
        button?.setBusy(false)
        clearTranslationViews()
    }

    // ---- Cử chỉ ----

    private fun handleTap() {
        if (selectionView != null) return
        if (isAutoMode) {
            autoPaused = !autoPaused
            if (autoPaused) {
                controller.stop()
                clearTranslation()
                toast(getString(R.string.toast_auto_paused))
            } else {
                controller.start()
                toast(getString(R.string.toast_auto_resumed))
            }
            updateButtonState()
        } else {
            translateOnce()
        }
    }

    private fun handleDoubleTap() {
        if (selectionView != null) return
        resetToFullScreen()
        toast(getString(R.string.toast_reset))
    }

    private fun handleLongPress() {
        if (selectionView != null) return
        controller.stop()
        clearTranslation()
        val helper = capture ?: return
        val view = RegionSelectionOverlayView(
            context = this,
            onManual = { region ->
                closeSelection()
                isAutoMode = false
                autoPaused = false
                selectedRegion = region
                updateButtonState()
                translateOnce()
            },
            onAuto = { region ->
                closeSelection()
                selectedRegion = region
                isAutoMode = true
                autoPaused = false
                updateButtonState()
                controller.start()
            },
            onCancel = {
                closeSelection()
                if (isAutoMode && !autoPaused) controller.start()
            }
        )
        windowManager.addView(
            view,
            OverlayWindows.params(helper.width, helper.height, OverlayWindows.FULL_SCREEN_FLAGS)
        )
        selectionView = view
        button?.visibility = View.GONE
    }

    private fun closeSelection() {
        selectionView?.let { windowManager.removeView(it) }
        selectionView = null
        button?.visibility = View.VISIBLE
    }

    private fun resetToFullScreen() {
        controller.stop()
        isAutoMode = false
        autoPaused = false
        selectedRegion = null
        cooldownJob?.cancel()
        limitFallback = false
        clearTranslation()
        updateButtonState()
    }

    // ---- Chụp, OCR, dịch ----

    private fun translateOnce() {
        translationJob?.cancel()
        translationJob = scope.launch {
            button?.setBusy(true)
            try {
                val region = selectedRegion
                val boxes = withContext(Dispatchers.IO) { recognizeRegion(region) }
                if (boxes.isNullOrEmpty()) {
                    clearTranslationViews()
                    toast(getString(R.string.toast_no_text))
                } else {
                    val outcome = withContext(Dispatchers.IO) { manager.translate(boxes) }
                    screenMutex.withLock { showTranslation(outcome) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Translate failed", e)
                toast("Lỗi dịch: ${e.message}")
            } finally {
                button?.setBusy(false)
            }
        }
    }

    private fun translateAuto(boxes: List<DialogueBox>) {
        if (!isAutoMode || autoPaused) return
        translationJob?.cancel()
        translationJob = scope.launch {
            button?.setBusy(true)
            try {
                val outcome = withContext(Dispatchers.IO) { manager.translate(boxes) }
                screenMutex.withLock { showTranslation(outcome) }
                button?.setBusy(false)
                if (outcome.boxes.isEmpty() && outcome.error != null) {
                    delay(RETRY_AFTER_ERROR_MS)
                    controller.retranslate()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Auto translate failed", e)
                delay(RETRY_AFTER_ERROR_MS)
                controller.retranslate()
            } finally {
                button?.setBusy(false)
            }
        }
    }

    /** Ẩn lớp dịch, đợi màn hình vẽ lại, chụp một frame rồi hiện lại ngay; sau đó OCR. */
    private suspend fun recognizeRegion(region: IntRect?): List<DialogueBox>? {
        val helper = capture ?: return null
        val bitmap = screenMutex.withLock { captureWithoutOverlay(helper, region) } ?: return null
        return withContext(Dispatchers.IO) {
            manager.recognize(
                bitmap,
                region?.left?.coerceAtLeast(0) ?: 0,
                region?.top?.coerceAtLeast(0) ?: 0
            )
        }
    }

    private suspend fun captureWithoutOverlay(helper: ScreenCaptureHelper, region: IntRect?): Bitmap? {
        var hidOverlay = false
        var hidButton = false
        try {
            val marker = withContext(Dispatchers.Main) {
                val before = helper.frameCount
                val view = dialogueView
                if (view != null && view.hasContent && dialogueContainer?.visibility == View.VISIBLE) {
                    view.visibility = View.INVISIBLE
                    hidOverlay = true
                }
                val floating = button
                if (floating != null && overlapsButton(floating, region)) {
                    floating.setHiddenForCapture(true)
                    hidButton = true
                }
                awaitFrame()
                if (hidOverlay || hidButton) before else null
            }
            delay(HIDE_SETTLE_MS)
            return withContext(Dispatchers.IO) { helper.capture(region, marker) }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                if (hidOverlay) dialogueView?.visibility = View.VISIBLE
                if (hidButton) button?.setHiddenForCapture(false)
            }
        }
    }

    private fun overlapsButton(view: FloatingButtonView, region: IntRect?): Boolean {
        if (region == null) return true
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val bounds = IntRect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        return bounds.intersects(region)
    }

    // ---- Trạng thái ----

    private fun handleFallbackState(outcome: OcrAndTranslateManager.Outcome) {
        val error = outcome.error
        if (error != null && error != lastError) toast(error)
        lastError = error

        val remaining = outcome.limitRemainingMs
        cooldownJob?.cancel()
        limitFallback = remaining != null
        if (remaining != null) {
            cooldownJob = scope.launch {
                delay(remaining + 500)
                limitFallback = false
                updateButtonState()
                controller.retranslate()
            }
        }
        updateButtonState()
    }

    private fun updateButtonState() {
        button?.setState(
            when {
                limitFallback -> FloatingButtonView.State.OFFLINE_FALLBACK
                isAutoMode && !autoPaused -> FloatingButtonView.State.AUTO_RUNNING
                selectedRegion != null -> FloatingButtonView.State.REGION_LOCKED
                else -> FloatingButtonView.State.FULL_SCREEN
            }
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val helper = capture ?: return
        if (!helper.resizeIfNeeded()) return
        // Xoay màn hình làm tọa độ vùng đã khóa không còn đúng.
        val hadRegion = selectedRegion != null
        closeSelection()
        resetToFullScreen()
        dialogueParams?.let { params ->
            params.width = helper.width
            params.height = helper.height
            dialogueContainer?.let { windowManager.updateViewLayout(it, params) }
        }
        button?.keepOnScreen()
        if (hadRegion) toast(getString(R.string.toast_rotated))
    }

    // ---- Foreground ----

    private fun startInForeground() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, stopIntent(this), PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_translate)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop_service), stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        isRunning = false
        controller.stop()
        scope.cancel()
        listOfNotNull(selectionView, button, dialogueContainer).forEach { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        selectionView = null
        button = null
        dialogueContainer = null
        dialogueView = null
        capture?.release()
        capture = null
        manager.close()
        super.onDestroy()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "FloatingTranslate"
        private const val CHANNEL_ID = "screen_translate"
        private const val NOTIFICATION_ID = 1001
        private const val HIDE_SETTLE_MS = 40L
        private const val RETRY_AFTER_ERROR_MS = 10_000L
        private const val ACTION_START = "com.screendialogue.translator.START"
        private const val ACTION_STOP = "com.screendialogue.translator.STOP"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"

        @Volatile
        var isRunning = false
            private set

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, FloatingTranslateService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)

        fun stopIntent(context: Context): Intent =
            Intent(context, FloatingTranslateService::class.java).setAction(ACTION_STOP)
    }
}
