package com.screendialogue.translator.core

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {

    private fun block(text: String, left: Int, top: Int, right: Int, bottom: Int): OcrBlock {
        val rect = IntRect(left, top, right, bottom)
        return OcrBlock(listOf(OcrLine(text, rect)), rect)
    }

    // ---- TextRules ----

    @Test
    fun junkFilterDropsNumbersSymbolsAndSingleLatinLetters() {
        assertTrue(TextRules.isJunk("12:45"))
        assertTrue(TextRules.isJunk("***"))
        assertTrue(TextRules.isJunk("A"))
        assertTrue(TextRules.isJunk("  "))
        assertFalse(TextRules.isJunk("OK"))
        assertFalse(TextRules.isJunk("何"))
        assertFalse(TextRules.isJunk("네"))
    }

    @Test
    fun similarityIgnoresCaseAndMeasuresEdits() {
        assertEquals(1.0, TextRules.similarity("Hello", "hello"), 0.0001)
        assertEquals(0.8, TextRules.similarity("abcde", "abcdX"), 0.0001)
        assertEquals(0.0, TextRules.similarity("", "abc"), 0.0001)
    }

    // ---- SpatialClusterer ----

    @Test
    fun linesOfOneBubbleMergeAndSeparateBubblesStayApart() {
        val result = SpatialClusterer.cluster(
            listOf(
                block("are you?", 100, 132, 260, 160),
                block("Hello, how", 100, 100, 300, 128),
                block("Fine.", 100, 500, 200, 528)
            ),
            OcrLanguage.LATIN,
            ReadingOrder.LEFT_TO_RIGHT
        )
        assertEquals(listOf("Hello, how are you?", "Fine."), result.map { it.text })
        assertEquals(IntRect(100, 100, 300, 160), result[0].bounds)
    }

    @Test
    fun mangaOrderReadsRightBubbleFirst() {
        val blocks = listOf(
            block("left", 50, 100, 150, 130),
            block("right", 700, 110, 800, 140)
        )
        val rtl = SpatialClusterer.cluster(blocks, OcrLanguage.LATIN, ReadingOrder.RIGHT_TO_LEFT)
        val ltr = SpatialClusterer.cluster(blocks, OcrLanguage.LATIN, ReadingOrder.LEFT_TO_RIGHT)
        assertEquals(listOf("right", "left"), rtl.map { it.text })
        assertEquals(listOf("left", "right"), ltr.map { it.text })
    }

    @Test
    fun verticalJapaneseColumnsJoinRightToLeftWithoutSpaces() {
        val result = SpatialClusterer.cluster(
            listOf(
                block("元気ですか", 100, 100, 130, 260),
                block("こんにちは", 140, 100, 170, 260)
            ),
            OcrLanguage.JAPANESE,
            ReadingOrder.RIGHT_TO_LEFT
        )
        assertEquals(1, result.size)
        assertTrue(result[0].vertical)
        assertEquals("こんにちは元気ですか", result[0].text)
    }

    @Test
    fun veryDifferentFontSizesAreNotMerged() {
        val result = SpatialClusterer.cluster(
            listOf(
                block("TITLE", 100, 0, 500, 90),
                block("small print", 100, 100, 300, 120)
            ),
            OcrLanguage.LATIN,
            ReadingOrder.LEFT_TO_RIGHT
        )
        assertEquals(2, result.size)
    }

    // ---- TypewriterDebouncer ----

    @Test
    fun typewriterTextIsSentOnlyOnceAfterItStopsGrowing() {
        val debouncer = TypewriterDebouncer()
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("I have been wai"))
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("I have been waiting for y"))
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("I have been waiting for you."))
        assertEquals(TypewriterDebouncer.Decision.Translate, debouncer.onFrame("I have been waiting for you."))
        assertEquals(TypewriterDebouncer.Decision.Skip, debouncer.onFrame("I have been waiting for you."))
        assertEquals(TypewriterDebouncer.Decision.Skip, debouncer.onFrame("I have been waiting for you,"))
        assertEquals(TypewriterDebouncer.Decision.Clear, debouncer.onFrame("   "))
    }

    @Test
    fun longSentenceThatKeepsGrowingIsNotTreatedAsDuplicate() {
        val debouncer = TypewriterDebouncer()
        val partial = "The kingdom has been at peace for a hundred long years"
        debouncer.onFrame(partial)
        assertEquals(TypewriterDebouncer.Decision.Translate, debouncer.onFrame(partial))
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("$partial now"))
        assertEquals(TypewriterDebouncer.Decision.Translate, debouncer.onFrame("$partial now"))
    }

    @Test
    fun textThatReturnsAfterAFlickerIsSentAgain() {
        val debouncer = TypewriterDebouncer()
        debouncer.onFrame("Open the gate")
        assertEquals(TypewriterDebouncer.Decision.Translate, debouncer.onFrame("Open the gate"))
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("zzzz qqqq"))
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("Open the gate"))
        assertEquals(TypewriterDebouncer.Decision.Translate, debouncer.onFrame("Open the gate"))
    }

    @Test
    fun forgetLastAllowsRetry() {
        val debouncer = TypewriterDebouncer()
        debouncer.onFrame("Good morning")
        debouncer.onFrame("Good morning")
        debouncer.forgetLast()
        assertEquals(TypewriterDebouncer.Decision.Wait, debouncer.onFrame("Good morning"))
        assertEquals(TypewriterDebouncer.Decision.Translate, debouncer.onFrame("Good morning"))
    }

    // ---- ApiKeyPool ----

    @Test
    fun rateLimitedKeyRotatesAndReturnsAfterCooldown() {
        var now = 0L
        val pool = ApiKeyPool(cooldownMs = 60_000, clock = { now })
        pool.setKeys(listOf(" k1 ", "", "k2", "k1"))
        assertEquals(2, pool.size)
        assertEquals("k1", pool.current())
        pool.markRateLimited("k1")
        assertEquals("k2", pool.current())
        assertNull(pool.rateLimitRemainingMs())
        now = 10_000
        pool.markRateLimited("k2")
        assertNull(pool.current())
        assertEquals(50_000L, pool.rateLimitRemainingMs())
        now = 60_000
        assertEquals("k1", pool.current())
        assertNull(pool.rateLimitRemainingMs())
    }

    @Test
    fun rejectedKeysAloneDoNotCountAsRateLimit() {
        val pool = ApiKeyPool(clock = { 0L })
        pool.setKeys(listOf("bad"))
        pool.markRejected("bad")
        assertNull(pool.current())
        assertNull(pool.rateLimitRemainingMs())
    }

    // ---- RequestGate ----

    @Test
    fun gateSpacesCallsAndCancelledWaiterDoesNotTakeASlot() = runBlocking {
        val clock = { System.nanoTime() / 1_000_000 }
        val gate = RequestGate(minIntervalMs = 200, clock = clock)
        val start = clock()
        gate.awaitTurn()
        val stale = launch { gate.awaitTurn() }
        delay(50)
        stale.cancelAndJoin()
        gate.awaitTurn()
        val elapsed = clock() - start
        assertTrue("elapsed=$elapsed", elapsed in 190..380)
    }

    // ---- GeminiProtocol ----

    @Test
    fun requestCarriesIdsAndModelSpecificThinkingConfig() {
        val items = listOf(GeminiProtocol.Item(1, "He said \"hi\""), GeminiProtocol.Item(2, "はい"))
        val body = GeminiProtocol.buildRequest(items, OcrLanguage.JAPANESE, "gemini-3.5-flash-lite")
        assertTrue(body.contains("\"responseMimeType\":\"application/json\""))
        assertTrue(body.contains("\"thinkingLevel\":\"minimal\""))
        assertTrue(body.contains("はい"))
        assertFalse(body.contains("temperature"))
        val old = GeminiProtocol.buildRequest(items, OcrLanguage.JAPANESE, "gemini-2.5-flash-lite")
        assertTrue(old.contains("\"thinkingBudget\":0"))
        val retry = GeminiProtocol.buildRequest(items, OcrLanguage.JAPANESE, "gemini-2.5-flash-lite", false)
        assertFalse(retry.contains("thinkingConfig"))
    }

    @Test
    fun responseParsingSkipsThoughtsAndFences() {
        val body = """{"candidates":[{"content":{"parts":[
            {"text":"thinking...","thought":true},
            {"text":"```json\n[{\"id\":2,\"t\":\"Vâng\"},{\"id\":1,\"t\":\"Chào\"}]\n```"}
        ]}}]}"""
        val parsed = GeminiProtocol.parseResponse(body)
        assertEquals("Chào", parsed[1])
        assertEquals("Vâng", parsed[2])
    }

    @Test(expected = IllegalStateException::class)
    fun blockedResponseThrows() {
        GeminiProtocol.parseResponse("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
    }

    @Test(expected = IllegalStateException::class)
    fun malformedResponseThrows() {
        GeminiProtocol.parseResponse("""{"candidates":[{"content":{"parts":[{"text":"not json"}]}}]}""")
    }

    // ---- FontFitter ----

    @Test
    fun binarySearchFindsLargestFittingSize() {
        assertNotNull(FontFitter.largestFitting(8, 40) { it <= 23 })
        assertEquals(23, FontFitter.largestFitting(8, 40) { it <= 23 })
        assertEquals(40, FontFitter.largestFitting(8, 40) { true })
        assertNull(FontFitter.largestFitting(8, 40) { false })
    }
}
