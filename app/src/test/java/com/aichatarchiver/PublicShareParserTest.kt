package com.aichatarchiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PublicShareParserTest {
    @Test fun recognizesMobileAndCopiedLinksWithoutLookingLikeAnotherDomain() {
        val gemini = ShareLink(Provider.GEMINI, "abcdef12")
        assertEquals(gemini, ShareLink.from("Gemini: https://gemini.google.com/u/1/share/abcdef12/?hl=tr\u2069"))
        assertEquals(gemini, ShareLink.from("gemini.google.com/share/abcdef12"))
        assertEquals(gemini, ShareLink.from("https://g.co/gemini/share/abcdef12"))
        assertEquals("share.google", ShareLink.from("https://share.google/abcdef12")?.googleShortLinkHost)
        val geminiShort = checkNotNull(ShareLink.from("https://share.gemini.google/Abcdef123456"))
        assertEquals(ShareLink(Provider.GEMINI, "Abcdef123456", "share.gemini.google"), geminiShort)
        assertEquals("https://share.gemini.google/Abcdef123456", geminiShort.uri.toString())
        assertNull(ShareLink.from("https://share.gemini.google.example.com/Abcdef123456"))
        assertNull(ShareLink.from("https://gemini.google.com/app/abcdef12"))
        assertNull(ShareLink.from("https://example.net/gemini.google.com/share/abcdef12"))
        assertNull(ShareLink.from("https://gemini.google.com/share/%2F.."))
        assertEquals(ShareLink(Provider.QWEN, "abc-def"), ShareLink.from("https://chat.qwenlm.ai/share/chat/abc-def"))
        assertEquals(Provider.POE, ShareLink.from("https://poe.com/s/abcdefgh")?.provider)
        assertEquals(Provider.CLAUDE, ShareLink.from("https://claude.ai/share/abc-def")?.provider)
        assertEquals(Provider.GROK, ShareLink.from("https://grok.com/share/abc_def")?.provider)
        assertEquals(Provider.DEEPSEEK, ShareLink.from("https://chat.deepseek.com/share/abcdefgh")?.provider)
        assertEquals(Provider.PERPLEXITY, ShareLink.from("https://perplexity.ai/search/a%C3%A7%C4%B1k-konusu")?.provider)
    }

    @Test fun extractsVisibleTextAcrossProviderFormats() {
        val samples = mapOf(
            Provider.CLAUDE to """{"snapshot_name":"Örnek","chat_messages":[{"sender":"human","text":"Soru"},{"sender":"assistant","content":[{"type":"thinking","text":"Gizli"},{"type":"text","text":"**Yanıt**"}]}]}""",
            Provider.GROK to """{"conversation":{"title":"Örnek"},"responses":[{"sender":"human","message":"Soru"},{"sender":"assistant","message":"Gizli","isControl":true},{"sender":"assistant","message":"**Yanıt**"}]}""",
            Provider.DEEPSEEK to """{"data":{"biz_data":{"title":"Örnek","messages":[{"role":"USER","fragments":[{"type":"REQUEST","content":"Soru"}]},{"role":"ASSISTANT","fragments":[{"type":"THINK","content":"Gizli"},{"type":"RESPONSE","content":"**Yanıt**"}]}]}}}""",
            Provider.PERPLEXITY to """{"thread_metadata":{"title":"Örnek"},"entries":[{"query_str":"Soru","text":"[{\"step_type\":\"FINAL\",\"content\":{\"answer\":\"{\\\"answer\\\":\\\"**Yanıt**\\\"}\"}}]"}]}""",
            Provider.POE to """<script id="__NEXT_DATA__">{"props":{"pageProps":{"data":{"mainQuery":{"chatShare":{"chatBot":{"displayName":"Örnek"},"messagesConnection":{"edges":[{"node":{"author":"human","text":"Soru"}},{"node":{"author":"bot","text":"**Yanıt**"}}]}}}}}}}</script>""",
            Provider.QWEN to """{"data":{"title":"Örnek","chat":{"messages":[{"role":"user","content":"Soru"},{"role":"assistant","content":"","content_list":[{"phase":"thinking_summary","content":"Gizli"},{"phase":"answer","content":"**Yanıt**"}]}]}}}"""
        )
        for ((provider, payload) in samples) {
            val result = checkNotNull(PublicShareParser.parse(provider, payload)) { provider.label }
            assertEquals(provider.label, "Örnek", result.title)
            assertEquals(provider.label, listOf(Message(Role.USER, "Soru"), Message(Role.ASSISTANT, "**Yanıt**")), result.messages)
            assertFalse(provider.label, result.needsWarning)
        }
    }
}
