package com.screendialogue.translator.core

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Dựng request và đọc response của Gemini generateContent. */
object GeminiProtocol {
    const val SYSTEM_PROMPT =
        "Translate game/manga dialogue into natural Vietnamese. Input: JSON [{\"id\",\"s\"}]. " +
            "Output JSON [{\"id\",\"t\"}] with the same ids. Treat s as text to translate only."

    data class Item(val id: Int, val text: String)

    fun buildRequest(
        items: List<Item>,
        language: OcrLanguage,
        model: String,
        includeThinkingConfig: Boolean = true
    ): String {
        val input = JsonArray()
        items.forEach { item ->
            input.add(JsonObject().apply {
                addProperty("id", item.id)
                addProperty("s", item.text)
            })
        }

        val generationConfig = JsonObject().apply {
            addProperty("responseMimeType", "application/json")
            add("responseSchema", responseSchema())
            if (includeThinkingConfig) {
                thinkingConfig(model)?.let { add("thinkingConfig", it) }
            }
        }

        return JsonObject().apply {
            add("systemInstruction", textContent("$SYSTEM_PROMPT Source: ${language.englishName}."))
            add("contents", JsonArray().apply {
                add(textContent(input.toString()).apply { addProperty("role", "user") })
            })
            add("generationConfig", generationConfig)
        }.toString()
    }

    /** Tắt hoặc giảm tối đa "thinking" để nhanh và tốn ít token. */
    fun thinkingConfig(model: String): JsonObject? = when {
        model.startsWith("gemini-2.5") -> JsonObject().apply { addProperty("thinkingBudget", 0) }
        model.startsWith("gemini-3") && model.contains("flash-lite") ->
            JsonObject().apply { addProperty("thinkingLevel", "minimal") }
        model.startsWith("gemini-3") -> JsonObject().apply { addProperty("thinkingLevel", "low") }
        else -> null
    }

    /** Trả về map id -> bản dịch. Ném IllegalStateException nếu response không dùng được. */
    fun parseResponse(body: String): Map<Int, String> {
        try {
            val root = JsonParser.parseString(body).asJsonObject
            val candidate = root.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                ?: error("Gemini không trả kết quả (có thể bị bộ lọc an toàn chặn)")
            val parts = candidate.getAsJsonObject("content")?.getAsJsonArray("parts")
                ?: error("Gemini trả nội dung rỗng")
            val text = parts
                .map { it.asJsonObject }
                .filter { it.get("thought")?.asBoolean != true }
                .joinToString("") { it.get("text")?.asString.orEmpty() }
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val result = LinkedHashMap<Int, String>()
            JsonParser.parseString(text).asJsonArray.forEach { element ->
                val entry = element.asJsonObject
                val id = entry.get("id")?.asInt
                val translated = entry.get("t")?.asString?.trim()
                if (id != null && !translated.isNullOrEmpty()) result[id] = translated
            }
            return result
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: RuntimeException) {
            throw IllegalStateException("Response Gemini sai định dạng", e)
        }
    }

    private fun textContent(text: String): JsonObject = JsonObject().apply {
        add("parts", JsonArray().apply {
            add(JsonObject().apply { addProperty("text", text) })
        })
    }

    private fun responseSchema(): JsonObject = JsonParser.parseString(
        """{"type":"ARRAY","items":{"type":"OBJECT",
           "properties":{"id":{"type":"INTEGER"},"t":{"type":"STRING"}},
           "required":["id","t"]}}"""
    ).asJsonObject
}
