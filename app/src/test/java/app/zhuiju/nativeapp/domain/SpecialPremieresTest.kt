package app.zhuiju.nativeapp.domain

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecialPremieresTest {
    private val item = MediaItem(
        key = "tmdb:tv:224377", id = 224377, kind = MediaKind.SHOW, title = "Harry Potter",
        externalTvdbId = 433637, timeSource = "tvdb-estimated",
        seasons = listOf(Season(1, "Season 1", listOf(
            Episode(1, 1, airDate = "2026-12-26", airTime = "09:00"),
            Episode(1, 2, airDate = "2026-12-26", airTime = "09:00", dateConflict = true),
            Episode(1, 3, airDate = "2027-01-04", airTime = "09:00"),
        ))),
    )

    @Test
    fun harryPotterPremiereOverridesRecurringSundaySlot() {
        val result = normalizeSpecialPremieres(item, ZoneId.of("Asia/Shanghai"))
        val airings = effectiveAirings(result)
        assertEquals(listOf(1, 2, 3), airings.map { it.episode })
        airings.take(2).forEach {
            assertEquals("2026-12-25", it.date.toString())
            assertEquals("16:00", it.time)
            assertFalse(it.estimated)
            assertFalse(it.dateConflict)
        }
        assertEquals("2027-01-04", airings.last().date.toString())
        assertEquals("09:00", airings.last().time)
        assertTrue(airings.last().estimated)
        assertEquals(item.timeSource, result.timeSource)
    }

    @Test
    fun localTimeIsAlwaysDerivedFromTheOriginalInstant() {
        val shanghai = normalizeSpecialPremieres(item, ZoneId.of("Asia/Shanghai"))
        val honolulu = normalizeSpecialPremieres(shanghai, ZoneId.of("Pacific/Honolulu"))
        assertEquals("2026-12-24", honolulu.seasons.single().episodes.first().airDate)
        assertEquals("22:00", honolulu.seasons.single().episodes.first().airTime)
        assertEquals(shanghai, normalizeSpecialPremieres(honolulu, ZoneId.of("Asia/Shanghai")))
    }

    @Test
    fun onlyMatchingEpisodesAreAdjustedAndCustomSchedulesStillWin() {
        val zone = ZoneId.of("Asia/Shanghai")
        val other = item.copy(key = "tmdb:tv:123", id = 123)
        val later = item.copy(seasons = listOf(Season(2, "Season 2", listOf(Episode(2, 1)))))
        assertEquals(other, normalizeSpecialPremieres(other, zone))
        assertEquals(later, normalizeSpecialPremieres(later, zone))
        val custom = CustomSchedule("2026-12-28", airTime = "17:30", totalEpisodes = 1)
        val airing = effectiveAirings(normalizeSpecialPremieres(item, zone), Entry(customSchedule = custom)).single()
        assertEquals("2026-12-28", airing.date.toString())
        assertEquals("17:30", airing.time)
    }
}
