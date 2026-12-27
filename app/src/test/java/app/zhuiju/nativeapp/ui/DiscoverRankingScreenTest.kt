package app.zhuiju.nativeapp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.zhuiju.nativeapp.data.RankingResult
import app.zhuiju.nativeapp.data.RankingSection
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xxhdpi")
class DiscoverRankingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun firstNineRankedTitlesAndScoresFitAboveTheDockInThreeColumns() {
        val items = (1..12).map { rank ->
            MediaItem("tmdb:movie:$rank", rank, MediaKind.MOVIE, "片名$rank", rating = 8.4)
        }
        val state = ZhuijuUiState().withRankingResult(DiscoverRanking.UPCOMING_MOVIES, RankingResult(listOf(RankingSection(items))))
        compose.setContent {
            ZhuijuTheme {
                Box(Modifier.fillMaxSize().padding(top = 28.dp, bottom = 24.dp)) {
                    DiscoverScreen(state, onSearch = {}, onRefresh = {}, onOpen = {})
                    LiquidDock(MainTab.DISCOVER, {}, Modifier.align(Alignment.BottomCenter))
                }
            }
        }

        compose.onNodeWithText("近期上线").assertIsSelected()
        compose.onNodeWithText("待映电影").assertIsSelected()
        val categories = listOf("近期上线", "国内热榜", "热门番剧", "全球热榜").map {
            compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertTrue(categories.zipWithNext().all { (left, right) -> left.right <= right.left })
        val dockTop = compose.onNodeWithText("主页").fetchSemanticsNode().boundsInRoot.top
        val cells = (1..9).map { rank ->
            compose.onNode(hasText("0$rank") and hasText("片名$rank") and hasText("★8.4"))
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        cells.chunked(3).forEach { row ->
            assertTrue("Row $row must fit above dock at $dockTop", row.all { it.top == row.first().top && it.bottom <= dockTop })
            assertTrue(row.zipWithNext().all { (left, right) -> left.right < right.left })
        }
        assertTrue(cells[2].bottom < cells[3].top && cells[5].bottom < cells[6].top)
    }

    @Test
    fun trendingLoadsAtTheBottomAndRetriesWithoutDiscardingEarlierPages() {
        val ranking = DiscoverRanking.TRENDING
        val titles = (1..30).map { id -> MediaItem("tmdb:tv:$id", id, MediaKind.SHOW, "剧集 $id") }
        val state = mutableStateOf(
            ZhuijuUiState(selectedRanking = ranking, rankingsWithMore = setOf(ranking))
                .withRankingSections(ranking, listOf(RankingSection(titles.take(24)))),
        )
        var requests = 0
        compose.setContent {
            ZhuijuTheme {
                DiscoverScreen(
                    state.value,
                    onSearch = {},
                    onRefresh = {},
                    onOpen = {},
                    onLoadMoreRanking = {
                        requests++
                        val current = state.value
                        state.value = if (requests == 1) {
                            current.copy(rankingPageErrors = mapOf(ranking to "暂时无法加载"))
                        } else {
                            current.withRankingSections(ranking, listOf(RankingSection(titles)))
                                .copy(rankingsWithMore = emptySet(), rankingPageErrors = emptyMap())
                        }
                    },
                )
            }
        }
        compose.onNodeWithText("正在流行").assertIsSelected()
        compose.runOnIdle { assertEquals(0, requests) }
        val grid = compose.onNode(hasScrollToIndexAction())
        grid.performScrollToIndex(25)
        compose.onNodeWithText("剧集 24").assertIsDisplayed()
        compose.onNodeWithText("重试加载").performScrollTo().performClick()
        grid.performScrollToIndex(31)
        compose.onNodeWithText("剧集 30").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, requests) }
    }

    @Test
    fun upcomingAnimeRevealsTwentyMoreItemsAtTheBottom() {
        val ranking = DiscoverRanking.UPCOMING_ANIME
        val items = (1..45).map { id -> MediaItem("tmdb:tv:$id", id, MediaKind.SHOW, "待播 $id") }
        val state = mutableStateOf(
            ZhuijuUiState(
                selectedRanking = ranking,
                selectedSections = mapOf(ranking to RankingSection(items)),
                rankingVisibleCounts = mapOf(ranking to 20),
                rankingsWithMore = setOf(ranking),
            ),
        )
        var loads = 0
        compose.setContent {
            ZhuijuTheme {
                DiscoverScreen(
                    state.value,
                    onSearch = {},
                    onRefresh = {},
                    onOpen = {},
                    onLoadMoreRanking = {
                        loads++
                        val currentCount = state.value.rankingVisibleCounts.getValue(ranking)
                        val nextCount = (currentCount + 20).coerceAtMost(items.size)
                        state.value = state.value.copy(
                            rankingVisibleCounts = mapOf(ranking to nextCount),
                            rankingsWithMore = if (nextCount < items.size) setOf(ranking) else emptySet(),
                        )
                    },
                )
            }
        }

        compose.onNodeWithText("待播番剧").assertIsSelected()
        compose.onAllNodesWithText("待播 21").assertCountEquals(0)
        val grid = compose.onNode(hasScrollToIndexAction())
        grid.performScrollToIndex(21)
        compose.onNodeWithText("待播 21").assertIsDisplayed()
        grid.performScrollToIndex(41)
        compose.onNodeWithText("待播 41").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, loads) }
    }

    @Test
    fun upcomingAnimeShowsSeasonHeadersInOneScrollableList() {
        val ranking = DiscoverRanking.UPCOMING_ANIME
        val items = listOf(
            MediaItem("tmdb:tv:1", 1, MediaKind.SHOW, "秋番 1", upcomingSeasonLabel = "2026秋", rankingEntryKey = "anilist:1"),
            MediaItem("tmdb:tv:2", 2, MediaKind.SHOW, "秋番 2", upcomingSeasonLabel = "2026秋", rankingEntryKey = "anilist:2"),
            MediaItem("tmdb:tv:3", 3, MediaKind.SHOW, "冬番 1", upcomingSeasonLabel = "2027冬", rankingEntryKey = "anilist:3"),
        )
        val state = ZhuijuUiState(
            selectedRanking = ranking,
            selectedSections = mapOf(ranking to RankingSection(items)),
            rankingVisibleCounts = mapOf(ranking to items.size),
        )

        compose.setContent {
            ZhuijuTheme {
                DiscoverScreen(state, onSearch = {}, onRefresh = {}, onOpen = {})
            }
        }

        compose.onNodeWithText("2026秋").assertIsDisplayed()
        compose.onNodeWithText("待播番剧").assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        compose.onNodeWithText("2027冬").assertIsDisplayed()
    }

    @Test
    fun categoryRegionPlatformAndChartSwitchingOnlyRequestsTheSelectedFeeds() {
        val movie = MediaItem("tmdb:movie:1", 1, MediaKind.MOVIE, "影片甲")
        val show = MediaItem("tmdb:tv:1", 1, MediaKind.SHOW, "剧集乙")
        val charts = listOf(
            RankingSection(listOf(movie), "Netflix", "电影"),
            RankingSection(listOf(show), "Netflix", "剧集"),
            RankingSection(listOf(movie), "Disney+", "电影"),
            RankingSection(listOf(show), "Disney+", "剧集"),
        )
        val requests = mutableListOf<DiscoverRanking>()
        val state = mutableStateOf(ZhuijuUiState())
        var detail: MediaItem? = null
        compose.setContent {
            ZhuijuTheme {
                DiscoverScreen(
                    state.value,
                    onSearch = { state.value = state.value.withSearchQuery(it) },
                    onRefresh = {},
                    onOpen = { detail = it },
                    onSelectRanking = { ranking ->
                        requests += ranking
                        val data = when (ranking) {
                            DiscoverRanking.DOUBAN -> listOf(
                                RankingSection(listOf(show), label = "热门剧集"),
                                RankingSection(listOf(show), label = "国产剧"),
                            )
                            DiscoverRanking.ANIGAMER -> listOf(
                                RankingSection(listOf(show), "人气榜", "月人气"),
                                RankingSection(listOf(show), "人气榜", "年份榜"),
                            )
                            DiscoverRanking.UPCOMING_MOVIES -> listOf(RankingSection(listOf(movie)))
                            DiscoverRanking.UPCOMING_SHOWS -> listOf(RankingSection(listOf(show)))
                            else -> charts
                        }
                        state.value = state.value.copy(selectedRanking = ranking).withRankingResult(ranking, RankingResult(data))
                    },
                    onSelectSection = { chart ->
                        val current = state.value
                        state.value = current.copy(selectedSections = current.selectedSections + (current.selectedRanking to chart))
                    },
                )
            }
        }
        compose.onNodeWithText("待映电影").assertIsSelected()
        compose.onNodeWithText("全球热榜").performClick()
        compose.onNodeWithText("全球").assertIsSelected()
        compose.onNodeWithText("美国").performClick()
        compose.onNodeWithText("Netflix · 电影").performClick()
        compose.onNodeWithText("Disney+ · 电影").performClick()
        compose.onNodeWithText("Disney+ · 电影").performClick()
        compose.onNodeWithText("Disney+ · 剧集").performClick()
        compose.onNodeWithText("Disney+ · 剧集").assertIsDisplayed()
        compose.onNodeWithText("剧集乙").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(show, detail)
            assertEquals(listOf(DiscoverRanking.UPCOMING_MOVIES, DiscoverRanking.WORLD, DiscoverRanking.US), requests)
        }
        compose.onNodeWithText("国内热榜").performClick()
        compose.onNodeWithText("豆瓣热榜").assertIsSelected()
        listOf("骨朵", "芒果TV", "剧场", "看点").forEach { compose.onAllNodesWithText(it).assertCountEquals(0) }
        compose.onNodeWithText("热门剧集").performClick()
        compose.onNodeWithText("国产剧").performClick()
        compose.onNodeWithText("国产剧").assertIsDisplayed()
        compose.onNodeWithText("热门番剧").performClick()
        compose.onNodeWithText("动画疯").assertIsSelected()
        compose.onAllNodesWithText("Bangumi").assertCountEquals(0)
        compose.onNodeWithText("人气榜 · 月人气").performClick()
        compose.onNodeWithText("人气榜 · 年份榜").performClick()
        compose.onNodeWithText("人气榜 · 年份榜").assertIsDisplayed()
        compose.onNodeWithText("近期上线").performClick()
        compose.onNodeWithText("待映电影").assertIsSelected()
        compose.onNodeWithText("待播剧集").performClick()
        compose.runOnIdle {
            assertEquals(
                listOf(
                    DiscoverRanking.DOUBAN, DiscoverRanking.ANIGAMER,
                    DiscoverRanking.UPCOMING_MOVIES, DiscoverRanking.UPCOMING_SHOWS,
                ),
                requests.takeLast(4),
            )
        }
        compose.onNode(hasSetTextAction()).performTextInput("示例")
        compose.onNodeWithText("搜索结果").assertIsDisplayed()
        compose.onNodeWithContentDescription("清除搜索").performClick()
        compose.onNodeWithText("待播剧集").assertIsSelected()
    }
}
