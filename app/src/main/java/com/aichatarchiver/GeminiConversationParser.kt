package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import org.jsoup.Jsoup

class GeminiConversationParser : ConversationParser {
    fun parseShareResponse(response: String): Conversation? {
        val payload = response.lineSequence()
            .filter { it.startsWith('[') }
            .mapNotNull(::parseArray)
            .flatMap { it.asSequence() }
            .mapNotNull { it as? JsonArray }
            .firstOrNull { it.text(0) == "wrb.fr" && it.text(1) == SHARE_RPC }
            ?.text(2)?.let(::parseArray) ?: return null
        val share = payload.array(0) ?: return null
        val turns = share.array(1) ?: return null
        val title = share.array(2)?.text(1)?.takeIf(String::isNotBlank) ?: "Gemini sohbeti"
        var incomplete = false
        var mediaMessageCount = 0
        val messages = buildList {
            for (element in turns) {
                val turn = element as? JsonArray
                val prompt = turn?.array(2)?.array(0)
                val user = prompt?.text(0)
                val hasAttachments = prompt?.array(4)?.isEmpty == false
                if (hasAttachments) {
                    mediaMessageCount++
                    val note = "*[Dosya veya görsel arşive eklenmedi.]*"
                    val text = user?.takeIf(String::isNotBlank)?.let { "$it\n\n$note" } ?: note
                    add(Message(Role.USER, text))
                } else if (user.isNullOrBlank()) {
                    incomplete = true
                } else {
                    add(Message(Role.USER, user))
                }
                val responseData = turn?.array(3)
                val candidates = responseData?.array(0)
                val selectedId = responseData?.text(3)
                val selected = if (selectedId == null) candidates?.singleOrNull() as? JsonArray else {
                    candidates?.mapNotNull { it as? JsonArray }?.firstOrNull { it.text(0) == selectedId }
                }
                val parts = selected?.array(1)
                val assistant = parts?.mapNotNull { it.asText() }?.joinToString("\n\n")
                if (assistant.isNullOrBlank() || parts?.any { it.asText() == null } == true) incomplete = true
                if (!assistant.isNullOrBlank()) add(Message(Role.ASSISTANT, assistant))
            }
        }
        return Conversation(title, messages, incomplete, mediaMessageCount)
    }

    private fun parseArray(value: String): JsonArray? =
        runCatching { JsonParser.parseString(value) as? JsonArray }.getOrNull()

    private fun JsonArray.element(index: Int): JsonElement? = if (index < size()) get(index) else null
    private fun JsonArray.array(index: Int): JsonArray? = element(index) as? JsonArray
    private fun JsonArray.text(index: Int): String? = element(index)?.asText()
    private fun JsonElement.asText(): String? = if (isJsonPrimitive && asJsonPrimitive.isString) asString else null

    internal companion object { const val SHARE_RPC = "ujx1Bf" }

    override fun parse(html: String): Conversation {
        val document = Jsoup.parse(html, "https://gemini.google.com/")
        val title = document.selectFirst("meta[property=og:title]")?.attr("content")
            ?.removePrefix("Gemini - ")?.takeIf(String::isNotBlank) ?: "Gemini sohbeti"
        val selectors = "user-query, model-response, [data-message-author-role=user], " +
            "[data-message-author-role=assistant], .user-query, .model-response"
        var incomplete = false
        val messages = document.select(selectors).filter { element ->
            element.parents().none { it.`is`(selectors) }
        }.mapNotNull { element ->
            val role = if (element.`is`("user-query, .user-query, [data-message-author-role=user]")) {
                Role.USER
            } else Role.ASSISTANT
            val body = when (role) {
                Role.USER -> element.selectFirst(".query-text, .user-query-text")
                Role.ASSISTANT -> element.selectFirst("message-content, .markdown, .model-response-text")
            } ?: element
            if (element.selectFirst("img, video, audio, .attachment, [data-attachment-id]") != null) incomplete = true
            val markdown = HtmlMarkdown.convert(body)
            if (markdown.isBlank()) {
                incomplete = true
                null
            } else Message(role, markdown)
        }
        return Conversation(title, messages, incomplete)
    }
}
