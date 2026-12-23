package com.screendialogue.translator.core

/** Chỉ cho dịch khi chữ đã đứng yên qua hai chu kỳ quét liên tiếp. */
class TypewriterDebouncer(
    private val duplicateThreshold: Double = 0.90,
    private val stableThreshold: Double = 0.96
) {
    sealed class Decision {
        /** Không còn chữ: xóa lớp dịch. */
        object Clear : Decision()

        /** Gần như câu đã dịch: giữ nguyên. */
        object Skip : Decision()

        /** Chữ mới hoặc đang chạy: chờ chu kỳ sau xác nhận. */
        object Wait : Decision()

        /** Chữ đã đứng yên: gửi dịch. */
        object Translate : Decision()
    }

    private var lastTranslated: String? = null
    private var pending: String? = null

    @Synchronized
    fun onFrame(rawText: String): Decision {
        val text = TextRules.normalize(rawText)
        if (text.isEmpty()) {
            reset()
            return Decision.Clear
        }

        val last = lastTranslated
        // Câu dài có thể giống hơn 90% khi vẫn đang gõ thêm, nên chữ dài ra từ 3 ký tự không tính là trùng.
        if (last != null &&
            TextRules.similarity(text, last) > duplicateThreshold &&
            text.length - last.length < 3
        ) {
            pending = null
            return Decision.Skip
        }

        val previous = pending
        if (previous != null &&
            text.length - previous.length <= 1 &&
            TextRules.similarity(text, previous) >= stableThreshold
        ) {
            lastTranslated = text
            pending = null
            return Decision.Translate
        }

        // Lớp dịch sẽ bị xóa khi Wait, nên câu cũ không còn được coi là đang hiển thị.
        lastTranslated = null
        pending = text
        return Decision.Wait
    }

    @Synchronized
    fun reset() {
        lastTranslated = null
        pending = null
    }

    /** Cho phép dịch lại câu hiện tại (dịch lỗi, hoặc Gemini vừa hết cooldown). */
    @Synchronized
    fun forgetLast() {
        lastTranslated = null
    }
}
