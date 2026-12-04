package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvdbScheduleRepositoryTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun relayReceivesOnlyAllowlistedGetRequestsWithoutAuthorization() = withRelay(
        responseFor = { path ->
            when {
                path == "/tvdb/series/123/extended" ->
                    200 to """{"data":{"airsTime":"","timeZone":"UTC"}}"""
                path == "/tvdb/series/123/episodes/default?page=0" ->
                    200 to """{"data":{"episodes":[{"seasonNumber":1,"number":1,"aired":"2026-03-01","runtime":42}]},"links":{"next":null}}"""
                else -> 404 to "{}"
            }
        },
    ) { relayBase, requests ->
        val item = MediaItem(
            key = "tmdb:tv:123",
            id = 123,
            kind = MediaKind.SHOW,
            title = "Example",
            seasons = listOf(Season(1, "Season 1", listOf(Episode(1, 1)))),
            externalTvdbId = 123,
        )

        val enriched = TvdbScheduleRepository(relayBase).enrich(item)

        assertEquals("2026-03-01", enriched.seasons.single().episodes.single().airDate)
        assertEquals(
            listOf("/tvdb/series/123/extended", "/tvdb/series/123/episodes/default?page=0"),
            requests.map { it.first },
        )
        assertTrue(requests.all { it.second == null })
    }

    @Test
    fun relayFailureRetainsCachedScheduleWithoutAttemptingClientLogin() = withRelay(
        responseFor = { 503 to "{}" },
    ) { relayBase, requests ->
        val current = MediaItem(
            key = "tmdb:tv:123",
            id = 123,
            kind = MediaKind.SHOW,
            title = "Example",
            seasons = listOf(Season(1, "Season 1", listOf(Episode(1, 1)))),
            externalTvdbId = 123,
        )
        val previous = current.copy(
            seasons = listOf(Season(1, "Season 1", listOf(Episode(1, 1, airDate = "2026-04-04", airTime = "19:30")))),
            timeSource = "tvdb-estimated",
        )

        val enriched = TvdbScheduleRepository(relayBase).enrich(current, previous)

        assertEquals("2026-04-04", enriched.seasons.single().episodes.single().airDate)
        assertEquals("19:30", enriched.seasons.single().episodes.single().airTime)
        assertEquals(listOf("/tvdb/series/123/extended"), requests.map { it.first })
        assertTrue(requests.all { it.second == null })
    }

    @Test
    fun japaneseNetworkTimeConvertsToShanghaiTime() {
        val zone = resolveTvdbTimeZone("", "jpn", "JP")
        val episode = mergeTvdbEpisodeSchedule(Episode(1, 10, airDate = "2026-12-03"), "2026-12-03", "21:30", zone, shanghai)
        assertEquals("2026-12-03", episode.airDate)
        assertEquals("20:30", episode.airTime)
        assertFalse(episode.dateConflict)
    }

    @Test
    fun explicitTimeZoneAndTwoLetterCountryCodesStillWork() {
        assertEquals("America/Los_Angeles", resolveTvdbTimeZone("America/Los_Angeles", "usa", null))
        assertEquals("Asia/Tokyo", resolveTvdbTimeZone("null", "JP", "jpn"))
    }

    @Test
    fun networkCountryAloneDoesNotSupplyATimeZone() {
        assertNull(resolveTvdbTimeZone("", "usa", null))
        assertNull(resolveTvdbTimeZone("", "usa", "ES"))
        assertNull(resolveTvdbTimeZone("", "", "JP"))
        val episode = mergeTvdbEpisodeSchedule(Episode(1, 4, airDate = "2022-05-06"), "2022-05-06", "09:00", null, shanghai)
        assertEquals("2022-05-06", episode.airDate)
        assertNull(episode.airTime)
    }

    @Test
    fun conflictingEpisodeDatesKeepTheTmdbDateAndClearTheClock() {
        val zone = resolveTvdbTimeZone("", "aus", "AU")
        val episode = mergeTvdbEpisodeSchedule(Episode(1, 3, airDate = "2024-08-14"), "2024-08-28", "20:30", zone, shanghai)
        assertEquals("2024-08-14", episode.airDate)
        assertNull(episode.airTime)
        assertTrue(episode.dateConflict)
    }

    @Test
    fun verifiedNetworkCanMoveAnAiringToTheNextDayAcrossTimeZones() {
        val zone = resolveTvdbTimeZone("", "deu", "DE")
        val episode = mergeTvdbEpisodeSchedule(Episode(1, 1), "2024-08-12", "20:15", zone, shanghai)
        assertEquals("2024-08-13", episode.airDate)
        assertEquals("02:15", episode.airTime)
    }

    @Test
    fun showTimeRequiresATvdbEpisodeDate() {
        val episode = mergeTvdbEpisodeSchedule(Episode(1, 1, airDate = "2026-12-03"), "null", "21:30", "Asia/Tokyo", shanghai)
        assertEquals("2026-12-03", episode.airDate)
        assertNull(episode.airTime)
    }

    private fun withRelay(
        responseFor: (String) -> Pair<Int, String>,
        block: (String, List<Pair<String, String?>>) -> Unit,
    ) {
        val requests = mutableListOf<Pair<String, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val path = exchange.requestURI.path + exchange.requestURI.rawQuery?.let { "?$it" }.orEmpty()
                requests += path to exchange.requestHeaders.getFirst("Authorization")
                val (status, body) = responseFor(path)
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/tvdb", requests)
        } finally {
            server.stop(0)
        }
    }
}
