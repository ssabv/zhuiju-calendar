package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.activeTrackingCount
import app.zhuiju.nativeapp.domain.nextAiring
import app.zhuiju.nativeapp.ui.trackedAirings
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySnapshotJsonTest {
    @Test
    fun cachedPremiereIsRepairedOfflineForTheFeedAndSystemCalendar() {
        val key = "tmdb:tv:224377"
        val legacyJson = """
            {
              "items":{"$key":{"key":"$key","id":224377,"kind":"SHOW","title":"哈利·波特",
                "originalTitle":"Harry Potter","summary":"","status":"","genres":[],
                "timeSource":"tvdb-estimated","sourceAirTime":"20:00","sourceTimeZone":"America/New_York",
                "seasons":[{"number":1,"name":"第一季","episodes":[
                  {"season":1,"number":1,"name":"大难不死的男孩","overview":"","airDate":"2026-12-26","airTime":"09:00"},
                  {"season":1,"number":2,"name":"分院帽","overview":"","airDate":"2026-12-26","airTime":"09:00"},
                  {"season":1,"number":3,"name":"第 3 集","overview":"","airDate":"2027-01-04","airTime":"09:00"}
                ]}]}},
              "entries":{"$key":{"tracked":true,"remind":true}},
              "progress":{"$key":{"watchedBySeason":{"1":[1]}}}
            }
        """.trimIndent()
        val zone = ZoneId.of("Asia/Shanghai")
        val snapshot = checkNotNull(decodeLibrarySnapshot(legacyJson, zone))
        assertEquals(snapshot, decodeLibrarySnapshot(encodeLibrarySnapshot(snapshot), zone))
        assertEquals(setOf(1), snapshot.progress.getValue(key).watchedBySeason[1])
        val premiere = LocalDate.of(2026, 12, 25)
        val today = premiere.plusDays(1)
        val feed = trackedAirings(snapshot).map { it.second }
        assertEquals(listOf(1, 2), feed.filter { it.date == premiere }.map { it.episode })
        assertTrue(feed.none { it.date == today })
        assertEquals(3, nextAiring(snapshot.items.getValue(key), today = today)?.episode)

        val oldKeys = setOf(calendarEventKey(key, 1, 1), calendarEventKey(key, 1, 2))
        val month = YearMonth.from(premiere)
        val onPremiereDay = calendarSyncPlan(snapshot, month, oldKeys, zone, premiere)
        assertEquals(oldKeys, onPremiereDay.events.map { it.key }.toSet())
        onPremiereDay.events.forEach {
            assertEquals(Instant.parse("2026-12-25T08:00:00Z").toEpochMilli(), it.startMillis)
            assertFalse(it.allDay)
            assertFalse(it.description.contains("估算"))
        }
        val nextDay = calendarSyncPlan(snapshot, month, oldKeys, zone, today)
        assertEquals(oldKeys, nextDay.staleKeys)
        assertTrue(nextDay.events.isEmpty())
    }

    @Test fun oldWantAndLikedEntriesBecomeSubscriptionsAndKeepTheirProgress() {
        val itemDefaults = """
            "originalTitle":"","summary":"","status":"","genres":[],"seasons":[],"timeSource":"tmdb-estimated"
        """.trimIndent()
        val legacyJson = """
            {
              "items": {
                "tmdb:1": {"key":"tmdb:1","id":1,"kind":"SHOW","title":"剧集",$itemDefaults},
                "tmdb:2": {"key":"tmdb:2","id":2,"kind":"MOVIE","title":"电影",$itemDefaults},
                "tmdb:3": {"key":"tmdb:3","id":3,"kind":"SHOW","title":"弃剧",$itemDefaults},
                "tmdb:4": {"key":"tmdb:4","id":4,"kind":"SHOW","title":"已订阅",$itemDefaults}
              },
              "entries": {
                "tmdb:1": {"want":true,"remind":false},
                "tmdb:2": {"want":true,"liked":true},
                "tmdb:3": {"liked":true,"dropped":true},
                "tmdb:4": {"tracked":true}
              },
              "progress": {
                "tmdb:1": {"watchedBySeason":{"1":[3]}},
                "tmdb:2": {"movieWatchedAt":"2026-12-03T08:00:00Z"}
              }
            }
        """.trimIndent()

        val upgraded = checkNotNull(decodeLibrarySnapshot(legacyJson))

        assertEquals(3, activeTrackingCount(upgraded))
        assertEquals("tmdb:tv:1", upgraded.items.getValue("tmdb:tv:1").key)
        assertTrue(upgraded.entries.getValue("tmdb:tv:1").tracked)
        assertFalse(upgraded.entries.getValue("tmdb:tv:1").remind)
        assertTrue(upgraded.entries.getValue("tmdb:movie:2").tracked)
        assertTrue(upgraded.entries.getValue("tmdb:tv:3").dropped)
        assertFalse(upgraded.entries.getValue("tmdb:tv:3").tracked)
        assertTrue(upgraded.entries.getValue("tmdb:tv:4").tracked)
        assertEquals(setOf(3), upgraded.progress.getValue("tmdb:tv:1").watchedBySeason[1])
        assertEquals("2026-12-03T08:00:00Z", upgraded.progress.getValue("tmdb:movie:2").movieWatchedAt)

        val saved = encodeLibrarySnapshot(upgraded)
        assertFalse(saved.contains("\"want\""))
        assertFalse(saved.contains("\"liked\""))
        assertEquals(upgraded, decodeLibrarySnapshot(saved))
    }
}
