package app.zhuiju.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RankingLoadStateTest {
    @Test
    fun preloadFailureDoesNotSetAnErrorOrMarkRankingLoaded() {
        val ranking = DiscoverRanking.UPCOMING_MOVIES

        val updated = ZhuijuUiState().withRankingLoadFailure(ranking, "temporary failure", preload = true)

        assertTrue(updated.rankingErrors.isEmpty())
        assertFalse(ranking in updated.loadedRankings)
    }

    @Test
    fun manualFailureShowsErrorWithoutMarkingRankingLoadedForRetry() {
        val ranking = DiscoverRanking.HOT_TV
        val error = "temporary failure"

        val updated = ZhuijuUiState().withRankingLoadFailure(ranking, error, preload = false)

        assertEquals(error, updated.rankingErrors[ranking])
        assertFalse(ranking in updated.loadedRankings)
    }
}