package app.zhuiju.nativeapp.domain

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingRulesTest {
    private fun show(key: String = "tmdb:1", episodes: List<Episode> = listOf(Episode(1, 1, airDate = "2026-12-03"))) =
        MediaItem(key, 1, MediaKind.SHOW, "剧集", seasons = listOf(Season(1, "第一季", episodes)))

    @Test fun subscriptionDoesNotRequireAnUpcomingEpisode() {
        val scheduled = show()
        val pastOnly = show("tmdb:tv:2", listOf(Episode(1, 1, airDate = "2026-12-02")))
        val undated = show("tmdb:tv:3", listOf(Episode(1, 1)))
        val noEpisodes = show("tmdb:tv:4", emptyList())
        for (item in listOf(scheduled, pastOnly, undated, noEpisodes)) {
            val result = subscribe(LibrarySnapshot(), item) as SubscribeResult.Added
            assertTrue(result.snapshot.entries.getValue(item.key).tracked)
        }
    }

    @Test fun movieAndShowWithSameTmdbIdCanBeSubscribedIndependently() {
        val show = show(tmdbMediaKey(1, MediaKind.SHOW))
        val movie = MediaItem(tmdbMediaKey(1, MediaKind.MOVIE), 1, MediaKind.MOVIE, "电影")
        val showSubscription = subscribe(LibrarySnapshot(), show) as SubscribeResult.Added
        val bothSubscriptions = subscribe(showSubscription.snapshot, movie) as SubscribeResult.Added
        assertEquals(setOf(show.key, movie.key), bothSubscriptions.snapshot.entries.keys)
        assertEquals(2, activeTrackingCount(bothSubscriptions.snapshot))
    }

    @Test fun movieReleaseDateIsASingleKnownAiringWithoutSeasons() {
        val movie = MediaItem(
            tmdbMediaKey(7, MediaKind.MOVIE),
            7,
            MediaKind.MOVIE,
            "电影",
            firstAirDate = "2027-03-05",
            runtimeMinutes = 118,
        )

        val airings = effectiveAirings(movie)

        assertEquals(1, airings.size)
        assertEquals(LocalDate.parse("2027-03-05"), airings.single().date)
        assertEquals(118, airings.single().runtimeMinutes)
        assertFalse(airings.single().estimated)
        assertTrue(movie.seasons.isEmpty())
    }

    @Test fun activeSubscriptionsRespectLimitAndDroppedEntriesFreeASlot() {
        val entries = (1..20).associate { "tmdb:$it" to Entry(tracked = true) }
        val snapshot = LibrarySnapshot(entries = entries)
        assertEquals(SubscribeResult.AtLimit, subscribe(snapshot, show("tmdb:21")))
        assertEquals(19, activeTrackingCount(markDropped(snapshot, "tmdb:1")))
    }

    @Test fun resubscribingReenablesTheUpdateReminder() {
        val item = show()
        val snapshot = LibrarySnapshot(entries = mapOf(item.key to Entry(remind = false)))

        val result = subscribe(snapshot, item) as SubscribeResult.Added

        assertTrue(result.snapshot.entries[item.key]?.remind == true)
    }

    @Test fun restoringDroppedEntryCannotExceedTheFreeTrackingLimit() {
        val activeEntries = (1..20).associate { "tmdb:$it" to Entry(tracked = true) }
        val snapshot = LibrarySnapshot(entries = activeEntries + ("tmdb:dropped" to Entry(dropped = true, remind = false)))

        val restored = restoreDropped(snapshot, "tmdb:dropped")

        assertEquals(20, activeTrackingCount(restored))
        assertTrue(restored.entries["tmdb:dropped"]?.dropped == true)

        val belowLimit = snapshot.copy(entries = snapshot.entries - "tmdb:20")
        val restoredBelowLimit = restoreDropped(belowLimit, "tmdb:dropped")
        assertEquals(20, activeTrackingCount(restoredBelowLimit))
        assertTrue(restoredBelowLimit.entries["tmdb:dropped"]?.tracked == true)
        assertTrue(restoredBelowLimit.entries["tmdb:dropped"]?.remind == true)
    }

    @Test fun customWeeklyScheduleHonorsWeekdaysAndEpisodeCount() {
        val schedule = CustomSchedule("2026-12-01", "week", 1, weekdays = listOf(2, 5), totalEpisodes = 3)
        assertEquals(
            listOf("2026-12-01", "2026-12-04", "2026-12-08"),
            customAirings("custom:1", schedule).map { it.date.toString() },
        )
    }

    @Test fun customDailyScheduleHonorsRepeatInterval() {
        val schedule = CustomSchedule("2026-12-01", "day", 2, totalEpisodes = 3)
        assertEquals(
            listOf("2026-12-01", "2026-12-03", "2026-12-05"),
            customAirings("custom:1", schedule).map { it.date.toString() },
        )
    }

    @Test fun customWeekdayScheduleHonorsMultiWeekInterval() {
        val schedule = CustomSchedule("2026-12-01", "week", 2, weekdays = listOf(2, 5), totalEpisodes = 5)
        assertEquals(
            listOf("2026-12-01", "2026-12-04", "2026-12-15", "2026-12-18", "2026-12-29"),
            customAirings("custom:1", schedule).map { it.date.toString() },
        )
    }

    @Test fun longWeeklyIntervalsGenerateTheRequestedEpisodeCount() {
        val start = LocalDate.parse("2026-12-01")
        val schedule = CustomSchedule(start.toString(), repeatInterval = 99, totalEpisodes = 10)
        val airings = customAirings("custom:1", schedule)

        assertEquals(10, airings.size)
        assertEquals(start.plusDays(9L * 7 * 99), airings.last().date)
    }

    @Test fun customIntervalsAreBoundedToTheMaximumTheEditorAccepts() {
        val start = LocalDate.parse("2026-12-01")
        val schedule = CustomSchedule(start.toString(), repeatInterval = 999, totalEpisodes = 2)

        assertEquals(
            listOf(start, start.plusDays(7L * 99)),
            customAirings("custom:1", schedule).map { it.date },
        )
    }

    @Test fun watchedEpisodesAreIsolatedBySeasonAndDropKeepsHistory() {
        val first = show()
        val withSeasonOne = setWatched(LibrarySnapshot(items = mapOf(first.key to first)), first.key, 1, 1, true)
        val withSeasonTwo = setWatched(withSeasonOne, first.key, 2, 1, true)
        val dropped = markDropped(withSeasonTwo.copy(entries = mapOf(first.key to Entry(tracked = true))), first.key)
        assertEquals(setOf(1), dropped.progress[first.key]?.watchedBySeason?.get(1))
        assertEquals(setOf(1), dropped.progress[first.key]?.watchedBySeason?.get(2))
        assertTrue(dropped.entries[first.key]?.dropped == true)
    }

    @Test fun watchTimeUsesPerEpisodeRuntimeAndFortyFiveMinuteFallback() {
        val item = show(episodes = listOf(Episode(1, 1, runtimeMinutes = 55), Episode(1, 2)))
        assertEquals(100, watchedMinutes(item, ShowProgress(mapOf(1 to setOf(1, 2)))))
    }

    @Test fun sourceTimeIsConvertedThroughInstantToDeviceZoneAcrossMidnight() {
        val result = toLocalAiringTime("2026-03-08", "20:00", "America/Los_Angeles", ZoneId.of("Asia/Shanghai"))
        assertEquals(LocalDate.parse("2026-03-09"), result?.toLocalDate())
        assertEquals("11:00", result?.toLocalTime()?.toString())
    }
}
