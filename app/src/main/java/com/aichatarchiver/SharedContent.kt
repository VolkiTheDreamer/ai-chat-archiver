package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.jsoup.nodes.Element

internal const val MISSING_ATTACHMENT = "*[Dosya veya görsel arşive eklenmedi.]*"

internal fun imageMarkdown(source: String, caption: String = ""): String? {
    val url = source.trim()
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true) && !url.startsWith("data:image/", true)) return null
    val alt = escapeText(caption.replace(Regex("""\s+"""), " ").trim().ifBlank { "Görsel" })
    val destination = url.replace(" ", "%20").replace("<", "%3C").replace(">", "%3E")
        .replace("\n", "%0A").replace("\r", "%0D").replace("\\", "%5C")
    return "![$alt](<$destination>)"
}

internal fun JsonElement.plainString(): String? =
    takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

internal fun JsonObject.field(vararg names: String) =
    names.firstNotNullOfOrNull { get(it)?.plainString()?.takeIf(String::isNotBlank) }

private val imagePath = Regex("""(?i)\.(?:jpe?g|png|gif|webp)(?:[?#].*)?$""")

internal fun sharedImage(element: JsonElement, provider: Provider, imageField: Boolean = false): String? {
    val obj = element as? JsonObject
    val source = obj?.get("source") as? JsonObject
    val name = obj?.field("alt", "caption", "file_name", "filename", "fileName", "name", "title").orEmpty()
    val type = obj?.field("mime_type", "mimeType", "file_type", "content_type", "type", "media_type").orEmpty()
    val data = source?.field("data")
    val mime = source?.field("media_type")
    if (data != null && mime?.startsWith("image/") == true) return imageMarkdown("data:$mime;base64,$data", name)
    val specific = obj?.field("image_url", "imageUrl", "imageURL", "imageAssetUrl", "publicImageUrl", "image")
        ?: (obj?.get("image_url") as? JsonObject)?.field("url")
        ?: (obj?.get("image") as? JsonObject)?.field("url", "src")
    val url = specific ?: element.plainString() ?: source?.field("url")
        ?: obj?.field("content_url", "contentUrl", "url", "src", "publicUrl", "public_url", "downloadUrl", "download_url",
            "assetUrl", "asset_url", "thumbnail_url", "thumbnailUrl", "previewUrl", "asset_pointer", "assetPointer") ?: return null
    val isImage = imageField || specific != null || type.startsWith("image", true) ||
        imagePath.containsMatchIn(name) || imagePath.containsMatchIn(url) || url.startsWith("data:image/", true)
    if (!isImage) return null
    val absolute = if (url.startsWith('/') && !url.startsWith("//")) "https://${provider.host}$url" else url
    return imageMarkdown(absolute, name)
}

internal class MessageContent(private val provider: Provider) {
    private val parts = mutableListOf<String>()
    private val images = mutableSetOf<String>()
    val imageCount: Int get() = images.size
    val isEmpty: Boolean get() = parts.isEmpty() && !missing
    var missing = false

    fun add(text: String?) {
        if (!text.isNullOrBlank()) parts += text
    }

    fun image(markdown: String?) {
        if (markdown == null) {
            missing = true
            return
        }
        val destination = markdown.substringAfter("](<").removeSuffix(">)")
        if (images.add(destination) && parts.none { it.contains("](<$destination>)") || it.contains("]($destination)") }) {
            add(markdown)
        }
    }

    fun attachments(row: JsonObject, vararg fields: String) {
        for (key in fields) {
            val files = row.get(key) as? JsonArray ?: continue
            if (key == "fileIds" && files.size() <= images.size) continue
            for (file in files) image(sharedImage(file, provider, key.contains("image", true)))
        }
    }

    fun html(element: Element, body: Element) {
        add(HtmlMarkdown.convert(body))
        addImages(element, body)
    }

    fun addImages(element: Element, renderedBody: Element? = null) {
        for (img in element.select("img")) {
            if (img.closest("button, [hidden], [aria-hidden=true], .avatar, .icon") != null) continue
            if (renderedBody != null && img.parents().contains(renderedBody)) {
                if (HtmlMarkdown.image(img) == null) missing = true
            } else image(HtmlMarkdown.image(img))
        }
        if (element.selectFirst("video, audio, .attachment:not(img):not(:has(img)), [data-attachment-id]:not(img):not(:has(img))") != null) {
            missing = true
        }
    }

    fun markdown(): String = (if (missing) parts + MISSING_ATTACHMENT else parts).joinToString("\n\n")
}

private val completionKeys = listOf("checked", "completed", "isChecked", "isCompleted", "is_checked", "is_completed",
    "isDone", "is_done", "done", "status", "state")
private val completedValues = setOf("true", "1", "completed", "checked", "done", "complete")

internal fun checklist(value: JsonElement?, depth: Int = 0): String? {
    if (depth > 12) return null
    val block = value as? JsonObject
    val sections = block?.get("sections") as? JsonArray ?: block?.get("groups") as? JsonArray
    val items = sections ?: value as? JsonArray ?: block?.get("items") as? JsonArray
        ?: block?.get("tasks") as? JsonArray ?: block?.get("children") as? JsonArray
        ?: block?.get("entries") as? JsonArray ?: return null
    val rows = items.mapNotNull { entry ->
        val item = entry as? JsonObject
        val label = item?.field("text", "title", "label", "content", "description", "heading", "name", "task")
            ?: entry.plainString()
        val nested = checklist(item, depth + 1)
        val kind = item?.field("type", "kind")?.lowercase()
        if (sections != null || kind in setOf("heading", "header", "section", "group") ||
            (nested != null && item?.has("items") == true && completionKeys.none(item::has))) {
            val heading = label?.let { "**${escapeText(it.trim())}**" }
            return@mapNotNull listOfNotNull(heading, nested).joinToString("\n\n").takeIf { it.isNotBlank() }
        }
        if (label.isNullOrBlank()) return@mapNotNull nested
        val checked = completionKeys.any {
            item?.get(it)?.takeIf(JsonElement::isJsonPrimitive)?.asString?.lowercase() in completedValues
        }
        val line = "- " + (if (checked) "[x] " else "[ ] ") + label.trim().replace("\n", "\n  ")
        if (nested == null) line else "$line\n" + nested.prependIndent("  ")
    }
    if (rows.isEmpty()) return null
    val heading = if (depth == 0) block?.field("title", "heading")?.let { "**${escapeText(it)}**\n\n" }.orEmpty() else ""
    return heading + rows.joinToString(if (sections == null) "\n" else "\n\n")
}
