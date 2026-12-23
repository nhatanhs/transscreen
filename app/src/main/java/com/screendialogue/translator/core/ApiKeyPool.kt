package com.screendialogue.translator.core

/** Xoay vòng API key, tạm loại key bị 429 hoặc bị từ chối. */
class ApiKeyPool(
    private val cooldownMs: Long = 60_000L,
    private val clock: () -> Long
) {
    private class Block(val until: Long, val rateLimited: Boolean)

    private var keys: List<String> = emptyList()
    private val blocks = HashMap<String, Block>()
    private var cursor = 0

    @Synchronized
    fun setKeys(newKeys: List<String>) {
        val cleaned = newKeys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned == keys) return
        keys = cleaned
        cursor = 0
        blocks.keys.retainAll(cleaned.toSet())
    }

    @get:Synchronized
    val size: Int get() = keys.size

    /** Key dùng được tiếp theo, hoặc null nếu tất cả đang cooldown. */
    @Synchronized
    fun current(): String? {
        val now = clock()
        for (step in keys.indices) {
            val index = (cursor + step) % keys.size
            val block = blocks[keys[index]]
            if (block == null || block.until <= now) {
                cursor = index
                return keys[index]
            }
        }
        return null
    }

    @Synchronized
    fun markRateLimited(key: String) = block(key, rateLimited = true)

    @Synchronized
    fun markRejected(key: String) = block(key, rateLimited = false)

    /** Thời gian còn lại nếu mọi key đang bị chặn và có ít nhất một key bị 429, ngược lại null. */
    @Synchronized
    fun rateLimitRemainingMs(): Long? {
        if (keys.isEmpty()) return null
        val now = clock()
        val active = keys.map { key -> blocks[key]?.takeIf { it.until > now } }
        if (active.any { it == null }) return null
        val blocked = active.filterNotNull()
        if (blocked.none { it.rateLimited }) return null
        return blocked.minOf { it.until } - now
    }

    private fun block(key: String, rateLimited: Boolean) {
        blocks[key] = Block(clock() + cooldownMs, rateLimited)
        val index = keys.indexOf(key)
        if (index >= 0) cursor = (index + 1) % keys.size
    }
}
