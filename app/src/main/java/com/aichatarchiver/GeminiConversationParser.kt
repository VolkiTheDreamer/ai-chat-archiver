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
                val question = MessageContent(Provider.GEMINI)
                question.add(user)
                prompt?.array(4)?.forEach { attachment ->
                    val image = (attachment as? JsonArray)?.array(3)?.array(0)
                    val url = image?.text(3)
                    question.image(if (url != null) imageMarkdown(url, image.text(2).orEmpty())
                        else sharedImage(attachment, Provider.GEMINI))
                }
                if (question.missing) mediaMessageCount++
                val promptMarkdown = question.markdown()
                if (promptMarkdown.isBlank()) incomplete = true else add(Message(Role.USER, promptMarkdown))
                val responseData = turn?.array(3)
                val candidates = responseData?.array(0)
                val selectedId = responseData?.text(3)
                val selected = if (selectedId == null) candidates?.singleOrNull() as? JsonArray else {
                    candidates?.mapNotNull { it as? JsonArray }?.firstOrNull { it.text(0) == selectedId }
                }
                val parts = selected?.array(1)
                val answer = MessageContent(Provider.GEMINI)
                parts?.forEach { part ->
                    val obj = part.takeIf { it.isJsonObject }?.asJsonObject
                    val text = part.asText() ?: obj?.get("text")?.asText() ?: checklist(obj?.get("checklist"))
                    if (text != null) answer.add(text)
                    else if (obj != null) answer.image(sharedImage(obj, Provider.GEMINI))
                    else incomplete = true
                }
                // Gemini stores web image results and generated images separately from the text.
                selected?.array(12)?.array(1)?.forEach { item ->
                    val url = (item as? JsonArray)?.array(0)?.text(0)
                    if (url != null) answer.image(imageMarkdown(url))
                }
                selected?.array(12)?.array(7)?.array(0)?.forEach { item ->
                    val url = (item as? JsonArray)?.array(0)?.array(3)?.text(3)
                    answer.image(url?.let { imageMarkdown(it) })
                }
                if (answer.missing) mediaMessageCount++
                val assistant = answer.markdown()
                if (assistant.isBlank()) incomplete = true else add(Message(Role.ASSISTANT, assistant))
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
        var missing = 0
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
            val content = MessageContent(Provider.GEMINI)
            content.html(element, body)
            if (content.missing) missing++
            val markdown = content.markdown()
            if (markdown.isBlank()) {
                incomplete = true
                null
            } else Message(role, markdown)
        }
        return Conversation(title, messages, incomplete, missing)
    }
}
