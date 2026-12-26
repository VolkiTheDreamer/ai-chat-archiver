package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup

internal object PublicShareParser {
    fun parse(provider: Provider, body: String): Conversation? = when (provider) {
        Provider.CLAUDE -> (json(body) as? JsonObject)?.let(::parseClaude)
        Provider.GROK -> parseGrok(body)
        Provider.DEEPSEEK -> parseDeepSeek(body)
        Provider.PERPLEXITY -> parsePerplexity(body)
        Provider.POE -> parsePoe(body)
        Provider.QWEN -> parseQwen(body)
        else -> null
    }

    internal fun parseClaude(root: JsonObject): Conversation? {
        val rows = root.rows("chat_messages") ?: return null
        val transcript = Transcript(root.text("snapshot_name"), Provider.CLAUDE)
        for (row in rows) {
            val role = sender(row.text("sender")) ?: continue
            val content = row.rows("content").orEmpty()
            val body = MessageContent(Provider.CLAUDE)
            if (content.none { it.text("type") == "text" && !it.text("text").isNullOrBlank() }) body.add(row.text("text"))
            for (part in content) {
                when (part.text("type")) {
                    "text" -> body.add(part.text("text"))
                    "image" -> body.image(sharedImage(part, Provider.CLAUDE, imageField = true))
                    "document", "file" -> body.image(sharedImage(part, Provider.CLAUDE))
                    "checklist", "task_list" -> body.add(checklist(part))
                }
            }
            body.attachments(row, "attachments", "files", "images", "attached_folders")
            val count = listOf("image_count", "file_count").maxOf { row.get(it)?.toString()?.toIntOrNull() ?: 0 }
            if (count > body.imageCount) body.missing = true
            if (!body.isEmpty || content.none { it.text("type") in claudeInternalTypes }) {
                transcript.add(role, body)
            }
            if (row.flag("truncated")) transcript.incomplete = true
        }
        return transcript.finish()
    }

    private fun parseGrok(body: String): Conversation? {
        val root = json(body) as? JsonObject ?: return null
        val rows = root.rows("responses") ?: return null
        val transcript = Transcript(root.obj("conversation")?.text("title"), Provider.GROK)
        for (row in rows) {
            if (row.flag("isControl")) continue
            val role = sender(row.text("sender")) ?: continue
            transcript.add(role, row.text("message"), row, "imageAttachments", "fileAttachments",
                "generatedImageUrls", "fileUris", "fileIds")
            if (row.flag("partial")) transcript.incomplete = true
        }
        return transcript.finish()
    }

    private fun parseDeepSeek(body: String): Conversation? {
        val root = (json(body) as? JsonObject)?.obj("data")?.obj("biz_data") ?: return null
        val rows = root.rows("messages") ?: return null
        val transcript = Transcript(root.text("title"), Provider.DEEPSEEK)
        for (row in rows) {
            val role = sender(row.text("role")) ?: continue
            val fragments = row.rows("fragments").orEmpty()
            val text = fragments.filter { it.text("type") in deepSeekMessageTypes }
                .mapNotNull { it.text("content") }.joinToString("\n\n")
                .ifBlank { row.text("content").orEmpty() }
            transcript.add(role, text, row, "files", "attachments", "images")
            if (row.flag("has_pending_fragment") || row.text("status")?.let { it != "FINISHED" } == true) {
                transcript.incomplete = true
            }
        }
        return transcript.finish()
    }

    private fun parsePerplexity(body: String): Conversation? {
        val root = json(body) as? JsonObject ?: return null
        val rows = root.rows("entries") ?: return null
        val title = root.obj("thread_metadata")?.text("title") ?: rows.firstOrNull()?.text("thread_title")
        val transcript = Transcript(title, Provider.PERPLEXITY)
        transcript.incomplete = root.flag("has_next_page")
        for (row in rows) {
            transcript.add(Role.USER, row.text("query_str"), row, "attachments")
            val raw = row.text("text")
            val steps = raw?.let(::json) as? JsonArray
            val answer = if (steps == null) {
                raw?.takeUnless { it.trimStart().startsWith('[') }
            } else {
                steps.objects().lastOrNull { it.text("step_type") == "FINAL" }
                    ?.obj("content")?.text("answer")
            }
            val markdown = if (answer?.trimStart()?.startsWith('{') == true) {
                (json(answer) as? JsonObject)?.text("answer") ?: answer
            } else answer
            transcript.add(Role.ASSISTANT, markdown, row, "images")
        }
        return transcript.finish()
    }

    private fun parseQwen(body: String): Conversation? {
        val root = (json(body) as? JsonObject)?.obj("data") ?: return null
        val chat = root.obj("chat") ?: return null
        val rows = chat.rows("messages") ?: return null
        val transcript = Transcript(root.text("title"), Provider.QWEN)
        for (row in rows) {
            val role = sender(row.text("role")) ?: continue
            val text = row.text("content")?.takeIf(String::isNotBlank)
                ?: row.rows("content_list").orEmpty().filter { it.text("phase") == "answer" }
                    .mapNotNull { it.text("content") }.joinToString("\n\n")
            transcript.add(role, text, row, "files", "attachments", "images")
            if (row.get("done")?.toString() == "false") transcript.incomplete = true
        }
        return transcript.finish()
    }

    private fun parsePoe(html: String): Conversation? {
        val document = Jsoup.parse(html, "https://poe.com/")
        val root = document.getElementById("__NEXT_DATA__")?.data()?.let(::json) as? JsonObject
        val share = root?.obj("props")?.obj("pageProps")?.obj("data")?.obj("mainQuery")?.obj("chatShare")
            ?: return null
        val connection = share.obj("messagesConnection") ?: return null
        val edges = connection.rows("edges") ?: return null
        val transcript = Transcript(share.obj("chatBot")?.text("displayName"), Provider.POE)
        transcript.incomplete = connection.obj("pageInfo")?.flag("hasNextPage") == true
        for (edge in edges) {
            val row = edge.obj("node") ?: continue
            if (row.flag("isChatAnnouncement")) continue
            val role = if (row.obj("authorUser") != null || row.text("author") == "human") Role.USER else Role.ASSISTANT
            transcript.add(role, row.text("text"), row, "attachments")
        }
        return transcript.finish()
    }

    private class Transcript(title: String?, private val provider: Provider) {
        val title = title?.takeIf(String::isNotBlank) ?: "${provider.label} sohbeti"
        val messages = mutableListOf<Message>()
        var incomplete = false
        private var media = 0

        fun add(role: Role, text: String?, row: JsonObject, vararg fields: String) {
            val body = MessageContent(provider)
            body.add(text)
            body.add(checklist(row.get("checklist")))
            body.attachments(row, *fields)
            add(role, body)
        }

        fun add(role: Role, body: MessageContent) {
            val markdown = body.markdown()
            if (markdown.isBlank()) {
                incomplete = true
                return
            }
            if (body.missing) media++
            messages += Message(role, markdown)
        }

        fun finish() = Conversation(title, messages.toList(), incomplete, media)
    }

    private fun sender(value: String?) = when (value?.lowercase()) {
        "human", "user" -> Role.USER
        "assistant", "model" -> Role.ASSISTANT
        else -> null
    }

    private fun json(value: String): JsonElement? = runCatching { JsonParser.parseString(value) }.getOrNull()
    private fun JsonObject.text(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.obj(name: String): JsonObject? = get(name) as? JsonObject
    private fun JsonObject.rows(name: String): List<JsonObject>? = (get(name) as? JsonArray)?.objects()
    private fun JsonObject.flag(name: String) = get(name)?.toString() == "true"
    private fun JsonArray.objects() = mapNotNull { it as? JsonObject }

    private val claudeInternalTypes = setOf("thinking", "tool_use", "tool_result")
    private val deepSeekMessageTypes = setOf("REQUEST", "RESPONSE")
}
