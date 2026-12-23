package com.screendialogue.translator.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Display
import com.screendialogue.translator.core.IntRect
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * Giữ một VirtualDisplay mở suốt phiên (Android 14+ chỉ cho tạo một lần với mỗi lần cấp quyền).
 * Chỉ giữ Image mới nhất; việc đổi sang Bitmap chỉ làm khi cần chụp.
 */
class ScreenCaptureHelper(
    context: Context,
    private val projection: MediaProjection,
    private val onStopped: () -> Unit
) {
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val thread = HandlerThread("screen-capture").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Any()
    private val frames = AtomicLong(0)

    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var latestImage: Image? = null
    private var cachedBitmap: Bitmap? = null
    private var released = false

    var width = 0
        private set
    var height = 0
        private set

    val frameCount: Long get() = frames.get()

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            onStopped()
        }
    }

    fun start() {
        val metrics = displayMetrics()
        synchronized(lock) {
            width = metrics.widthPixels
            height = metrics.heightPixels
            val newReader = createReader(width, height)
            reader = newReader
            projection.registerCallback(projectionCallback, handler)
            virtualDisplay = projection.createVirtualDisplay(
                "ScreenDialogueTranslator",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface,
                null,
                handler
            )
        }
    }

    /** Gọi khi xoay màn hình. Trả về true nếu kích thước thay đổi. */
    fun resizeIfNeeded(): Boolean {
        val metrics = displayMetrics()
        synchronized(lock) {
            if (released || (metrics.widthPixels == width && metrics.heightPixels == height)) return false
            width = metrics.widthPixels
            height = metrics.heightPixels
            latestImage?.close()
            latestImage = null
            cachedBitmap = null
            val oldReader = reader
            val newReader = createReader(width, height)
            reader = newReader
            virtualDisplay?.resize(width, height, metrics.densityDpi)
            virtualDisplay?.setSurface(newReader.surface)
            oldReader?.setOnImageAvailableListener(null, null)
            oldReader?.close()
            return true
        }
    }

    /**
     * Trả về ảnh của [region] (hoặc cả màn hình). Nếu [waitForFrameAfter] khác null thì đợi ngắn
     * cho đến khi có frame mới hơn mốc đó (sau khi vừa ẩn lớp phủ).
     */
    suspend fun capture(region: IntRect?, waitForFrameAfter: Long?): Bitmap? {
        if (waitForFrameAfter != null) {
            withTimeoutOrNull(150) { while (frames.get() <= waitForFrameAfter) delay(8) }
        }
        if (frames.get() == 0L) {
            withTimeoutOrNull(1_000) { while (frames.get() == 0L) delay(16) }
        }
        synchronized(lock) {
            if (released) return null
            latestImage?.let { image ->
                cachedBitmap = image.use { toBitmap(it) }
                latestImage = null
            }
            // Màn hình đứng yên thì không có frame mới: dùng lại ảnh gần nhất.
            val full = cachedBitmap ?: return null
            return if (region == null) full else crop(full, region)
        }
    }

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            latestImage?.close()
            latestImage = null
            cachedBitmap = null
            virtualDisplay?.release()
            virtualDisplay = null
            reader?.setOnImageAvailableListener(null, null)
            reader?.close()
            reader = null
        }
        projection.unregisterCallback(projectionCallback)
        projection.stop()
        thread.quitSafely()
    }

    private fun createReader(w: Int, h: Int): ImageReader {
        val newReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        newReader.setOnImageAvailableListener({ source ->
            synchronized(lock) {
                if (released || source !== reader) return@synchronized
                val image = source.acquireLatestImage() ?: return@synchronized
                latestImage?.close()
                latestImage = image
                frames.incrementAndGet()
            }
        }, handler)
        return newReader
    }

    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val paddedWidth = rowStride / pixelStride
        var buffer: ByteBuffer = plane.buffer
        buffer.rewind()
        val needed = paddedWidth * pixelStride * image.height
        if (buffer.remaining() < needed) {
            // Một số máy không đệm hàng cuối.
            val complete = ByteBuffer.allocateDirect(needed)
            complete.put(buffer)
            complete.rewind()
            buffer = complete
        }
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (paddedWidth == image.width) return padded
        val result = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return result
    }

    private fun crop(source: Bitmap, region: IntRect): Bitmap? {
        val left = region.left.coerceIn(0, source.width)
        val top = region.top.coerceIn(0, source.height)
        val right = region.right.coerceIn(0, source.width)
        val bottom = region.bottom.coerceIn(0, source.height)
        // ML Kit yêu cầu ảnh tối thiểu 32x32.
        if (right - left < 32 || bottom - top < 32) return null
        return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
    }

    @Suppress("DEPRECATION")
    private fun displayMetrics(): DisplayMetrics = DisplayMetrics().also {
        displayManager.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }
}
