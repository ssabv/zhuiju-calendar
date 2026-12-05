package app.zhuiju.nativeapp.ui

import app.zhuiju.nativeapp.data.DoubanRankingResult
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RankingLoadStateTest {
    @Test
    fun partialResultKeepsItemsAndAllowsRetry() {
        val ranking = DiscoverRanking.UPCOMING_MOVIES
        val item = MediaItem("tmdb:movie:1", 1, MediaKind.MOVIE, "Example")
        val result = DoubanRankingResult(listOf(item), complete = false)

        val updated = ZhuijuUiState().withRankingResult(ranking, result)

        assertEquals(result.items, updated.rankingItems[ranking])
        assertTrue(ranking in updated.rankingErrors)
        assertFalse(ranking in updated.loadedRankings)
    }

    @Test
    fun successfulRetryClearsThePriorRankingError() {
        val ranking = DiscoverRanking.HOT_TV
        val initial = ZhuijuUiState(rankingErrors = mapOf(ranking to "temporary failure"))

        val updated = initial.withRankingResult(ranking, DoubanRankingResult(emptyList(), complete = true))

        assertTrue(updated.rankingErrors.isEmpty())
        assertTrue(ranking in updated.loadedRankings)
    }
}
