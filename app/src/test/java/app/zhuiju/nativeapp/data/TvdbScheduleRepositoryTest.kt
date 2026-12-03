package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Episode
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvdbScheduleRepositoryTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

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

    @Test
    fun tvdbLoginBodyEncodesTheConfiguredApiKey() {
        val body = JSONObject(tvdbLoginBody("sample-key"))
        assertEquals("sample-key", body.getString("apikey"))
    }
}
