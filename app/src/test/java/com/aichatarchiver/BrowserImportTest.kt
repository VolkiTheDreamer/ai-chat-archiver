package com.aichatarchiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserImportTest {
    private val link = ShareLink(Provider.CLAUDE, "test-snapshot")
    private val source = """
        {"uuid":"test-snapshot","snapshot_name":"Örnek",
         "chat_messages":[{"sender":"human","text":"Soru"},
           {"sender":"assistant","content":[{"type":"text","text":"```kt\nval x = 1\n```\n\n| A |\n|---|\n| B |"}]}]}
    """.trimIndent()

    @Test fun browserSnapshotMatchesAutomaticArchive() {
        val result = BrowserImport.snapshot(link, source)
        assertEquals(archive(link, PublicShareParser.parse(Provider.CLAUDE, source)), result)
        assertTrue(result.markdown.contains("## Kullanıcı\n\nSoru\n\n## Asistan\n\n```kt\nval x = 1\n```"))
        assertTrue(result.markdown.contains("| A |\n|---|\n| B |"))
        assertFalse(result.pastedFromBrowser)
        assertEquals("/api/chat_snapshots/test-snapshot", claudeSnapshotUri(link).path)
    }

    @Test fun rejectsOtherSharesEmptyConversationsAndIncompleteJson() {
        for (invalid in listOf(source.replace("test-snapshot", "other"), """{"uuid":"test-snapshot","chat_messages":[]}""",
            source.dropLast(2), link.uri.toString(), "<html>Verify</html>")) {
            assertThrows(ArchiveException::class.java) { BrowserImport.snapshot(link, invalid) }
        }
    }

    @Test fun supportsJsonViewerSelectionAndPlainTextClipboard() {
        assertEquals(source, BrowserClip("Biçimlendir\n$source", null).snapshotText(link))
        assertEquals(source, BrowserClip("", "<pre>$source</pre>").snapshotText(link))
        assertNull(BrowserClip("normal metin", null).markdown(link))
    }

    @Test fun clipboardHtmlPreservesMarkdownStructure() {
        val html = """<h2>Başlık</h2><pre><code class="language-kt">val x = 1
  return x</code></pre><ol start="3"><li><strong>Bir</strong></li></ol>
<table><tr><th>A</th></tr><tr><td>B</td></tr></table><a href="/help">Yardım</a>
<script>hiddenData()</script><button>Kopyala</button>"""
        val md = requireNotNull(BrowserClip("düz", html).markdown(link))
        for (expected in listOf("## Başlık", "```kt\nval x = 1\n  return x\n```",
            "3. **Bir**", "| A |\n| --- |\n| B |", "[Yardım](<https://claude.ai/help>)")) {
            assertTrue(expected, md.contains(expected))
        }
        assertFalse(md.contains("hiddenData"))
        assertFalse(md.contains("Kopyala"))
    }

    @Test fun enforcesFileAndClipboardLimitUsingUtf8Bytes() {
        val bytes = source.toByteArray()
        assertEquals(source, BrowserImport.readSource(bytes.inputStream(), bytes.size))
        assertThrows(ArchiveException::class.java) { BrowserImport.readSource(bytes.inputStream(), bytes.size - 1) }
        BrowserImport.checkSize("ğ", 2)
        assertThrows(ArchiveException::class.java) { BrowserImport.checkSize("ğ", 1) }
    }
}
