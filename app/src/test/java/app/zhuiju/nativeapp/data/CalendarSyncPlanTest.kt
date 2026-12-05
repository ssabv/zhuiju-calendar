package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import app.zhuiju.nativeapp.domain.SubscribeResult
import app.zhuiju.nativeapp.domain.subscribe
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarSyncPlanTest {
    @Test
    fun planExcludesPastAiringsButKeepsTodayAndFutureAirings() {
        val zoneId = ZoneId.systemDefault()
        val today = LocalDate.of(2026, 12, 1)
        val yesterdayKey = "zhuiju:show:s1:e1"
        val snapshot = snapshot(
            item(
                "show",
                listOf(
                    episode(1, today.minusDays(1).toString()),
                    episode(2, today.toString(), "00:00"),
                    episode(3, today.plusDays(1).toString()),
                ),
            ),
            entries = mapOf("show" to Entry(tracked = true)),
        )

        val plan = calendarSyncPlan(
            snapshot,
            YearMonth.from(today),
            setOf(yesterdayKey),
            zoneId,
            today,
        )

        assertEquals(listOf("zhuiju:show:s1:e2", "zhuiju:show:s1:e3"), plan.events.map { it.key })
        assertEquals(setOf(yesterdayKey), plan.staleKeys)
    }

    @Test
    fun planIncludesOnlyCurrentMonthAiringsWithActiveRemindersAndDeletesStaleKeys() {
        val month = YearMonth.of(2026, 12)
        val snapshot = snapshot(
            item("active", listOf(episode(1, "2026-12-10"), episode(2, "2027-01-03"))),
            item("disabled", listOf(episode(1, "2026-12-11"))),
            item("dropped", listOf(episode(1, "2026-12-12"))),
            entries = mapOf(
                "active" to Entry(tracked = true, remind = true),
                "disabled" to Entry(tracked = true, remind = false),
                "dropped" to Entry(tracked = false, dropped = true, remind = true),
            ),
        )

        val plan = calendarSyncPlan(
            snapshot,
            month,
            setOf("zhuiju:active:s1:e2", "zhuiju:disabled:s1:e1", "zhuiju:dropped:s1:e1", "zhuiju:stale:s1:e1"),
            today = LocalDate.of(2026, 12, 1),
        )

        assertEquals(listOf("zhuiju:active:s1:e1"), plan.events.map { it.key })
        assertEquals(
            setOf("zhuiju:active:s1:e2", "zhuiju:disabled:s1:e1", "zhuiju:dropped:s1:e1", "zhuiju:stale:s1:e1"),
            plan.staleKeys,
        )
    }

    @Test
    fun anExistingSubscriptionProducesAnEventWhenAnAiringDateBecomesKnown() {
        val month = YearMonth.of(2026, 12)
        val show = item("show", listOf(Episode(1, 1)))
        val subscription = subscribe(LibrarySnapshot(), show) as SubscribeResult.Added
        assertTrue(calendarSyncPlan(subscription.snapshot, month, emptySet(), today = LocalDate.of(2026, 12, 1)).events.isEmpty())

        val scheduledShow = item("show", listOf(episode(1, "2026-12-12")))
        val updated = subscription.snapshot.copy(items = mapOf(show.key to scheduledShow))
        assertEquals("zhuiju:show:s1:e1", calendarSyncPlan(updated, month, emptySet(), today = LocalDate.of(2026, 12, 1)).events.single().key)
    }

    @Test
    fun movieReleaseDateOutsideTheRequestedMonthStillSynces() {
        val movie = MediaItem(
            key = "tmdb:movie:9",
            id = 9,
            kind = MediaKind.MOVIE,
            title = "未来电影",
            firstAirDate = "2027-03-05",
            runtimeMinutes = 118,
        )
        val library = LibrarySnapshot(
            items = mapOf(movie.key to movie),
            entries = mapOf(movie.key to Entry(tracked = true, remind = true)),
        )

        val event = calendarSyncPlan(
            library,
            YearMonth.of(2026, 12),
            emptySet(),
            ZoneId.of("Asia/Shanghai"),
            LocalDate.of(2026, 12, 1),
        ).events.single()

        assertEquals("zhuiju:tmdb:movie:9:release", event.key)
        assertEquals("未来电影", event.title)
        assertTrue(event.allDay)
        assertEquals("UTC", event.timeZoneId)
        assertEquals(Instant.parse("2027-03-05T00:00:00Z").toEpochMilli(), event.startMillis)
        assertEquals(Instant.parse("2027-03-06T00:00:00Z").toEpochMilli(), event.endMillis)
    }

    @Test
    fun eventIdentityRemainsStableWhenAiringDateChanges() {
        val oldPlan = calendarSyncPlan(
            snapshot(item("show", listOf(episode(1, "2026-12-10"))), entries = mapOf("show" to Entry(tracked = true))),
            YearMonth.of(2026, 12),
            emptySet(),
            today = LocalDate.of(2026, 12, 1),
        )
        val updatedPlan = calendarSyncPlan(
            snapshot(item("show", listOf(episode(1, "2026-12-14"))), entries = mapOf("show" to Entry(tracked = true))),
            YearMonth.of(2026, 12),
            setOf(oldPlan.events.single().key),
            today = LocalDate.of(2026, 12, 1),
        )

        assertEquals(oldPlan.events.single().key, updatedPlan.events.single().key)
        assertTrue(oldPlan.events.single().startMillis != updatedPlan.events.single().startMillis)
        assertFalse(updatedPlan.events.single().key in updatedPlan.staleKeys)
    }

    @Test
    fun duplicateAiringsProduceOneEventForTheStableKey() {
        val snapshot = snapshot(
            item("show", listOf(episode(1, "2026-12-10"), episode(1, "2026-12-14"))),
            entries = mapOf("show" to Entry(tracked = true)),
        )

        val plan = calendarSyncPlan(
            snapshot,
            YearMonth.of(2026, 12),
            setOf("zhuiju:show:s1:e1"),
            today = LocalDate.of(2026, 12, 1),
        )

        assertEquals(1, plan.events.size)
        assertEquals("zhuiju:show:s1:e1", plan.events.single().key)
        assertTrue(plan.staleKeys.isEmpty())
    }

    @Test
    fun dateOnlyAndLegacyTvdbAiringsSyncAsAllDayEvents() {
        val legacy = item("legacy", listOf(episode(1, "2026-12-03"))).copy(timeSource = "tvdb")
        val conflict = item("conflict", listOf(Episode(1, 1, airDate = "2026-12-03", dateConflict = true)))
        val library = snapshot(legacy, conflict, entries = mapOf("legacy" to Entry(tracked = true), "conflict" to Entry(tracked = true)))

        val events = calendarSyncPlan(
            library,
            YearMonth.of(2026, 12),
            emptySet(),
            ZoneId.of("Asia/Shanghai"),
            LocalDate.of(2026, 12, 1),
        ).events

        assertEquals(2, events.size)
        for (event in events) {
            assertTrue(event.allDay)
            assertEquals("UTC", event.timeZoneId)
            assertEquals(Instant.parse("2026-12-03T00:00:00Z").toEpochMilli(), event.startMillis)
            assertEquals(Instant.parse("2026-12-04T00:00:00Z").toEpochMilli(), event.endMillis)
        }
        assertTrue(events.first { it.key.startsWith("zhuiju:conflict:") }.description.contains("播出日期待核对"))
    }

    @Test
    fun estimatedTvdbTimeStillProducesATimedEvent() {
        val show = item("show", listOf(episode(1, "2026-12-03"))).copy(timeSource = "tvdb-estimated")
        val library = snapshot(show, entries = mapOf("show" to Entry(tracked = true)))

        val event = calendarSyncPlan(
            library,
            YearMonth.of(2026, 12),
            emptySet(),
            ZoneId.of("Asia/Shanghai"),
            LocalDate.of(2026, 12, 1),
        ).events.single()

        assertFalse(event.allDay)
        assertEquals(Instant.parse("2026-12-03T12:30:00Z").toEpochMilli(), event.startMillis)
        assertTrue(event.description.contains("播出时间为估算"))
    }

    private fun snapshot(vararg items: MediaItem, entries: Map<String, Entry> = emptyMap()) =
        LibrarySnapshot(items = items.associateBy { it.key }, entries = entries)

    private fun item(key: String, episodes: List<Episode>) = MediaItem(
        key = key,
        id = 1,
        kind = MediaKind.SHOW,
        title = key,
        seasons = listOf(Season(1, "第一季", episodes)),
    )

    private fun episode(number: Int, date: String, time: String = "20:30") = Episode(1, number, name = "Episode $number", airDate = date, airTime = time)
}
