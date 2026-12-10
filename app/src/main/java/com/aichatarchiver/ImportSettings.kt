package com.aichatarchiver

import java.text.Normalizer
import java.util.TreeSet

data class ImportSettings(
    val responseLimitMb: Int = DEFAULT_LIMIT,
    val readTimeoutSeconds: Int = DEFAULT_TIMEOUT,
    val forbiddenWords: String = ""
) {
    init {
        require(responseLimitMb in LIMIT_RANGE)
        require(readTimeoutSeconds in TIMEOUT_RANGE)
    }

    val responseLimitBytes: Int get() = responseLimitMb * BYTES_PER_MIB
    val readTimeoutMillis: Int get() = readTimeoutSeconds * 1_000

    fun matchingForbiddenWords(markdown: String): List<String> {
        if (forbiddenWords.isBlank() || markdown.isEmpty()) return emptyList()
        val seen = TreeSet(String.CASE_INSENSITIVE_ORDER)
        val terms = forbiddenWords.split(',', ';').map { Normalizer.normalize(it.trim(), Normalizer.Form.NFC) }
            .filter { it.isNotEmpty() && seen.add(it) }
        if (terms.isEmpty()) return emptyList()
        val text = Normalizer.normalize(markdown, Normalizer.Form.NFC)
        return terms.filter { text.contains(it, ignoreCase = true) }
    }

    companion object {
        const val DEFAULT_LIMIT = 32
        const val DEFAULT_TIMEOUT = 60
        const val BYTES_PER_MIB = 1024 * 1024
        val LIMIT_RANGE = 1..128
        val TIMEOUT_RANGE = 5..600
    }
}
