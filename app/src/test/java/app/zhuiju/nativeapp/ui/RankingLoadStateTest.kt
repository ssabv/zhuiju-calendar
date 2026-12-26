package app.zhuiju.nativeapp.ui

import app.zhuiju.nativeapp.data.ListRankingSource
import app.zhuiju.nativeapp.data.RankingResult
import app.zhuiju.nativeapp.data.RankingSection
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RankingLoadStateTest {
    private val item = MediaItem("tmdb:movie:1", 1, MediaKind.MOVIE, "Example")
    private val movie = RankingSection(listOf(item), "Netflix", "电影")

    @Test
    fun eachFeedHasItsOwnCacheAndAnEntryInDiscover() {
        val rankings = DiscoverRanking.entries
        assertEquals(listOf("近期上线", "国内热榜", "热门番剧", "全球热榜"), RankingCategory.entries.map { it.label })
        assertEquals(DiscoverRanking.UPCOMING_MOVIES, ZhuijuUiState().selectedRanking)
        assertEquals(
            listOf(DiscoverRanking.UPCOMING_MOVIES, DiscoverRanking.UPCOMING_SHOWS, DiscoverRanking.UPCOMING_ANIME),
            rankings.filter { it.category == RankingCategory.UPCOMING },
        )
        assertEquals(ListRankingSource.DOUBAN_HOT, rankings.single { it.category == RankingCategory.DOMESTIC }.listSource)
        assertEquals(ListRankingSource.ANIGAMER_HOT, rankings.single { it.category == RankingCategory.ANIME }.listSource)
        assertEquals(ListRankingSource.entries.toSet(), rankings.mapNotNull { it.listSource }.toSet())
        assertEquals(rankings.size, rankings.distinctBy { it.cacheKey }.size)
        assertEquals("movie_soon", DiscoverRanking.UPCOMING_MOVIES.cacheKey)
        assertNull(DiscoverRanking.UPCOMING_MOVIES.listSource)
        assertEquals(ListRankingSource.DOUBAN_UPCOMING, DiscoverRanking.UPCOMING_SHOWS.listSource)
        assertEquals(ListRankingSource.ANILIST_UPCOMING, DiscoverRanking.UPCOMING_ANIME.listSource)
        assertEquals(
            listOf("world", "united-states", "taiwan", "hong-kong", "singapore", "south-korea", "japan")
                .map { "flixpatrol/$it.json" },
            rankings.filter { it.category == RankingCategory.GLOBAL }.mapNotNull { it.listSource?.path },
        )
    }

    @Test
    fun partialMovieMatchesStayVisibleUntilSuccessfulRetry() {
        val ranking = DiscoverRanking.UPCOMING_MOVIES
        val partial = ZhuijuUiState().withRankingResult(ranking, RankingResult(listOf(movie), complete = false))
        assertEquals(movie, partial.selectedSections[ranking])
        assertTrue(ranking in partial.rankingErrors)

        val updated = partial.withRankingResult(ranking, RankingResult(listOf(movie)))
        assertTrue(updated.rankingErrors.isEmpty())
    }

    @Test
    fun staleResultOnlyAffectsItsOwnRankingAndDoesNotChangeTheVisibleBoard() {
        val current = DiscoverRanking.WORLD
        val failed = DiscoverRanking.ANIGAMER
        val initial = ZhuijuUiState(selectedRanking = current)
            .withRankingResult(current, RankingResult(listOf(movie)))
        val updated = initial.withRankingResult(failed, RankingResult(listOf(movie.copy(group = "人气榜")), stale = true))
        assertEquals(current, updated.selectedRanking)
        assertEquals(movie, updated.selectedSections[current])
        assertEquals(setOf(failed), updated.rankingErrors.keys)
    }

    @Test
    fun posterUpdateKeepsTheCurrentSelectionAndStaleWarning() {
        val ranking = DiscoverRanking.ANIGAMER
        val monthly = movie.copy(group = "人气榜", label = "月人气")
        val yearly = movie.copy(group = "人气榜", label = "年份榜")
        val state = ZhuijuUiState(selectedRanking = ranking)
            .withRankingResult(ranking, RankingResult(listOf(yearly, monthly), stale = true))
        val updatedYearly = yearly.copy(items = listOf(item.copy(posterUrl = "https://poster.test/year.jpg")))
        val updated = state.withRankingSections(ranking, listOf(monthly, updatedYearly))
        assertEquals(updatedYearly, updated.selectedSections[ranking])
        assertTrue(ranking in state.rankingErrors)
        assertEquals(state.rankingErrors, updated.rankingErrors)
    }

    @Test
    fun refreshKeepsSelectedPlatformAndChartWhenAvailable() {
        val ranking = DiscoverRanking.US
        val other = movie.copy(group = "HBO Max")
        val refreshed = movie.copy(items = listOf(item.copy(title = "New title")))
        val state = ZhuijuUiState().withRankingResult(ranking, RankingResult(listOf(movie)))
            .withRankingResult(ranking, RankingResult(listOf(other, refreshed)))
        assertEquals(refreshed, state.selectedSections[ranking])

        val removed = state.withRankingResult(ranking, RankingResult(listOf(other)))
        assertEquals(other, removed.selectedSections[ranking])
        assertFalse(ranking in removed.rankingErrors)
    }
}
