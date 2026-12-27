package com.aichatarchiver

import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Image
import org.commonmark.node.Text
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.AttributeProvider
import org.commonmark.renderer.html.HtmlRenderer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

private val extensions = listOf(TablesExtension.create(), TaskListItemsExtension.create())
private val previewParser = Parser.builder().extensions(extensions).build()
private val imageParser = Parser.builder().extensions(extensions)
    .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build()

class ArchiveImage internal constructor(val bytes: ByteArray, val format: String) {
    private val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    val path = "images/$id.$format"
    val reference = "aca-$id"
    fun base64(): String = Base64.getEncoder().encodeToString(bytes)
    fun dataUri(): String = "data:image/$format;base64,${base64()}"
}

internal fun Archive.githubMarkdown(): String {
    if (images.isEmpty()) return markdown
    return buildString {
        append(markdown)
        append("\n\n")
        for (image in images) appendLine("[${image.reference}]: ${image.path}")
    }
}

internal fun Archive.writeLocal(output: OutputStream) {
    output.write(markdown.toByteArray())
    if (images.isEmpty()) return
    output.write("\n\n".toByteArray())
    for (image in images) {
        output.write("[${image.reference}]: <data:image/${image.format};base64,".toByteArray())
        output.write(Base64.getEncoder().encode(image.bytes))
        output.write(">\n".toByteArray())
    }
}

internal fun Archive.previewHtml(): String {
    val assets = images.associateBy { it.path }
    val document = previewParser.parse(githubMarkdown())
    // Bound the HTML size even if a single large image appears many times.
    val rendered = mutableSetOf<String>()
    var repeatedBytes = 0
    val renderer = HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true)
        .attributeProviderFactory {
            AttributeProvider { node, _, attributes ->
                if (node is Image) {
                    val asset = assets[node.destination]
                    attributes.remove("src")
                    when {
                        asset == null -> if (attributes["alt"].isNullOrBlank()) attributes["alt"] = "Görsel indirilemedi"
                        rendered.add(asset.path) -> attributes["src"] = asset.dataUri()
                        repeatedBytes + asset.bytes.size <= 4 * ImportSettings.BYTES_PER_MIB -> {
                            repeatedBytes += asset.bytes.size
                            attributes["src"] = asset.dataUri()
                        }
                        else -> attributes["alt"] = "Yukarıdaki görsel tekrar kullanıldı."
                    }
                }
            }
        }.build()
    return renderer.render(document)
}

internal object ArchiveImages {
    private const val MAX_IMAGES = 32
    private const val MAX_BYTES = 12 * ImportSettings.BYTES_PER_MIB
    private const val MAX_IMAGE_BYTES = 8 * ImportSettings.BYTES_PER_MIB

    fun capture(
        archive: Archive, settings: ImportSettings,
        fetch: (URI, Int, Int) -> ByteArray? = { uri, limit, timeout ->
            download(archive.link.provider, uri, limit, timeout)
        }
    ): Archive {
        val source = archive.markdown
        if ("![" !in source || archive.images.isNotEmpty() || archive.unavailableImages > 0) return archive
        val images = linkedMapOf<String, ArchiveImage>()
        val seen = mutableMapOf<String, ArchiveImage?>()
        val rewritten = StringBuilder()
        var offset = 0
        var unavailable = 0
        var remaining = minOf(settings.responseLimitBytes, MAX_BYTES)
        val provider = archive.link.provider
        imageParser.parse(source).accept(object : AbstractVisitor() {
            override fun visit(image: Image) {
                val first = image.sourceSpans.firstOrNull() ?: return
                val last = image.sourceSpans.last()
                val start = first.inputIndex
                val end = last.inputIndex + last.length
                if (start < offset || end > source.length || !source.startsWith("![", start)) {
                    unavailable++
                    return
                }
                val url = image.destination
                if (url !in seen && seen.size < MAX_IMAGES && remaining > 0) {
                    val limit = minOf(remaining, MAX_IMAGE_BYTES)
                    val bytes = load(url, provider, limit, settings.readTimeoutMillis, fetch)
                    val asset = bytes?.let { content -> format(content)?.let { ArchiveImage(content, it) } }
                    if (asset != null && asset.path !in images) {
                        remaining -= asset.bytes.size
                        images[asset.path] = asset
                    }
                    seen[url] = asset?.let { images[it.path] }
                }
                val asset = seen[url]
                if (asset == null) {
                    unavailable++
                    return
                }
                val alt = StringBuilder()
                image.accept(object : AbstractVisitor() {
                    override fun visit(text: Text) { alt.append(text.literal) }
                })
                rewritten.append(source, offset, start)
                rewritten.append("![").append(escapeText(alt.toString().ifBlank { "Görsel" }))
                    .append("][").append(asset.reference).append("]")
                offset = end
            }
        })
        return archive.copy(
            markdown = if (offset == 0) source else rewritten.append(source, offset, source.length).toString(),
            images = images.values.toList(), unavailableImages = unavailable
        )
    }

    private fun load(
        url: String, provider: Provider, limit: Int, timeout: Int, fetch: (URI, Int, Int) -> ByteArray?
    ): ByteArray? {
        if (url.startsWith("data:image/", true)) {
            if (url.length > 64 + limit * 4 / 3 || !url.substringBefore(',').endsWith(";base64", true)) return null
            return runCatching { Base64.getDecoder().decode(url.substringAfter(',')) }.getOrNull()?.takeIf { it.size <= limit }
        }
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!allowed(provider, uri)) return null
        return try {
            fetch(uri, limit, timeout)?.takeIf { it.size <= limit }
        } catch (_: IOException) {
            null
        }
    }

    private fun allowed(provider: Provider, uri: URI): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (uri.scheme != "https" || uri.userInfo != null || uri.port != -1) return false
        if (host == provider.host) return true
        return when (provider) {
            Provider.CHATGPT -> host == "images.openai.com" || host.endsWith(".oaiusercontent.com") ||
                host.endsWith(".oaistatic.com")
            Provider.GEMINI -> host.endsWith(".googleusercontent.com") || host.endsWith(".gstatic.com")
            Provider.CLAUDE -> host.endsWith(".claude.ai") || host.endsWith(".claudeusercontent.com")
            Provider.GROK -> host == "assets.grok.com" || host == "pbs.twimg.com"
            Provider.DEEPSEEK -> host.endsWith(".deepseek.com")
            Provider.PERPLEXITY -> host.endsWith(".perplexity.ai")
            Provider.POE -> host.endsWith(".poecdn.net")
            Provider.QWEN -> host.endsWith(".qwen.ai")
        }
    }

    private fun download(provider: Provider, uri: URI, limit: Int, timeout: Int): ByteArray? {
        var target = uri
        repeat(4) {
            if (!allowed(provider, target)) return null
            val connection = target.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.readTimeout = timeout
                connection.connectTimeout = 15_000
                connection.setRequestProperty("Accept", "image/png,image/jpeg,image/gif,image/webp")
                when (connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: return null
                        target = runCatching { target.resolve(location) }.getOrNull() ?: return null
                    }
                    200 -> {
                        if (connection.contentLengthLong > limit) return null
                        connection.inputStream.use { input ->
                            val out = ByteArrayOutputStream()
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (out.size() + count > limit) return null
                                out.write(buffer, 0, count)
                            }
                            return out.toByteArray()
                        }
                    }
                    else -> return null
                }
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun format(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        val prefix = String(bytes, 0, 12, Charsets.ISO_8859_1)
        return when {
            prefix.startsWith("\u0089PNG\r\n\u001a\n") -> "png"
            prefix.startsWith("\u00ff\u00d8\u00ff") -> "jpeg"
            prefix.startsWith("GIF87a") || prefix.startsWith("GIF89a") -> "gif"
            prefix.startsWith("RIFF") && prefix.endsWith("WEBP") -> "webp"
            else -> null
        }
    }
}
