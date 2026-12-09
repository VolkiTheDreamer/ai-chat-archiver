package com.aichatarchiver

import java.net.URI

enum class Provider(val label: String, val slug: String, val host: String, val sharePath: String) {
    CHATGPT("ChatGPT", "chatgpt", "chatgpt.com", "/share/"),
    GEMINI("Gemini", "gemini", "gemini.google.com", "/share/"),
    CLAUDE("Claude", "claude", "claude.ai", "/share/"),
    GROK("Grok", "grok", "grok.com", "/share/"),
    DEEPSEEK("DeepSeek", "deepseek", "chat.deepseek.com", "/share/"),
    PERPLEXITY("Perplexity", "perplexity", "www.perplexity.ai", "/search/"),
    POE("Poe", "poe", "poe.com", "/s/"),
    QWEN("Qwen", "qwen", "chat.qwen.ai", "/s/");

    companion object {
        val supportedNames: String get() = entries.joinToString { it.label }
    }
}

data class ShareLink(val provider: Provider, val id: String, val googleShortLinkHost: String? = null) {
    val uri: URI get() = if (googleShortLinkHost != null) {
        URI("https", googleShortLinkHost, "/$id", null)
    } else {
        URI("https", provider.host, provider.sharePath + id, null)
    }

    companion object {
        private val geminiShortLinkHosts = setOf("share.google", "share.gemini.google")
        private val urls = Regex(
            """(?<![\w@.:/=-])(?:https://|(?:[a-z0-9-]+\.)+[a-z]{2,}(?=/))[^\s<>"'\u200B-\u200F\u202A-\u202E\u2066-\u2069]+""",
            RegexOption.IGNORE_CASE
        )
        private val ordinaryId = Regex("[A-Za-z0-9_.=-]{4,240}")
        private val perplexityId = Regex("""[\p{L}\p{M}\p{N}_.%-]{6,240}""")

        fun from(text: String): ShareLink? = urls.findAll(text).firstNotNullOfOrNull { match ->
            val value = match.value.trimEnd('.', ',', ')', ']', '!', ';', '}', '’', '”')
            val uri = runCatching { URI(if (value.startsWith("https://", true)) value else "https://$value") }
                .getOrNull() ?: return@firstNotNullOfOrNull null
            fromUri(uri)
        }

        internal fun fromUri(uri: URI): ShareLink? {
            if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port != -1) return null
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
            val path = uri.path?.trimEnd('/') ?: return null
            val provider = when (host) {
                "chat.openai.com" -> Provider.CHATGPT
                "chat.qwenlm.ai" -> Provider.QWEN
                "g.co", in geminiShortLinkHosts -> Provider.GEMINI
                else -> Provider.entries.firstOrNull { it.host.removePrefix("www.") == host } ?: return null
            }
            val prefix = when (host) {
                "g.co" -> "/gemini/share/"
                in geminiShortLinkHosts -> "/"
                Provider.GEMINI.host -> Regex("^/(?:u/[0-9]+/)?share/").find(path)?.value ?: return null
                else -> if (provider == Provider.QWEN && path.startsWith("/share/chat/")) "/share/chat/" else provider.sharePath
            }
            if (!path.startsWith(prefix)) return null
            val id = path.removePrefix(prefix)
            val validId = if (provider == Provider.PERPLEXITY) perplexityId else ordinaryId
            if (!validId.matches(id) || id.all { it == '.' }) return null
            return ShareLink(provider, id, googleShortLinkHost = host.takeIf { it in geminiShortLinkHosts })
        }
    }
}

enum class Role(val heading: String) { USER("Kullanıcı"), ASSISTANT("Asistan") }

data class Message(val role: Role, val markdown: String)

data class Conversation(
    val title: String, val messages: List<Message>, val incomplete: Boolean = false,
    val mediaMessageCount: Int = 0
) {
    val needsWarning: Boolean get() = incomplete || messages.isEmpty() ||
        messages.first().role != Role.USER || messages.last().role != Role.ASSISTANT

    fun markdown(link: ShareLink): String = buildString {
        appendLine("# ${escapeText(title.replace(Regex("\\s+"), " "))}")
        appendLine()
        appendLine("Kaynak: [${link.provider.label}](${link.uri})")
        if (needsWarning) appendLine("\n> Uyarı: Paylaşım içeriği eksik olabilir.")
        if (mediaMessageCount > 0) appendLine("\n> ${mediaArchiveNotice(mediaMessageCount)}")
        messages.forEach { message ->
            appendLine("\n## ${message.role.heading}\n")
            appendLine(message.markdown)
        }
    }
}

class ArchiveException(message: String) : Exception(message)

interface ConversationParser {
    fun parse(html: String): Conversation
}

internal fun mediaArchiveNotice(count: Int) = "$count mesajdaki dosya veya görsel Markdown arşivine eklenmedi."

internal fun browserTextArchive(link: ShareLink, title: String, text: String): Archive {
    val name = title.replace(Regex("\\s+"), " ").trim().ifBlank { "${link.provider.label} sohbeti" }
    val markdown = buildString {
        appendLine("# ${escapeText(name)}")
        appendLine()
        appendLine("Kaynak: [${link.provider.label}](${link.uri})")
        appendLine()
        appendLine("> Tarayıcıdan yapıştırılan metin. Mesaj ayrımları ve biçim, kopyalanan içeriğe bağlıdır.")
        appendLine()
        appendLine(text)
    }
    return Archive(link, name, markdown, incomplete = false, pastedFromBrowser = true)
}
