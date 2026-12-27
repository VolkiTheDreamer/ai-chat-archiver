package com.aichatarchiver

import com.google.gson.Gson
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class ChatGptWidgetsTest {
    private val link = ShareLink(Provider.CHATGPT, "example")
    private val photo = "https://images.openai.com/static-rsc-4/example?view=1"
    private val encoded = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private val picture = """{"componentName":"AsyncImage","status":"resolved","state":{"images":[{
        "url":"https://example.org/article","title":"Şema","content_url":"$photo",
        "thumbnail_url":"https://images.openai.com/thumbnail","original_content_url":"https://example.org/figure.png"
    }]}}"""

    private fun parse(source: String): Conversation {
        val html = """<script id="__WEB_MOBILE_DATA__">{"conversation":{"messages":[
            {"role":"user","content":"Proje planı"},
            {"role":"assistant","source":$source}
        ]}}</script>"""
        return ChatGptConversationParser().parse(html)
    }

    @Test fun recoversChatGptImageMissingFromFallbackAndPreservesPosition() {
        val result = parse("""{"markdown":"","dil":{
           "constants":{"0":"İlk bölüm","1":"pic","2":"Son bölüm"},
           "fallbackMarkdown":"### İlk bölüm\n\n\n### Son bölüm",
           "appData":{"opGenui":{"componentResults":{"pic":$picture}}}
        }}""")
        val answer = result.messages.last().markdown
        assertTrue(answer, answer.indexOf("İlk bölüm") < answer.indexOf("![Şema]"))
        assertTrue(answer.indexOf("![Şema]") < answer.indexOf("Son bölüm"))
        assertFalse(answer.contains("example.org"))
        val output = ArchiveImages.capture(archive(link, result), ImportSettings()) { uri, _, _ ->
            assertEquals(photo, uri.toString())
            Base64.getDecoder().decode(encoded)
        }
        assertEquals(1, output.images.size)
        assertEquals(0, output.unavailableImages)
        val file = ByteArrayOutputStream()
        output.writeLocal(file)
        assertTrue(file.toString("UTF-8").contains("data:image/png;base64,$encoded"))
        assertEquals(1, Jsoup.parse(output.previewHtml()).select("img[src^=data:]").size)
        assertTrue(output.githubMarkdown().contains(output.images.single().path))
    }

    @Test fun titleAndSectionLabelsAreNotCountedAsTasks() {
        val sections = (1..5).map { section ->
            mapOf("heading" to "$section. Hazırlık", "items" to (1..4).map { task ->
                mapOf("label" to "Görev $section.$task", "is_checked" to (task == 1))
            })
        }
        val data = Gson().toJson(mapOf("title" to "React proje başlangıç planı", "sections" to sections))
        val result = parse("""{"markdown":"Plan","references":[{"type":"client_defined_widget",
            "data":{"category":"checklist","data":{"widget_type":"checklist","checklist":$data}}}]}""")
        val parsed = archive(link, result)
        val html = Jsoup.parse(parsed.previewHtml())
        assertTrue(html.text().contains("React proje başlangıç planı"))
        assertEquals(20, html.select("input[type=checkbox]").size)
        assertEquals(5, html.select("input[checked]").size)
        assertEquals(5, html.select("strong").count { it.text().contains("Hazırlık") })
        assertTrue(parsed.githubMarkdown().contains("- [ ] Görev 5.4"))
    }

    @Test fun includesGroupedComponentOnceAndSkipsHiddenReferences() {
        val result = parse("""{"markdown":"Plan","references":[
            {"isHidden":true,"data":{"type":"checklist","items":["Gizli"]}},
            {"type":"image_group","data":{"images":[{"content_url":"$photo","title":"Aynı resim"}]}}
        ],"dil":{"appData":{"opGenui":{"componentResults":{
            "photo":$picture,
            "tasks":{"componentName":"Checklist","state":{"groups":[{"title":"Sıra","tasks":["İlk","Son"]}]}}
        }}}}}""")
        val text = result.messages.last().markdown
        assertEquals(1, text.split(photo).size - 1)
        assertTrue(text, text.contains("**Sıra**\n\n- [ ] İlk\n- [ ] Son"))
        assertFalse(text.contains("Gizli"))
    }

    @Test fun preservesWarningsWhenOnlyAnImagePointerOrEmptyListIsAvailable() {
        val result = parse("""{"markdown":"Yanıt","references":[
           {"type":"image_inline","data":{"asset_pointer_links":["file-service://example"]}},
           {"type":"checklist","data":{"items":[]}}
        ]}""")
        assertTrue(result.incomplete)
        assertEquals(1, result.mediaMessageCount)
        assertFalse(result.messages.last().markdown.contains("file-service"))
    }

    @Test fun keepsCardCheckboxesOutsideOfListsAndAvoidsDuplicatingPlainText() {
        val html = """<script id="__WEB_MOBILE_DATA__">{"conversation":{"messages":[
            {"role":"user","content":"Başla"},
            {"role":"assistant","content":"İşte plan.","renderedHtml":"<p>İşte plan.</p><div role='group'><h3>Hazırlık</h3><label><input type='checkbox' checked>Depo oluştur</label><label><button role='checkbox' aria-checked='false'></button>Test et</label></div>"}
        ]}}</script>"""
        val result = ChatGptConversationParser().parse(html)
        val body = result.messages.last().markdown
        assertEquals(1, body.split("İşte plan.").size - 1)
        assertTrue(body, body.contains("### Hazırlık"))
        assertTrue(body, body.contains("- [x] Depo oluştur"))
        assertTrue(body, body.contains("- [ ] Test et"))
        assertEquals(2, Jsoup.parse(archive(link, result).previewHtml()).select("input[type=checkbox]").size)
    }
}
