package com.aichatarchiver

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

data class Archive(val link: ShareLink, val title: String, val markdown: String, val incomplete: Boolean, val mediaMessageCount: Int = 0) {
    val legacyFilename: String get() = "${link.provider.slug}-${link.id}.md"

    private val filenameStem: String = title
        .replace(Regex("""[^\p{L}\p{M}\p{N} ._-]"""), " ")
        .replace(Regex(" +"), " ")
        .trim(' ', '.')
        .let { it.substring(0, it.offsetByCodePoints(0, minOf(it.codePointCount(0, it.length), 52))) }
        .trimEnd(' ', '.')
        .ifEmpty { "${link.provider.label} sohbeti" }

    val filename: String get() = "$filenameStem.md"

    val githubFilename: String
        get() {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(legacyFilename.toByteArray(Charsets.UTF_8))
            val suffix = digest.take(6).joinToString("") { "%02x".format(it) }
            return "$filenameStem-$suffix.md"
        }
}

data class GitHubTarget(val repository: String, val token: String)

class ArchiveRepository {
    fun import(link: ShareLink, settings: ImportSettings = ImportSettings()): Archive {
        val parser = when (link.provider) {
            Provider.CHATGPT -> ChatGptConversationParser()
            Provider.GEMINI -> GeminiConversationParser().also {
                val conversation = fetchGeminiShare(link, it, settings)
                if (conversation != null && conversation.messages.isNotEmpty()) {
                    return Archive(link, conversation.title, conversation.markdown(link), conversation.needsWarning, conversation.mediaMessageCount)
                }
            }
        }
        var uri = link.uri
        repeat(5) {
            val response = request(uri, limit = settings.responseLimitBytes, readTimeoutMillis = settings.readTimeoutMillis)
            when (response.status) {
                HttpURLConnection.HTTP_OK -> {
                    val conversation = parser.parse(response.body)
                    if (conversation.messages.isEmpty()) {
                        throw ArchiveException("Sohbet içeriği bulunamadı. Bağlantı kaldırılmış, giriş gerektiriyor veya sağlayıcının paylaşım biçimi değişmiş olabilir.")
                    }
                    return Archive(link, conversation.title, conversation.markdown(link), conversation.needsWarning, conversation.mediaMessageCount)
                }
                301, 302, 303, 307, 308 -> {
                    val location = response.location ?: throw ArchiveException("Paylaşım yönlendirmesi eksik.")
                    val redirect = runCatching { uri.resolve(location) }.getOrNull()
                    if (redirect?.scheme != "https" || ShareLink.from(redirect.toString()) != link) {
                        throw ArchiveException("Paylaşım bağlantısı erişilebilir değil veya giriş gerektiriyor.")
                    }
                    if (redirect == uri) throw ArchiveException("Paylaşım bağlantısı art arda yönlendirildi.")
                    uri = redirect
                }
                else -> throw ArchiveException("Paylaşım bağlantısı açılamadı (HTTP ${response.status}).")
            }
        }
        throw ArchiveException("Paylaşım bağlantısı art arda yönlendirildi.")
    }

    private fun fetchGeminiShare(
        link: ShareLink, parser: GeminiConversationParser, settings: ImportSettings
    ): Conversation? {
        val rpc = GeminiConversationParser.SHARE_RPC
        val arguments = "[null,\"${link.id}\",[4]]"
        val envelope = "[[[\"$rpc\",${com.google.gson.Gson().toJson(arguments)},null,\"generic\"]]]"
        val uri = URI("https://gemini.google.com/_/BardChatUi/data/batchexecute" +
            "?rpcids=$rpc&source-path=%2Fshare%2F${link.id}&hl=en&rt=c")
        val response = request(
            uri, body = "f.req=${URLEncoder.encode(envelope, "UTF-8")}",
            limit = settings.responseLimitBytes, readTimeoutMillis = settings.readTimeoutMillis, geminiRpc = true
        )
        return if (response.status == 200) parser.parseShareResponse(response.body) else null
    }

    fun upload(archive: Archive, target: GitHubTarget): String {
        val repository = target.repository.trim()
        if (!Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}").matches(repository) ||
            repository.substringAfter('/') in listOf(".", "..")) {
            throw ArchiveException("Depoyu sahip/depo biçiminde girin.")
        }
        if (target.token.isBlank() || target.token.any { !it.isLetterOrDigit() && it != '_' }) {
            throw ArchiveException("Geçerli bir GitHub erişim anahtarı girin.")
        }
        val repoUri = "https://api.github.com/repos/$repository"
        val info = github(URI(repoUri), target.token)
        if (info.status != 200) throw githubError(info.status)
        val branch = json(info.body).get("default_branch")?.asString?.takeIf(String::isNotBlank)
            ?: throw ArchiveException("GitHub deposunun varsayılan dalı bulunamadı.")
        val encodedBranch = encodeComponent(branch)
        fun fileUri(filename: String) = "$repoUri/contents/conversations/${encodeComponent(filename)}"
        fun existingFile(filename: String) = github(URI("${fileUri(filename)}?ref=$encodedBranch"), target.token)
        val legacy = existingFile(archive.legacyFilename)
        val filename = when (legacy.status) {
            200 -> archive.legacyFilename
            404 -> archive.githubFilename
            else -> throw githubError(legacy.status)
        }
        repeat(3) { attempt ->
            val existing = if (attempt == 0 && legacy.status == 200) legacy else existingFile(filename)
            val sha = when (existing.status) {
                200 -> json(existing.body).get("sha")?.asString
                    ?: throw ArchiveException("Mevcut dosyanın GitHub SHA değeri alınamadı.")
                404 -> null
                else -> throw githubError(existing.status)
            }
            val content = JsonObject().apply {
                addProperty("message", "Archive ${archive.link.provider.label} conversation")
                addProperty("branch", branch)
                addProperty("content", Base64.getEncoder().encodeToString(archive.markdown.toByteArray(Charsets.UTF_8)))
                if (sha != null) addProperty("sha", sha)
            }
            val saved = github(URI(fileUri(filename)), target.token, content.toString())
            if (saved.status == 200 || saved.status == 201) return "conversations/$filename"
            if (attempt == 2 || saved.status !in setOf(409, 422)) throw githubError(saved.status)
        }
        error("GitHub upload attempts exhausted")
    }

    private fun encodeComponent(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun github(uri: URI, token: String, body: String? = null): Response = request(
        uri, token, body, limit = 2 * 1024 * 1024
    )

    private fun json(body: String): JsonObject = runCatching { JsonParser.parseString(body).asJsonObject }
        .getOrElse { throw ArchiveException("GitHub yanıtı okunamadı.") }

    private fun githubError(status: Int) = ArchiveException(when (status) {
        401 -> "GitHub erişim anahtarı geçersiz veya süresi dolmuş."
        403, 404 -> "GitHub deposunu ve erişim anahtarının Contents izinlerini kontrol edin (HTTP $status)."
        409, 422 -> "GitHub dosyayı kaydedemedi. Varsayılan dalı ve dal koruma kurallarını kontrol edin (HTTP $status)."
        else -> "GitHub isteği başarısız oldu (HTTP $status)."
    })

    private fun request(
        uri: URI, token: String? = null, body: String? = null, limit: Int,
        readTimeoutMillis: Int = 25_000, geminiRpc: Boolean = false
    ): Response {
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = readTimeoutMillis
            connection.setRequestProperty("User-Agent", if (token == null && !geminiRpc) HTML_USER_AGENT else "AI-Chat-Archiver/1.0")
            if (token == null) {
                if (!geminiRpc) {
                    connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }
            } else {
                connection.setRequestProperty("Authorization", "Bearer $token")
                val accept = if (uri.path.contains("/contents/") && body == null) {
                    "application/vnd.github.object+json"
                } else "application/vnd.github+json"
                connection.setRequestProperty("Accept", accept)
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.requestMethod = if (geminiRpc) "POST" else "PUT"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", if (geminiRpc) {
                    "application/x-www-form-urlencoded; charset=utf-8"
                } else "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val payload = if (status == 200 && (body == null || geminiRpc)) {
                connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        if (output.size() + count > limit) throw ArchiveException(
                            if (token == null) "Paylaşılan sohbetin sunucu yanıtı ${limit / ImportSettings.BYTES_PER_MIB} MB sınırını aştı. İçe aktarma ayarlarından sınırı yükseltebilirsiniz."
                            else "GitHub yanıtı boyut sınırını aştı."
                        )
                        output.write(buffer, 0, count)
                    }
                    output.toString(Charsets.UTF_8.name())
                }
            } else ""
            return Response(status, payload, connection.getHeaderField("Location"))
        } catch (_: SocketTimeoutException) {
            throw ArchiveException(if (token == null) {
                "Sohbet sağlayıcısı zamanında yanıt vermedi. İçe aktarma ayarlarından okuma süresini artırabilir veya tekrar deneyebilirsiniz."
            } else "GitHub zamanında yanıt vermedi. Biraz sonra tekrar deneyin.")
        } catch (_: IOException) {
            throw ArchiveException("Ağ isteği tamamlanamadı. İnternet bağlantınızı kontrol edip tekrar deneyin.")
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val HTML_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
    }

    private data class Response(val status: Int, val body: String, val location: String?)
}
