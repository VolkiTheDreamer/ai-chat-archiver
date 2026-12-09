package com.aichatarchiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTextArchiveTest {
    @Test fun pastedTextPreservesSourceAndUsesSeparateFilename() {
        val link = ShareLink(Provider.CLAUDE, "example")
        val copied = "Kullanıcı\nSoru\n\nClaude\nYanıt"
        val archive = browserTextArchive(link, "Örnek sohbet", copied)
        val automatic = Archive(link, archive.title, "", false)
        assertTrue(archive.markdown.contains(link.uri.toString()))
        assertTrue(archive.markdown.endsWith("$copied\n"))
        assertEquals("Örnek sohbet-tarayici.md", archive.filename)
        assertNotEquals(automatic.legacyFilename, archive.legacyFilename)
        assertNotEquals(automatic.githubFilename, archive.githubFilename)
    }
}
