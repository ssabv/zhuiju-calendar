package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.activeTrackingCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySnapshotJsonTest {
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
