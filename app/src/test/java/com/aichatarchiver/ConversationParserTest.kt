package com.aichatarchiver

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatGptConversationParserTest {
    private val parser = ChatGptConversationParser()

    @Test fun mappingExportsOnlyTheSelectedBranchAndPreservesMarkdown() {
        val answer = "### Örnek\n\n```kotlin\nprintln(1)\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n- [docs](https://example.com)"
        val html = """
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"title":"Örnek","current_node":"a","mapping":{
              "r":{"parent":null,"message":null},
              "u":{"parent":"r","message":{"author":{"role":"user"},"content":{"parts":["Bir örnek ver"]}}},
              "hidden":{"parent":"u","message":{"author":{"role":"assistant"},"metadata":{"is_visually_hidden_from_conversation":true},"content":{"parts":["hidden"]}}},
              "other":{"parent":"u","message":{"author":{"role":"assistant"},"content":{"parts":["alternate branch"]}}},
              "a":{"parent":"hidden","message":{"author":{"role":"assistant"},"content":{"parts":[${Gson().toJson(answer)}]}}}
            }}}}
            </script>
        """.trimIndent()
        val conversation = parser.parse(html)
        assertEquals(listOf(Message(Role.USER, "Bir örnek ver"), Message(Role.ASSISTANT, answer)), conversation.messages)
        assertFalse(conversation.needsWarning)
        val result = conversation.markdown(ShareLink(Provider.CHATGPT, "abc123"))
        assertTrue(result.contains("## Kullanıcı\n\nBir örnek ver"))
        assertTrue(result.contains("## Asistan\n\n$answer"))
    }

    @Test fun readsSerializedRouterStreamWithoutExecutingJavaScript() {
        val flat = """[{"_1":2,"_3":4},"title","Example","mapping",{"_5":6,"_7":8},"u",{"_9":-5,"_10":11},"a",{"_9":5,"_10":12},"parent","message",{"_13":14,"_15":16},{"_13":17,"_15":18},"author",{"_19":20},"content",{"_21":22},{"_19":23},{"_21":24},"role","user","parts",[25],"assistant",[26],"Hello","World"]"""
        val script = "<script>window.__reactRouterContext.streamController.enqueue(${Gson().toJson(flat + "\n")});</script>"
        assertEquals(listOf(Message(Role.USER, "Hello"), Message(Role.ASSISTANT, "World")), parser.parse(script).messages)
    }

    @Test fun readsCurrentSharePageJsonAndUsesSharedTitle() {
        val html = """
            <script id="__WEB_MOBILE_DATA__" type="application/json">{
              "conversation":{"title":"","sharedContent":{"title":"Paylaşılan sohbet"},"userMessageCount":2,"messages":[
                {"role":"user","content":"İlk soru"},
                {"role":"assistant","content":"Fallback","source":{"markdown":"**İlk yanıt**"}},
                {"role":"user","content":"İkinci soru"},
                {"role":"assistant","content":"","source":{"dil":{"fallbackMarkdown":"[Son yanıt](https://example.com)"}}}
              ]}
            }</script>
        """.trimIndent()
        val conversation = parser.parse(html)
        assertEquals("Paylaşılan sohbet", conversation.title)
        assertEquals(listOf("İlk soru", "**İlk yanıt**", "İkinci soru", "[Son yanıt](https://example.com)"),
            conversation.messages.map { it.markdown })
        assertFalse(conversation.needsWarning)
    }

    @Test fun rendersSharedWritingBlocksAsMarkdownAndKeepsSurroundingText() {
        val first = """{"fallbackMarkdown":"","sharedWritingBlock":{"kind":"writing","subject":"Takım * güncellemesi","content":"Merhaba ekip,\n\n## Durum\n- Test tamamlandı."}}"""
        val second = """{"fallbackMarkdown":"Yedek metin","sharedWritingBlock":{"kind":"writing","content":""}}"""
        val ordinaryJson = """{"content":"örnek"}"""
        val content = "Önce\n\n\uE212$first\uE213\n\nAra\n\n\uE212$second\uE213\n\n$ordinaryJson"
        val html = """<script id="__WEB_MOBILE_DATA__">{"conversation":{"messages":[
            {"role":"user","content":"Bir taslak yaz."},
            {"role":"assistant","content":${Gson().toJson(content)}}
        ]}}</script>"""
        val conversation = parser.parse(html)
        val markdown = conversation.messages.last().markdown
        assertTrue(markdown.contains("**Konu:** Takım \\* güncellemesi"))
        assertTrue(markdown.contains("Merhaba ekip,\n\n## Durum\n- Test tamamlandı."))
        assertTrue(markdown.contains("Yedek metin"))
        assertTrue(markdown.startsWith("Önce") && markdown.endsWith(ordinaryJson))
        assertFalse(markdown.contains("sharedWritingBlock"))
        assertFalse(conversation.needsWarning)
    }

    @Test fun keepsMediaOnlyMessagesAndAllowsConsecutiveAssistantMessages() {
        val html = """
            <script id="__WEB_MOBILE_DATA__" type="application/json">{
              "conversation":{"userMessageCount":2,"messages":[
                {"role":"user","content":"Soru"},
                {"role":"assistant","content":"İlk yanıt"},
                {"role":"assistant","content":"Devamı","maskedUploads":[]},
                {"role":"user","content":"","maskedUploads":[]},
                {"role":"assistant","content":"","publicGeneratedImages":[{}]}
              ]}
            }</script>
        """.trimIndent()
        val conversation = parser.parse(html)
        assertEquals(5, conversation.messages.size)
        assertEquals(2, conversation.mediaMessageCount)
        assertFalse(conversation.needsWarning)
        assertTrue(conversation.messages.last().markdown.contains("görsel"))
    }

    @Test fun warnsAboutMissingMessagePartsAndUnavailablePages() {
        val html = """
            <script id="__NEXT_DATA__">{"current_node":"a","mapping":{
            "u":{"parent":null,"message":{"author":{"role":"user"},"content":{"parts":["Text",{"asset_pointer":"asset"}]}}},
            "a":{"parent":"u","message":{"author":{"role":"assistant"},"content":{"parts":["Reply"]}}}
            }}</script>
        """.trimIndent()
        assertTrue(parser.parse(html).needsWarning)
        assertTrue(parser.parse("<h1>Not found</h1>").messages.isEmpty())
    }
}

class GeminiConversationParserTest {
    private val parser = GeminiConversationParser()

    @Test fun convertsEachTurnWithFormattingAndSkipsControls() {
        val html = """
            <meta property="og:title" content="Gemini - Shared example">
            <user-query><div class="query-text"><p>Can you show me?</p></div><button>Copy</button></user-query>
            <model-response><message-content>
                <h3>Example</h3>
                <pre><code class="language-python">print("hi")
            print("world")</code></pre>
                <table><tr><th>Name</th><th>Value</th></tr><tr><td>A</td><td>one | two</td></tr></table>
                <ol start="3"><li>Parent<ul><li>Nested</li></ul></li></ol>
                <p><a href="https://example.com/docs">Documentation</a></p>
                <button>Copy</button>
            </message-content></model-response>
            <user-query><div class="query-text">Another question</div></user-query>
            <model-response><div class="markdown"><p><strong>Answer</strong></p></div></model-response>
        """.trimIndent()
        val conversation = parser.parse(html)
        assertEquals("Shared example", conversation.title)
        assertEquals(listOf(Role.USER, Role.ASSISTANT, Role.USER, Role.ASSISTANT), conversation.messages.map { it.role })
        assertEquals("Can you show me?", conversation.messages.first().markdown)
        val answer = conversation.messages[1].markdown
        assertTrue(answer.contains("```python\nprint(\"hi\")\nprint(\"world\")\n```"))
        assertTrue(answer.contains("| Name | Value |\n| --- | --- |\n| A | one \\| two |"))
        assertTrue(answer.contains("3. Parent\n\n   - Nested"))
        assertTrue(answer.contains("[Documentation](<https://example.com/docs>)"))
        assertFalse(answer.contains("Copy"))
        assertEquals("**Answer**", conversation.messages.last().markdown)
        assertFalse(conversation.needsWarning)
    }

    @Test fun parsesFramedPublicShareResponseInOrderWithSelectedCandidate() {
        val payload = """
            [[null,[
              [null,null,[["First question"]],[[["alternative",["Not selected"]],["chosen",["- Answer"]]],null,null,"chosen"]],
              [null,null,[["Second question"]],[[["next",["| A |\n| --- |\n| B |"]]],null,null,"next"]]
            ],[false,"Public share"]]]
        """.trimIndent()
        val envelope = Gson().toJson(listOf(listOf("wrb.fr", "ujx1Bf", payload)))
        val response = ")]}'\n\n${envelope.length}\n$envelope\n"
        val conversation = checkNotNull(parser.parseShareResponse(response))
        assertEquals("Public share", conversation.title)
        assertEquals(listOf("First question", "- Answer", "Second question", "| A |\n| --- |\n| B |"),
            conversation.messages.map { it.markdown })
        assertFalse(conversation.needsWarning)
        assertNull(parser.parseShareResponse(")]}'\n\n[[\"wrb.fr\",\"ujx1Bf\",null]]"))
    }

    @Test fun reportsPromptAttachmentsSeparatelyFromMissingText() {
        val payload = """[[null,[[null,null,[["Soru",null,null,null,[{}]]],[[["chosen",["Yanıt"]]],null,null,"chosen"]]],
            [false,"Örnek"]]]"""
        val envelope = Gson().toJson(listOf(listOf("wrb.fr", "ujx1Bf", payload)))
        val result = checkNotNull(parser.parseShareResponse(envelope))
        assertEquals(2, result.messages.size)
        assertEquals(1, result.mediaMessageCount)
        assertTrue(result.messages.first().markdown.contains("Dosya veya görsel"))
        assertFalse(result.needsWarning)
    }

    @Test fun detectsEmptyTurnsAndAttachments() {
        val partial = parser.parse("<user-query>Read this<img src='https://example.com/file'></user-query><model-response></model-response>")
        assertTrue(partial.needsWarning)
        assertEquals(1, partial.messages.size)
        assertTrue(parser.parse("<title>Sign in</title>").needsWarning)
    }
}

class ShareLinkTest {
    @Test fun recognizesCanonicalAndShortLinksWithoutTrackingParameters() {
        assertEquals(ShareLink(Provider.CHATGPT, "abc-123"), ShareLink.from("Sohbet: (https://chat.openai.com/share/abc-123?tracking=abc)."))
        assertEquals(ShareLink(Provider.GEMINI, "abc123"), ShareLink.from("https://g.co/gemini/share/abc123"))
        assertNull(ShareLink.from("https://chatgpt.com.example.com/share/abc123"))
        assertNull(ShareLink.from("https://name@chatgpt.com/share/abc123"))
        assertNull(ShareLink.from("https://gemini.google.com:444/share/abc123"))
    }
}
