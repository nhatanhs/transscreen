package com.screendialogue.translator.service

import android.os.SystemClock
import android.util.Log
import com.screendialogue.translator.core.TypewriterDebouncer
import com.screendialogue.translator.ocr.DialogueBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Vòng lặp quét vùng đã khóa và quyết định khi nào cần dịch. */
class AutoTranslateController(
    private val scope: CoroutineScope,
    private val intervalMs: () -> Long,
    private val recognize: suspend () -> List<DialogueBox>?,
    private val onClear: suspend () -> Unit,
    private val onTranslate: suspend (List<DialogueBox>) -> Unit
) {
    private val debouncer = TypewriterDebouncer()
    private var loop: Job? = null

    fun start() {
        stop()
        debouncer.reset()
        loop = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val started = SystemClock.elapsedRealtime()
                try {
                    tick()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("AutoTranslate", "Scan failed", e)
                }
                val spent = SystemClock.elapsedRealtime() - started
                delay((intervalMs() - spent).coerceAtLeast(100L))
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }

    /** Dịch lại câu đang hiển thị ở chu kỳ tới. */
    fun retranslate() = debouncer.forgetLast()

    private suspend fun tick() {
        val boxes = recognize() ?: return
        when (debouncer.onFrame(boxes.joinToString(" ") { it.text })) {
            TypewriterDebouncer.Decision.Clear,
            TypewriterDebouncer.Decision.Wait -> onClear()
            TypewriterDebouncer.Decision.Skip -> Unit
            TypewriterDebouncer.Decision.Translate -> onTranslate(boxes)
        }
    }
}
