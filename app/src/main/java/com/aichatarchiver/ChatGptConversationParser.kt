package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup

class ChatGptConversationParser : ConversationParser {
    override fun parse(html: String): Conversation {
        val conversation = parseConversation(html)
        var missingWritingBlock = false
        val messages = conversation.messages.map { message ->
            if (message.role != Role.ASSISTANT) return@map message
            val markdown = sharedBlock.replace(message.markdown) { match ->
                val payload = parseJson(match.groupValues[1]) as? JsonObject
                if (payload == null) return@replace match.value
                val tasks = payload.tasks()
                if (tasks != null) return@replace "\n\n$tasks\n\n"
                val block = payload.obj("sharedWritingBlock")
                    ?: return@replace payload.get("fallbackMarkdown")?.string()?.takeIf(String::isNotBlank) ?: match.value
                val body = block.get("content")?.string()?.takeIf(String::isNotBlank)
                    ?: payload.get("fallbackMarkdown")?.string()?.takeIf(String::isNotBlank)
                if (body == null) {
                    missingWritingBlock = true
                    return@replace "\n\n*[Yazım bloğunun içeriği paylaşımda bulunamadı.]*\n\n"
                }
                val subject = block.get("subject")?.string()?.trim()?.takeIf(String::isNotEmpty)
                    ?.replace(Regex("\\s+"), " ")
                val heading = if (subject == null) "" else "**Konu:** ${escapeText(subject)}\n\n"
                "\n\n$heading${body.trimEnd()}\n\n"
            }
            if (markdown == message.markdown) message else message.copy(markdown = markdown.trim())
        }
        return conversation.copy(messages = messages, incomplete = conversation.incomplete || missingWritingBlock)
    }

    private fun parseConversation(html: String): Conversation {
        val document = Jsoup.parse(html, "https://chatgpt.com/")
        val title = document.selectFirst("meta[property=og:title]")?.attr("content")
            ?.removePrefix("ChatGPT - ")?.takeIf(String::isNotBlank) ?: "ChatGPT sohbeti"
        val mobileData = document.getElementById("__WEB_MOBILE_DATA__")?.data()?.let(::parseJson)
        if (mobileData is JsonObject) {
            readMobileData(mobileData, title)?.let { if (it.messages.isNotEmpty()) return it }
        }
        val scripts = document.select("script")
        for (script in scripts) {
            val data = script.data()
            val json = when {
                script.id() == "__NEXT_DATA__" -> parseJson(data)
                script.attr("type") == "application/json" && data.contains("\"mapping\"") -> parseJson(data)
                else -> null
            }
            val structured = json?.let { findMapping(it, 0) }?.let { readMapping(it, title) }
            if (structured != null && structured.messages.isNotEmpty()) return structured
        }

        val stream = buildString {
            for (script in scripts) {
                for (match in enqueue.findAll(script.data())) {
                    parseJson(match.groupValues[1])?.string()?.let { append(it) }
                }
            }
        }
        for (line in stream.lineSequence()) {
            val values = parseJson(line) as? JsonArray ?: continue
            val mappingIndex = values.indexOfFirst { it.string() in setOf("mapping", "linear_conversation") }
            if (mappingIndex == -1) continue
            val flat = FlatStream(values)
            for (value in values) {
                val entry = value as? JsonObject ?: continue
                if (!entry.has("_$mappingIndex")) continue
                val conversation = runCatching { readMapping(flat.expand(entry), title) }.getOrNull()
                if (conversation != null && conversation.messages.isNotEmpty()) return conversation
            }
        }

        val elements = document.select("[data-message-author-role]")
        var incomplete = false
        var missing = 0
        val messages = elements.mapNotNull { element ->
            val role = role(element.attr("data-message-author-role")) ?: return@mapNotNull null
            val content = MessageContent(Provider.CHATGPT)
            content.html(element, element.selectFirst(".markdown, .whitespace-pre-wrap") ?: element)
            if (content.missing) missing++
            val markdown = content.markdown()
            if (markdown.isBlank()) {
                incomplete = true
                null
            } else Message(role, markdown)
        }
        return Conversation(title, messages, incomplete, missing)
    }

    private fun readMobileData(data: JsonObject, fallbackTitle: String): Conversation? {
        val conversation = data.obj("conversation") ?: data.obj("conversationState") ?: return null
        val rows = conversation.get("messages") as? JsonArray ?: return null
        val title = conversation.get("title")?.string()?.takeIf(String::isNotBlank)
            ?: conversation.obj("sharedContent")?.get("title")?.string()?.takeIf(String::isNotBlank)
            ?: fallbackTitle
        var incomplete = data.get("isConversationStreaming")?.toString() == "true"
        var mediaMessageCount = 0
        val messages = rows.mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            val role = role(row.get("role")?.string()) ?: return@mapNotNull null
            val source = row.obj("source")
            val text = sequenceOf(
                source?.get("markdown")?.string(),
                row.get("content")?.string(),
                source?.obj("dil")?.get("fallbackMarkdown")?.string()
            ).filterNotNull().firstOrNull(String::isNotBlank)
            val content = MessageContent(Provider.CHATGPT)
            val widgets = ChatGptWidgets(text.orEmpty())
            if (source != null) widgets.readSource(source)
            widgets.readReferences(row.get("contentReferences"))
            val enriched = widgets.markdown()
            content.add(enriched)
            content.missing = widgets.missingImage
            if (widgets.missingTasks) incomplete = true
            val tasks = row.tasks() ?: source?.tasks() ?: source?.obj("dil")?.tasks()
            val html = row.get("renderedHtml")?.string()
            if (!html.isNullOrBlank() && (text == null || html.contains("<img", true) ||
                    html.contains("checkbox", true) || html.contains("-checked", true))) {
                val body = Jsoup.parseBodyFragment(html, "https://chatgpt.com/").body()
                if (text == null && enriched.isBlank() && tasks == null) content.html(body, body)
                else {
                    content.addImages(body)
                    if (text == null) {
                        body.select("img").remove()
                        if (tasks != null || taskLine.containsMatchIn(enriched)) {
                            body.select(boxSelector).map { it.closest("li, label") ?: it }.forEach { it.remove() }
                        }
                        content.add(HtmlMarkdown.convert(body))
                    } else if (tasks == null && !taskLine.containsMatchIn(enriched)) {
                        // Some cards render labels and buttons without a surrounding list.
                        val boxes = body.select(boxSelector)
                        boxes.filter { it.closest("[hidden], [aria-hidden=true]") == null }
                            .mapNotNull { box ->
                                box.parents().lastOrNull { it.normalName() in setOf("ul", "ol") }
                                    ?: box.closest("[data-checklist], [role=group]") ?: box.closest("label") ?: box.parent()
                            }.distinct().forEach { content.add(HtmlMarkdown.convert(it)) }
                    }
                }
            }
            if (tasks != null && !enriched.contains(tasks)) content.add(tasks)
            content.attachments(row, "attachments", "fileAttachments", "images", "publicGeneratedImages", "maskedUploads")
            row.obj("generatedImage")?.let { content.image(sharedImage(it, Provider.CHATGPT, imageField = true)) }
            if (row.has("imageGenTombstone") && row.get("imageGenTombstone").isJsonObject) content.missing = true
            if (content.isEmpty && row.get("maskedUploads") is JsonArray) content.missing = true
            if (content.missing) mediaMessageCount++
            val markdown = content.markdown()
            if (markdown.isBlank()) {
                incomplete = true
                null
            } else Message(role, markdown)
        }
        val expectedUsers = conversation.get("userMessageCount")?.toString()?.toIntOrNull()
        if (expectedUsers != null && expectedUsers != messages.count { it.role == Role.USER }) incomplete = true
        return Conversation(title, messages, incomplete, mediaMessageCount)
    }

    private fun JsonObject.tasks(): String? = checklist(
        get("sharedChecklist") ?: get("sharedChecklistBlock") ?: get("sharedCheckListBlock")
            ?: get("sharedTaskList") ?: get("checklist")
    )

    private fun findMapping(value: JsonElement, depth: Int): JsonObject? {
        if (depth > 20) return null
        return when (value) {
            is JsonObject -> if (value.get("mapping") is JsonObject || value.get("linear_conversation") is JsonArray) value else
                value.entrySet().firstNotNullOfOrNull { findMapping(it.value, depth + 1) }
            is JsonArray -> value.firstNotNullOfOrNull { findMapping(it, depth + 1) }
            else -> null
        }
    }

    private fun readMapping(data: JsonObject, title: String): Conversation? {
        val titleFromData = data.get("title")?.string()?.takeIf(String::isNotBlank) ?: title
        val linear = data.get("linear_conversation") as? JsonArray
        if (linear != null && !linear.isEmpty) {
            return readNodes(titleFromData, linear.mapNotNull { it as? JsonObject })
        }
        val mapping = data.obj("mapping") ?: return null
        val nodes = mapping.entrySet().associate { it.key to (it.value as? JsonObject) }
        if (nodes.isEmpty()) return null
        val parentIds = nodes.values.mapNotNull { it?.get("parent")?.string() }.toSet()
        val leaves = nodes.keys - parentIds
        var current = data.get("current_node")?.string() ?: leaves.singleOrNull() ?: return null
        val visited = mutableSetOf<String>()
        val lineage = mutableListOf<JsonObject>()
        while (visited.add(current)) {
            val node = nodes[current] ?: break
            lineage += node
            val parent = node.get("parent")?.string() ?: return readNodes(titleFromData, lineage.asReversed())
            current = parent
        }
        return readNodes(titleFromData, lineage.asReversed(), incompleteBranch = true)
    }

    private fun readNodes(title: String, nodes: List<JsonObject>, incompleteBranch: Boolean = false): Conversation {
        var incomplete = incompleteBranch
        var missing = 0
        val messages = nodes.mapNotNull { node ->
            val message = node.obj("message") ?: return@mapNotNull null
            val author = message.obj("author")?.get("role")?.string()
            val role = if (author == "tool") Role.ASSISTANT else role(author) ?: return@mapNotNull null
            val metadata = message.obj("metadata")
            val hidden = metadata?.get("is_visually_hidden_from_conversation")?.toString() == "true"
            val recipient = message.get("recipient")?.string()
            val channel = message.get("channel")?.string()
            if (hidden || (recipient != null && recipient != "all") || channel == "analysis") return@mapNotNull null
            val content = message.obj("content")
            val parts = content?.get("parts") as? JsonArray
            val body = MessageContent(Provider.CHATGPT)
            if (parts == null && author != "tool") body.add(content?.get("text")?.string())
            for (part in parts ?: JsonArray()) {
                val obj = part as? JsonObject
                val kind = obj?.get("content_type")?.string() ?: obj?.get("type")?.string()
                when {
                    kind?.startsWith("image") == true || obj?.has("image_url") == true ->
                        body.image(sharedImage(part, Provider.CHATGPT, imageField = true))
                    author == "tool" -> continue
                    part.string() != null -> body.add(part.string())
                    kind == "checklist" -> body.add(checklist(obj))
                    obj?.get("text")?.string() != null -> body.add(obj.get("text").string())
                    else -> incomplete = true
                }
            }
            if (content?.get("content_type")?.string() == "checklist") body.add(checklist(content))
            if (metadata != null) {
                body.attachments(metadata, "attachments", "images", "publicGeneratedImages")
                if (author != "tool") {
                    val widgets = ChatGptWidgets("")
                    widgets.readReferences(metadata.get("content_references"))
                    body.add(widgets.markdown())
                    if (widgets.missingImage) body.missing = true
                    if (widgets.missingTasks) incomplete = true
                }
            }
            if (author == "tool" && body.isEmpty) return@mapNotNull null
            if (body.missing) missing++
            val text = body.markdown()
            val status = message.get("status")?.string()
            if (text.isBlank() || (status != null && status != "finished_successfully")) incomplete = true
            if (text.isBlank()) null else Message(role, text)
        }
        return Conversation(title, messages, incomplete, missing)
    }

    private fun role(value: String?): Role? = when (value) {
        "user" -> Role.USER
        "assistant" -> Role.ASSISTANT
        else -> null
    }

    private class FlatStream(private val values: JsonArray) {
        private var budget = 200_000

        fun expand(obj: JsonObject, depth: Int = 0): JsonObject {
            val result = JsonObject()
            for ((key, ref) in obj.entrySet()) {
                val name = key.removePrefix("_").toIntOrNull()?.let { index ->
                    values.getOrNull(index)?.string()
                } ?: continue
                result.add(name, decode(ref, depth + 1))
            }
            return result
        }

        private fun decode(ref: JsonElement, depth: Int): JsonElement? {
            check(depth < 48 && budget-- > 0)
            val index = ref.toString().toIntOrNull() ?: return null
            return when (val value = values.getOrNull(index)) {
                is JsonObject -> expand(value, depth)
                is JsonArray -> JsonArray().apply {
                    if (value.firstOrNull()?.string() == null) {
                        value.forEach { add(decode(it, depth + 1)) }
                    }
                }
                else -> value
            }
        }

        private fun JsonArray.getOrNull(index: Int): JsonElement? =
            if (index in 0 until size()) get(index) else null
    }

    private companion object {
        const val boxSelector = "input[type=checkbox], [role=checkbox], li[data-checked], li[aria-checked]"
        val sharedBlock = Regex("\uE212([^\uE213]*)\uE213")
        val taskLine = Regex("""(?m)^\s*(?:[-*+]|\d+\.)\s+\[[ xX]]""")
        val enqueue = Regex("""streamController\.enqueue\(("(?:\\.|[^"\\]++)*+")\)""")
    }
}

private fun parseJson(text: String): JsonElement? = runCatching { JsonParser.parseString(text) }.getOrNull()
private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
private fun JsonElement.string(): String? = if (isJsonPrimitive && asJsonPrimitive.isString) asString else null
