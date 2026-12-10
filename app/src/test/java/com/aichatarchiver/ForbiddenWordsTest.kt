package com.aichatarchiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ForbiddenWordsTest {
    @Test fun handlesMixedSeparatorsWhitespaceAndDuplicatesInEntryOrder() {
        val settings = ImportSettings(forbiddenWords = " , ŞİFRE ; ; proje adı, şifre ,  ışık; aranmayan, ")
        val markdown = "PROJE ADI için Şifreler ve IŞIK kullanılır. Şifreler tekrar geçer."
        assertEquals(listOf("ŞİFRE", "proje adı", "ışık"), settings.matchingForbiddenWords(markdown))
    }

    @Test fun scansFinalMarkdownIncludingTitleCodeAndLinkDestinations() {
        val markdown = """
            # Ajanda

            [Belge](https://example.org/internal)

            ```kotlin
            val value = "A+B"
            ```
        """.trimIndent()
        val settings = ImportSettings(forbiddenWords = "ajanda; internal; A+B; a.*a")
        assertEquals(listOf("ajanda", "internal", "A+B"), settings.matchingForbiddenWords(markdown))
    }

    @Test fun matchesCanonicallyEquivalentUnicodeAndPreservesAccents() {
        val settings = ImportSettings(forbiddenWords = "şirket; kapı; hâlâ")
        assertEquals(listOf("şirket"), settings.matchingForbiddenWords("S\u0327İRKET hala açık"))
    }

    @Test fun clearingOrEditingListRechecksSameMarkdown() {
        val link = ShareLink(Provider.CLAUDE, "example")
        val archive = browserTextArchive(link, "Taslak", "Personelin parolası.")
        val settings = ImportSettings(forbiddenWords = "parola")
        assertEquals(listOf("parola"), settings.matchingForbiddenWords(archive.markdown))
        assertEquals(listOf("taslak"), settings.copy(forbiddenWords = "taslak").matchingForbiddenWords(archive.markdown))
        for (empty in listOf("", " ; ,  ; ", "mevcut değil")) {
            assertEquals(emptyList<String>(), settings.copy(forbiddenWords = empty).matchingForbiddenWords(archive.markdown))
        }
        assertFalse(archive.markdown.contains("yasak kelime", ignoreCase = true))
    }
}
