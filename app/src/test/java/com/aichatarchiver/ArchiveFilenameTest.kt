package com.aichatarchiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveFilenameTest {
    @Test fun usesTheConversationTitleAndRemovesPathSeparators() {
        val archive = Archive(ShareLink(Provider.GEMINI, "sample1"), "Çalışma / Günlüğü?", "", false)
        assertEquals("Çalışma Günlüğü.md", archive.filename)
        assertTrue(archive.githubFilename.matches(Regex("Çalışma Günlüğü-[0-9a-f]{12}\\.md")))
        assertEquals("gemini-sample1.md", archive.legacyFilename)
        assertNotEquals(archive.githubFilename, archive.copy(link = archive.link.copy(id = "sample2")).githubFilename)
    }

    @Test fun fallsBackForUnsafeTitlesAndBoundsUnicodeLength() {
        val archive = Archive(ShareLink(Provider.CHATGPT, "sample1"), "../?", "", false)
        assertEquals("ChatGPT sohbeti.md", archive.filename)
        assertTrue(archive.copy(title = "𐐀".repeat(140)).githubFilename.toByteArray().size < 255)
    }
}
