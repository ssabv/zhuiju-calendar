package app.zhuiju.nativeapp.ui

import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackedShowRefreshTest {
    @Test
    fun selectsOnlyActiveTrackedShows() {
        val trackedShow = MediaItem("show:1", 1, MediaKind.SHOW, "已订阅剧集")
        val droppedShow = MediaItem("show:2", 2, MediaKind.SHOW, "已弃剧")
        val untrackedShow = MediaItem("show:3", 3, MediaKind.SHOW, "未订阅剧集")
        val trackedMovie = MediaItem("movie:4", 4, MediaKind.MOVIE, "已订阅电影")
        val snapshot = LibrarySnapshot(
            items = listOf(trackedShow, droppedShow, untrackedShow, trackedMovie).associateBy { it.key },
            entries = mapOf(
                trackedShow.key to Entry(tracked = true),
                droppedShow.key to Entry(tracked = true, dropped = true),
                untrackedShow.key to Entry(),
                trackedMovie.key to Entry(tracked = true),
            ),
        )

        assertEquals(listOf(trackedShow), trackedShows(snapshot))
    }

    @Test
    fun refreshReplacesScheduleDataWithoutOverwritingOtherDetails() {
        val original = MediaItem(
            key = "show:1",
            id = 1,
            kind = MediaKind.SHOW,
            title = "原剧名",
            summary = "原简介",
            seasons = listOf(Season(1, "第一季", listOf(Episode(1, 1, airDate = "2025-01-01")))),
        )
        val refreshed = original.copy(
            title = "更新的剧名",
            summary = "更新的简介",
            seasons = listOf(Season(1, "第一季", listOf(Episode(1, 1, airDate = "2025-02-01", airTime = "20:30")))),
            externalTvdbId = 123,
            sourceAirTime = "20:30",
            sourceTimeZone = "Asia/Shanghai",
            timeSource = "tvdb-estimated",
            networkCountry = "CN",
        )

        val updated = original.withRefreshedSchedule(refreshed)

        assertEquals("原剧名", updated.title)
        assertEquals("原简介", updated.summary)
        assertEquals(refreshed.seasons, updated.seasons)
        assertEquals(123, updated.externalTvdbId)
        assertEquals("20:30", updated.sourceAirTime)
        assertEquals("Asia/Shanghai", updated.sourceTimeZone)
        assertEquals("tvdb-estimated", updated.timeSource)
        assertEquals("CN", updated.networkCountry)
    }

    @Test
    fun concurrentRefreshMappingIsBoundedAndPreservesInputOrder() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()

        val result = mapWithConcurrency((0 until 15).toList(), 6) { value ->
            val current = active.incrementAndGet()
            peak.updateAndGet { previous: Int -> maxOf(previous, current) }
            try {
                delay(((15 - value) * 2).toLong())
                value
            } finally {
                active.decrementAndGet()
            }
        }

        assertEquals((0 until 15).toList(), result)
        assertTrue(peak.get() > 1)
        assertTrue(peak.get() <= 6)
    }
}