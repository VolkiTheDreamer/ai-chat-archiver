package com.aichatarchiver

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportSettingsTest {
    @Test fun convertsConfiguredLimitsToNetworkUnits() {
        val settings = ImportSettings(128, 600)
        assertEquals(134_217_728, settings.responseLimitBytes)
        assertEquals(600_000, settings.readTimeoutMillis)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeLimits() {
        ImportSettings(129, 60)
    }
}
