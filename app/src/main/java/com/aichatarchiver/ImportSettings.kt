package com.aichatarchiver

data class ImportSettings(
    val responseLimitMb: Int = DEFAULT_LIMIT,
    val readTimeoutSeconds: Int = DEFAULT_TIMEOUT
) {
    init {
        require(responseLimitMb in LIMIT_RANGE)
        require(readTimeoutSeconds in TIMEOUT_RANGE)
    }

    val responseLimitBytes: Int get() = responseLimitMb * BYTES_PER_MIB
    val readTimeoutMillis: Int get() = readTimeoutSeconds * 1_000

    companion object {
        const val DEFAULT_LIMIT = 32
        const val DEFAULT_TIMEOUT = 60
        const val BYTES_PER_MIB = 1024 * 1024
        val LIMIT_RANGE = 1..128
        val TIMEOUT_RANGE = 5..600
    }
}
