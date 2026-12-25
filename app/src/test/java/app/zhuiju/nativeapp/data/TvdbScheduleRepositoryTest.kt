package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import app.zhuiju.nativeapp.domain.effectiveAirings
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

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

        val enriched = runBlocking { TvdbScheduleRepository(relayBase).enrich(item) }

        assertEquals("2026-03-01", enriched.seasons.single().episodes.single().airDate)
        assertEquals(
            listOf("/tvdb/series/123/extended", "/tvdb/series/123/episodes/default?page=0"),
            requests.map { it.first },
        )
        assertTrue(requests.all { it.second == null })
    }

    @Test
    fun relayUsesConfirmedPremiereAndOnlyEstimatesOnTheNetworksRegularDays() = withRelay(
        responseFor = { path ->
            when {
                path.endsWith("/extended") -> 200 to """
                    {"data":{"airsTime":"20:00","airsDays":{"sunday":true,"friday":false},
                        "originalNetwork":{"country":"usa"}}}
                """.trimIndent()
                path.endsWith("/episodes/default?page=0") -> 200 to """
                    {"data":{"episodes":[
                        {"seasonNumber":1,"number":1,"aired":"2026-12-25","runtime":50},
                        {"seasonNumber":1,"number":2,"aired":"2026-12-25","runtime":51},
                        {"seasonNumber":1,"number":3,"aired":"2027-01-03","runtime":52}
                    ]},"links":{"next":null}}
                """.trimIndent()
                else -> 404 to "{}"
            }
        },
    ) { relayBase, _ ->
        val episodes = listOf(
            Episode(1, 1, airDate = "2026-12-25"),
            Episode(1, 2, airDate = "2026-12-25"),
            Episode(1, 3, airDate = "2027-01-03"),
        )
        val show = MediaItem(
            key = "tmdb:tv:224377", id = 224377, kind = MediaKind.SHOW, title = "Harry Potter",
            networkCountry = "US", externalTvdbId = 433637, seasons = listOf(Season(1, "Season 1", episodes)),
        )
        val repository = TvdbScheduleRepository(relayBase)
        val refreshed = runBlocking { repository.enrich(show) }
        val airings = effectiveAirings(refreshed)
        assertEquals(listOf(50, 51, 52), airings.map { it.runtimeMinutes })
        val premiere = Instant.parse("2026-12-25T08:00:00Z").atZone(ZoneId.systemDefault())
        airings.take(2).forEach {
            assertEquals(premiere.toLocalDate(), it.date)
            assertEquals(premiere.toLocalTime().toString(), it.time)
            assertFalse(it.estimated)
        }
        val sunday = Instant.parse("2027-01-04T01:00:00Z").atZone(ZoneId.systemDefault())
        assertEquals(sunday.toLocalDate(), airings.last().date)
        assertEquals(sunday.toLocalTime().toString(), airings.last().time)
        assertTrue(airings.last().estimated)

        val other = show.copy(key = "tmdb:tv:123", id = 123, externalTvdbId = 123, title = "Another series")
        val otherAirings = effectiveAirings(runBlocking { repository.enrich(other) })
        otherAirings.take(2).forEach {
            assertEquals("2026-12-25", it.date.toString())
            assertNull(it.time)
        }
        assertEquals(airings.last().time, otherAirings.last().time)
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

        val enriched = runBlocking { TvdbScheduleRepository(relayBase).enrich(current, previous) }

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
        val server = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                socket.use {
                    val reader = it.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                    val requestLine = reader.readLine() ?: return@use
                    val path = requestLine.split(" ").getOrNull(1).orEmpty()
                    var authorization: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            authorization = line.substringAfter(":").trim()
                        }
                    }
                    synchronized(requests) { requests += path to authorization }
                    val (status, body) = responseFor(path)
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    val head = "HTTP/1.1 $status OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    it.getOutputStream().apply { write(head.toByteArray(StandardCharsets.UTF_8)); write(bytes); flush() }
                }
            }
        }
        try {
            block("http://127.0.0.1:${server.localPort}/tvdb", requests)
        } finally {
            server.close()
            worker.join(1000)
        }
    }
}
