package com.aichatarchiver

import java.net.URI

enum class Provider(val label: String, val slug: String) {
    CHATGPT("ChatGPT", "chatgpt"), GEMINI("Gemini", "gemini")
}

data class ShareLink(val provider: Provider, val id: String) {
    val uri: URI get() = when (provider) {
        Provider.CHATGPT -> URI("https://chatgpt.com/share/$id")
        Provider.GEMINI -> URI("https://gemini.google.com/share/$id")
    }

    companion object {
        fun from(text: String): ShareLink? = Regex("""https://[^\s<>"']+""", RegexOption.IGNORE_CASE)
            .findAll(text).firstNotNullOfOrNull { match ->
                val uri = runCatching { URI(match.value.trimEnd('.', ',', ')', ']', '!', ';')) }
                    .getOrNull() ?: return@firstNotNullOfOrNull null
                if (uri.userInfo != null || uri.port != -1) return@firstNotNullOfOrNull null
                val host = uri.host?.lowercase()
                val provider = when (host) {
                    "chatgpt.com", "chat.openai.com" -> Provider.CHATGPT
                    "gemini.google.com", "g.co" -> Provider.GEMINI
                    else -> return@firstNotNullOfOrNull null
                }
                val prefix = if (host == "g.co") "/gemini/share/" else "/share/"
                val id = Regex("${prefix}([A-Za-z0-9_-]{4,128})/?")
                    .matchEntire(uri.rawPath)?.groupValues?.get(1) ?: return@firstNotNullOfOrNull null
                ShareLink(provider, id)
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
