package com.aichatarchiver

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder

internal fun claudeSnapshotUri(link: ShareLink): URI {
    require(link.provider == Provider.CLAUDE)
    val id = URLEncoder.encode(link.id, "UTF-8")
    return URI("https://claude.ai/api/chat_snapshots/$id?rendering_mode=messages" +
        "&render_all_tools=true&renders_source_card=true&renders_tally_table_bars=true")
}

internal object BrowserImport {
    private const val invalidSource = "Claude sohbet kaynağı okunamadı. Kaynağı açıp JSON metninin tamamını kopyalayın veya indirilen JSON dosyasını seçin."

    fun snapshot(link: ShareLink, input: String): Archive {
        val root = try {
            JsonParser.parseString(input.removePrefix("\uFEFF")) as? JsonObject
        } catch (_: JsonParseException) {
            null
        } ?: throw ArchiveException(invalidSource)
        val id = root.get("uuid")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            ?: throw ArchiveException(invalidSource)
        if (link.provider != Provider.CLAUDE || !id.equals(link.id, ignoreCase = true)) {
            throw ArchiveException("Bu kaynak başka bir Claude paylaşımına ait. Açtığınız sohbetin kaynağını seçin.")
        }
        return archive(link, PublicShareParser.parseClaude(root))
    }

    fun readSource(input: InputStream, limit: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > limit - output.size()) throw ArchiveException(sizeError(limit))
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    fun checkSize(text: String, limit: Int) {
        if (text.length > limit || text.toByteArray(Charsets.UTF_8).size > limit) throw ArchiveException(sizeError(limit))
    }

    private fun sizeError(limit: Int) =
        "İçerik ${limit / ImportSettings.BYTES_PER_MIB} MB sınırını aşıyor. İçe aktarma ayarlarından sınırı yükseltebilirsiniz."
}

internal data class BrowserClip(val text: String, val html: String?) {
    fun markdown(link: ShareLink): String? {
        if (html.isNullOrBlank()) return null
        val body = Jsoup.parseBodyFragment(html, link.uri.toString()).body()
        return HtmlMarkdown.convert(body).takeIf { it.isNotBlank() }
    }

    fun snapshotText(link: ShareLink): String {
        val plain = text.trimStart().removePrefix("\uFEFF")
        if (plain.startsWith('{')) return plain
        // A JSON viewer may add its (localized) toolbar label above the selected document.
        val afterLabel = plain.substringAfter('\n', "").trimStart()
        if (afterLabel.startsWith('{')) return afterLabel
        if (html.isNullOrBlank()) return plain
        return Jsoup.parseBodyFragment(html, link.uri.toString()).selectFirst("pre")?.wholeText() ?: plain
    }
}
