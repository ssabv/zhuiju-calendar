package app.zhuiju.nativeapp.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TmdbRepositoryErrorTest {
    @Test
    fun emptyOrMissingHttpErrorBodyUsesReadableFallback() {
        assertEquals("TMDB 请求失败 (503)", tmdbErrorMessage(503, null))
        assertEquals("TMDB 请求失败 (503)", tmdbErrorMessage(503, "  "))
    }

    @Test
    fun structuredAndPlainTextErrorsArePreserved() {
        assertEquals("Invalid API key", tmdbErrorMessage(401, "response", "Invalid API key"))
        assertEquals("Service Unavailable", tmdbErrorMessage(503, "  Service Unavailable  "))
    }
}