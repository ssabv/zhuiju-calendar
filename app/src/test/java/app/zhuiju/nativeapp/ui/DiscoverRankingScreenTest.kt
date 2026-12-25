package app.zhuiju.nativeapp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.zhuiju.nativeapp.data.RankingResult
import app.zhuiju.nativeapp.data.RankingSection
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class DiscoverRankingScreenTest {
    @get:Rule
    val compose = createComposeRule()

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
        compose.onNodeWithText("全球").performClick()
        compose.onAllNodesWithText("全球")[1].performClick()
        compose.onNodeWithText("美国").performClick()
        compose.onNodeWithText("Netflix").performClick()
        compose.onNodeWithText("Disney+").performClick()
        compose.onAllNodesWithText("电影")[0].performClick()
        compose.onNodeWithText("剧集").performClick()
        compose.onNodeWithText("Disney+ · 剧集").assertIsDisplayed()
        compose.onNodeWithText("剧集乙").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(show, detail)
            assertEquals(listOf(DiscoverRanking.GUDUO, DiscoverRanking.WORLD, DiscoverRanking.US), requests)
        }
        compose.onNodeWithText("番剧").performClick()
        compose.onNodeWithText("动画疯").performClick()
        compose.onNodeWithText("即将").performClick()
        compose.onNodeWithText("即将开播").performClick()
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
        compose.onNodeWithText("即将上映").assertIsDisplayed()
    }
}
