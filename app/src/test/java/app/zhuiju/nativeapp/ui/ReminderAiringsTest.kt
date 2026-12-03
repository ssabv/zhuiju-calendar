package app.zhuiju.nativeapp.ui

import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderAiringsTest {
    @Test
    fun reminderFeedIncludesOnlyActiveEntriesWithRemindersEnabled() {
        val keys = listOf("enabled", "disabled", "dropped")
        val items = keys.associateWith { key ->
            MediaItem(
                key = key,
                id = 1,
                kind = MediaKind.SHOW,
                title = key,
                seasons = listOf(Season(1, "第一季", listOf(Episode(1, 1, airDate = "2026-12-03")))),
            )
        }
        val library = LibrarySnapshot(
            items = items,
            entries = mapOf(
                "enabled" to Entry(tracked = true, remind = true),
                "disabled" to Entry(tracked = true, remind = false),
                "dropped" to Entry(dropped = true, remind = true),
            ),
        )

        assertEquals(listOf("enabled"), trackedAirings(library).map { it.first.key })
    }
}