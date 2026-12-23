package com.screendialogue.translator.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Giãn cách tối thiểu giữa hai request. Request bị hủy khi đang chờ thì không chiếm lượt. */
class RequestGate(
    private val minIntervalMs: Long = 2_000L,
    private val clock: () -> Long
) {
    private val mutex = Mutex()

    @Volatile
    private var lastStart: Long? = null

    suspend fun awaitTurn() {
        mutex.withLock {
            val last = lastStart
            if (last != null) {
                val wait = last + minIntervalMs - clock()
                if (wait > 0) delay(wait)
            }
            lastStart = clock()
        }
    }

    /** Ghi nhận một lần gọi gửi ngay (thử lại bằng key kế tiếp). */
    fun markCall() {
        lastStart = clock()
    }
}
