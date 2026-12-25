package app.zhuiju.nativeapp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xxhdpi")
class DiscoverRankingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun firstNineRankedTitlesAndScoresFitAboveTheDockInThreeColumns() {
        val items = (1..12).map { rank ->
            MediaItem("tmdb:tv:$rank", rank, MediaKind.SHOW, "剧名$rank", rating = 8.4)
        }
        val sections = listOf(RankingSection(items, label = "剧集"), RankingSection(items, label = "综艺"))
        val state = ZhuijuUiState().withRankingResult(DiscoverRanking.GUDUO, RankingResult(sections))
        compose.setContent {
            ZhuijuTheme {
                Box(Modifier.fillMaxSize().padding(top = 28.dp, bottom = 24.dp)) {
                    DiscoverScreen(state, onSearch = {}, onRefresh = {}, onOpen = {})
                    LiquidDock(MainTab.DISCOVER, {}, Modifier.align(Alignment.BottomCenter))
                }
            }
        }

        compose.onNodeWithText("国内热榜").assertIsSelected()
        compose.onNodeWithText("近期上线").assertIsDisplayed()
        compose.onNodeWithText("综艺").assertDoesNotExist()
        val dockTop = compose.onNodeWithText("主页").fetchSemanticsNode().boundsInRoot.top
        val cells = (1..9).map { rank ->
            compose.onNode(hasText("0$rank") and hasText("剧名$rank") and hasText("★8.4"))
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        cells.chunked(3).forEach { row ->
            assertTrue("Row $row must fit above dock at $dockTop", row.all { it.top == row.first().top && it.bottom <= dockTop })
            assertTrue(row.zipWithNext().all { (left, right) -> left.right < right.left })
        }
        assertTrue(cells[2].bottom < cells[3].top && cells[5].bottom < cells[6].top)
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
                        val data = if (ranking.category == RankingCategory.GLOBAL) charts else listOf(RankingSection(listOf(show)))
                        state.value = state.value.copy(selectedRanking = ranking).withRankingResult(ranking, RankingResult(data))
                    },
                    onSelectSection = { chart ->
                        val current = state.value
                        state.value = current.copy(selectedSections = current.selectedSections + (current.selectedRanking to chart))
                    },
                )
            }
        }
        compose.onNode(hasText("骨朵") and hasClickAction()).assertIsDisplayed()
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
            assertEquals(listOf(DiscoverRanking.GUDUO, DiscoverRanking.WORLD, DiscoverRanking.US), requests)
        }
        compose.onNodeWithText("热门番剧").performClick()
        compose.onNodeWithText("动画疯").performClick()
        compose.onNodeWithText("近期上线").performClick()
        compose.onNodeWithText("待映电影").assertIsSelected()
        compose.onNodeWithText("待播剧集").performClick()
        compose.runOnIdle {
            assertEquals(
                listOf(
                    DiscoverRanking.BANGUMI, DiscoverRanking.ANIGAMER,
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
