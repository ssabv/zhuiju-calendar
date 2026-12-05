package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import app.zhuiju.nativeapp.domain.ShowProgress
import app.zhuiju.nativeapp.domain.effectiveAirings
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeNumberingTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun luoMergesTheAliasAndReplacesItsOldCalendarEvent() {
        val old = MediaItem(LUO_XIAOHEI_KEY, 88319, MediaKind.SHOW, "罗小黑战记", seasons = listOf(
            Season(1, "第 1 季", (1..46).map { number ->
                when (number) {
                    40 -> Episode(1, 40, "你想成为怎样的人", airDate = "2021-07-17")
                    46 -> Episode(1, 46, "叮铃当啷噼里啪啦咚锵")
                    else -> Episode(1, number)
                }
            }),
            Season(2, "学前篇", listOf(Episode(2, 6, airDate = "2026-12-05"))),
        ))
        val snapshot = LibrarySnapshot(
            items = mapOf(old.key to old),
            entries = mapOf(old.key to Entry(tracked = true)),
            progress = mapOf(old.key to ShowProgress(mapOf(1 to setOf(40, 46), 2 to setOf(6)))),
        )
        val migrated = checkNotNull(decodeLibrarySnapshot(encodeLibrarySnapshot(snapshot)))
        val normalized = migrated.items.getValue(old.key)
        assertEquals(46, normalized.seasons.single().episodes.size)
        assertEquals(setOf(40, 46), migrated.progress.getValue(old.key).watchedBySeason.getValue(1))
        assertEquals(setOf(1), migrated.progress.getValue(old.key).watchedBySeason.keys)
        val fallback = effectiveAirings(normalized).first { it.episode == 46 }
        assertEquals(LocalDate.of(2026, 12, 5), fallback.date)
        assertNull(fallback.time)

        val tvdb = Episode(3, 6, airDate = "2026-12-04")
        val merged = applyTvdbSchedule(normalized, mapOf((3 to 6) to tvdb), "12:00", shanghai.id, deviceZone = shanghai)
        val airings = effectiveAirings(merged)
        assertEquals(LocalDate.of(2021, 7, 17), airings.first { it.episode == 40 }.date)
        val finale = airings.first { it.episode == 46 }
        assertEquals("S1 E46", finale.episodeLabel)
        assertEquals(LocalDate.of(2026, 12, 4), finale.date)
        assertEquals("12:00", finale.time)
        assertFalse(finale.dateConflict)

        val oldKey = calendarEventKey(old.key, 2, 6)
        val plan = calendarSyncPlan(
            migrated.withRefreshedItem(merged),
            YearMonth.of(2026, 12),
            setOf(oldKey),
            shanghai,
            LocalDate.of(2026, 12, 1),
        )
        assertEquals(setOf(oldKey), plan.staleKeys)
        assertEquals(calendarEventKey(old.key, 1, 46), plan.events.single().key)
    }

    @Test
    fun luoKeepsAnEpisodeWithAnUnrelatedId() {
        val episode = Episode(2, 6, airDate = "2027-03-03", tmdbId = 8765432)
        val item = MediaItem(LUO_XIAOHEI_KEY, 88319, MediaKind.SHOW, "罗小黑战记", seasons = listOf(
            Season(2, "第 2 季", listOf(episode)),
        ))
        assertEquals(item, normalizeLuoEpisodes(item))
    }

    @Test
    fun regroupingPreservesAbsoluteNumbersAndMigratesLegacyProgressOnce() {
        val episodes = (1..85).map { number ->
            Episode(1, number, airDate = LocalDate.of(2024, 1, 1).plusDays(number.toLong()).toString(), tmdbId = number)
        }
        val item = MediaItem(RE_ZERO_KEY, 65942, MediaKind.SHOW, "Re:0", seasons = listOf(Season(1, "第 1 季", episodes)))
        val order = mapOf(1 to (1..25).toList(), 2 to (26..50).toList(), 3 to (51..66).toList(), 4 to (67..85).toList())
        val grouped = checkNotNull(regroupTmdbEpisodes(item, order))
        assertEquals(listOf(25, 25, 16, 19), grouped.seasons.map { it.episodes.size })
        assertEquals("S4 E19（总第 85 集）", effectiveAirings(grouped).last().episodeLabel)
        assertEquals("S2 E1（总第 26 集）", grouped.seasons[1].episodes.first().label)
        assertNull(regroupTmdbEpisodes(item, order + (4 to (66..84).toList())))
        assertNull(regroupTmdbEpisodes(item, order - 4))

        val snapshot = LibrarySnapshot(items = mapOf(item.key to item), progress = mapOf(
            item.key to ShowProgress(mapOf(1 to setOf(1, 26, 85))),
        ))
        val migrated = snapshot.withRefreshedItem(grouped)
        assertEquals(mapOf(1 to setOf(1), 2 to setOf(1), 4 to setOf(19)), migrated.progress.getValue(item.key).watchedBySeason)
        assertEquals(migrated, migrated.withRefreshedItem(grouped))
        assertEquals(grouped.seasons, retainCachedSchedule(item, grouped).seasons)

        val reference = grouped.seasons.flatMap { it.episodes }.associateBy { it.season to it.number }
        assertTrue(matchesTvdbEpisodeOrder(grouped, reference))
        val key = 4 to 19
        assertFalse(matchesTvdbEpisodeOrder(grouped, reference + (key to reference.getValue(key).copy(airDate = "2029-01-01"))))
    }

    @Test
    fun differentSeasonLengthsDoNotBorrowAnUnverifiedEpisodeDate() {
        val undated = Episode(2, 1)
        val item = MediaItem("tmdb:tv:10", 10, MediaKind.SHOW, "剧集", seasons = listOf(
            Season(2, "第 2 季", listOf(undated)),
        ))
        val episodes = mapOf(
            (2 to 1) to Episode(2, 1, airDate = "2021-01-01"),
            (2 to 2) to Episode(2, 2, airDate = "2021-01-08"),
        )
        val merged = applyTvdbSchedule(item, episodes, "20:00", shanghai.id, deviceZone = shanghai)
        assertEquals(undated, merged.seasons.single().episodes.single())
        assertTrue(effectiveAirings(merged).isEmpty())
    }
}
