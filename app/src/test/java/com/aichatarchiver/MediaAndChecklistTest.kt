package com.aichatarchiver

import com.google.gson.Gson
import com.google.gson.JsonObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64

class MediaAndChecklistTest {
    private val link = ShareLink(Provider.CHATGPT, "example")
    private val picture = "https://files.oaiusercontent.com/diagram.png?x=1&y=2"
    private val encoded = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private val bytes = Base64.getDecoder().decode(encoded)
    private fun archiveOf(markdown: String) = Archive(link, "Başlık", markdown, false)

    @Test fun nestedHtmlTasksPreserveCheckedStateAndRenderDisabledBoxes() {
        val html = """
            <ul><li><input type="checkbox" checked disabled> Plan
             <ul><li><input type="checkbox"> Yaz</li></ul></li>
             <li><button role="checkbox" aria-checked="true"></button> Bitir</li>
             <li data-checked="false"><p>İncele</p></li><li>Normal</li></ul>
        """.trimIndent()
        val result = requireNotNull(BrowserClip("", html).markdown(link))
        assertTrue(result, result.contains("- [x] Plan"))
        assertTrue(result, result.contains("  - [ ] Yaz"))
        assertTrue(result, result.contains("- [x] Bitir"))
        assertTrue(result, result.contains("- [ ] İncele"))
        assertTrue(result, result.contains("- Normal"))
        val boxes = Jsoup.parse(archiveOf(result).previewHtml()).select("input[type=checkbox]")
        assertEquals(listOf(true, false, true, false), boxes.map { it.hasAttr("checked") })
        assertTrue(boxes.all { it.hasAttr("disabled") })
    }

    @Test fun mobileShareRetainsGeneratedImageAndChecklistBlock() {
        val payload = """{"sharedChecklist":{"title":"Plan","items":[{"label":"Bir","checked":true},{"text":"İki","checked":false}]}}"""
        val content = Gson().toJson("Önce\n\uE212$payload\uE213\nSonra")
        val html = """<script id="__WEB_MOBILE_DATA__">{"conversation":{"messages":[
          {"role":"user","content":"Plan"},
          {"role":"assistant","content":$content,"publicGeneratedImages":[{"url":"$picture","alt":"Şema"}]}
        ]}}</script>"""
        val response = ChatGptConversationParser().parse(html)
        assertEquals(0, response.mediaMessageCount)
        val body = response.messages.last().markdown
        assertTrue(body, body.contains("- [x] Bir\n- [ ] İki"))
        assertTrue(body, body.contains("![Şema](<$picture>)"))
        assertFalse(body.contains("sharedChecklist"))
    }

    @Test fun structuredPartsKeepImagePositionAndReportMissingAttachments() {
        val html = """<script id="__NEXT_DATA__">{"linear_conversation":[
            {"message":{"author":{"role":"user"},"content":{"parts":["A",{"content_type":"image_asset_pointer","url":"$picture"},"B"]}}},
            {"message":{"author":{"role":"assistant"},"content":{"parts":[{"content_type":"image_asset_pointer","asset_pointer":"file-service://unknown"}]}}}
        ]}</script>"""
        val result = ChatGptConversationParser().parse(html)
        assertEquals("A\n\n![Görsel](<$picture>)\n\nB", result.messages.first().markdown)
        assertEquals(1, result.mediaMessageCount)
        assertEquals(MISSING_ATTACHMENT, result.messages.last().markdown)
    }

    @Test fun keepsRenderedExtrasBesideOriginalMarkdown() {
        val html = """<script id="__WEB_MOBILE_DATA__">{"conversation":{"messages":[
           {"role":"user","content":"Başla"},
           {"role":"assistant","source":{"markdown":"**Plan**"},
            "renderedHtml":"<p>Plan</p><img src='/file.jpg'><ul><li><input type='checkbox' checked>Yaz</li></ul>"}
        ]}}</script>"""
        val parsed = ChatGptConversationParser().parse(html)
        assertEquals("**Plan**\n\n![Görsel](<https://chatgpt.com/file.jpg>)\n\n- [x] Yaz", parsed.messages.last().markdown)
    }

    @Test fun imageToolOutputKeepsOnlyVisibleImages() {
        val html = """<script id="__NEXT_DATA__">{"linear_conversation":[
            {"message":{"author":{"role":"user"},"content":{"parts":["Resim"]}}},
            {"message":{"author":{"role":"tool"},"content":{"parts":["internal",{"content_type":"image_asset_pointer","url":"$picture"}]}}},
            {"message":{"author":{"role":"tool"},"metadata":{"is_visually_hidden_from_conversation":true},"content":{"parts":[{"content_type":"image_asset_pointer","url":"$picture"}]}}}
        ]}</script>"""
        val parsed = ChatGptConversationParser().parse(html)
        assertEquals(2, parsed.messages.size)
        assertEquals(Message(Role.ASSISTANT, "![Görsel](<$picture>)"), parsed.messages.last())
    }

    @Test fun geminiCapturesPromptPhotoAndKeepsTaskList() {
        val photo = "https://lh3.googleusercontent.com/photo"
        val payload = """[[null,[[null,null,[["Soru",null,null,null,[[null,null,null,[[null,1,"resim.jpg","$photo"]]]]]],
          [[["id",["- [x] Evet\n- [ ] Hayır"]]],null,null,"id"]]],[false,"Örnek"]]]"""
        val envelope = Gson().toJson(listOf(listOf("wrb.fr", "ujx1Bf", payload)))
        val conversation = requireNotNull(GeminiConversationParser().parseShareResponse(envelope))
        assertEquals(0, conversation.mediaMessageCount)
        assertEquals("Soru\n\n![resim.jpg](<$photo>)", conversation.messages.first().markdown)
        assertEquals("- [x] Evet\n- [ ] Hayır", conversation.messages.last().markdown)
    }

    @Test fun claudeInlinePhotoCanBeSavedAndViewedOffline() {
        val source = """{"chat_messages":[
          {"sender":"human","content":[{"type":"image","source":{"type":"base64","media_type":"image/png","data":"$encoded"}}]},
          {"sender":"assistant","content":[{"type":"checklist","items":[{"text":"Bitti","status":"completed"}]}]}]}"""
        val parsed = PublicShareParser.parse(Provider.CLAUDE, source)
        val imported = archive(ShareLink(Provider.CLAUDE, "example"), parsed)
        val result = ArchiveImages.capture(imported, ImportSettings()) { _, _, _ -> error("Network request") }
        val output = ByteArrayOutputStream()
        result.writeLocal(output)
        val local = output.toString("UTF-8")
        val data = "data:image/png;base64,$encoded"
        assertTrue(local.contains(data))
        assertTrue(local.contains("- [x] Bitti"))
        val preview = Jsoup.parse(result.previewHtml())
        assertEquals(data, preview.selectFirst("img")?.attr("src"))
        assertEquals(1, preview.select("input[checked]").size)
        assertFalse(result.githubMarkdown().contains(encoded))
        assertTrue(result.githubMarkdown().contains(result.images.single().path))
    }

    @Test fun ignoresCodeAndAvoidsRemoteRequestsOutsideProvider() {
        val original = "![A](<$picture>)\n\n![B]($picture)\n\n![U](https://chatgpt.com.example.org/no)\n\n" +
            "~~~md\n![example]($picture)\n~~~\n\n![bad](https://chatgpt.com@evil.org/no)"
        var calls = 0
        val result = ArchiveImages.capture(archiveOf(original), ImportSettings()) { uri, _, _ ->
            calls++
            assertEquals(picture, uri.toString())
            bytes
        }
        assertEquals(1, calls)
        assertEquals(1, result.images.size)
        assertEquals(2, result.unavailableImages)
        assertTrue(result.markdown.contains("~~~md\n![example]($picture)\n~~~"))
        val html = Jsoup.parse(result.previewHtml())
        assertEquals(2, html.select("img[src^=data:]").size)
        assertEquals(0, html.select("img[src^=http]").size)
    }

    @Test fun downloadFailuresInvalidContentAndSizeLimitKeepOtherMessages() {
        val source = "![a](https://chatgpt.com/a) ![b](https://chatgpt.com/b) ![c](https://chatgpt.com/c)\nYanıt"
        val result = ArchiveImages.capture(archiveOf(source), ImportSettings(1)) { uri, limit, _ ->
            when (uri.path) {
                "/a" -> throw IOException()
                "/b" -> "<html>not an image</html>".toByteArray()
                else -> bytes.copyOf(limit + 1)
            }
        }
        assertTrue(result.images.isEmpty())
        assertEquals(3, result.unavailableImages)
        assertEquals(source, result.markdown)
    }

    @Test fun publishesImagesAndMarkdownWithOneNonForcedBranchUpdate() {
        val result = ArchiveImages.capture(archiveOf("![A]($picture)"), ImportSettings()) { _, _, _ -> bytes }
        val calls = mutableListOf<String>()
        val git = GitHubImages { method, path, body ->
            calls.add("$method $path")
            fun sha(c: Char) = JsonObject().apply { addProperty("sha", c.toString().repeat(40)) }
            when {
                path.startsWith("ref/") -> JsonObject().apply { add("object", sha('a')) }
                path.startsWith("commits/") -> JsonObject().apply { add("tree", sha('b')) }
                path == "blobs" -> {
                    assertEquals(encoded, body!!.get("content").asString)
                    sha('c')
                }
                path == "trees" -> {
                    val entries = body!!.getAsJsonArray("tree")
                    assertEquals("conversations/" + result.images.single().path, entries[0].asJsonObject.get("path").asString)
                    assertEquals("conversations/demo.md", entries[1].asJsonObject.get("path").asString)
                    assertEquals(result.githubMarkdown(), entries[1].asJsonObject.get("content").asString)
                    sha('d')
                }
                path == "commits" -> sha('e')
                else -> {
                    assertFalse(body!!.get("force").asBoolean)
                    assertEquals("e".repeat(40), body.get("sha").asString)
                    JsonObject()
                }
            }
        }
        git.upload(result, "demo.md", "main")
        assertEquals("PATCH refs/heads/main", calls.last())
        assertEquals(1, calls.count { it.startsWith("PATCH") })
        val fail = GitHubImages { _, path, _ ->
            if (path == "blobs") throw ArchiveException("Failed")
            check(!path.startsWith("refs/"))
            JsonObject().apply {
                val id = JsonObject().apply { addProperty("sha", "a".repeat(40)) }
                add("object", id)
                add("tree", id)
            }
        }
        assertThrows(ArchiveException::class.java) { fail.upload(result, "demo.md", "main") }
    }
}
