package app.zhuiju.nativeapp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import java.io.FileOutputStream
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h873dp-xhdpi")
class AppScreenshotTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun rendersHomeTab() = render(MainTab.HOME, "home")

    @Test
    fun rendersDiscoverTab() = render(MainTab.DISCOVER, "discover")

    @Test
    fun rendersCalendarTab() = render(MainTab.CALENDAR, "calendar")

    private fun render(tab: MainTab, fileName: String) {
        val state = sampleState()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ZhuijuTheme {
                Box(Modifier.fillMaxSize()) {
                    AppBackground()
                    when (tab) {
                        MainTab.HOME -> HomeScreen(state, onRefresh = {}, onOpen = {})
                        MainTab.DISCOVER -> DiscoverScreen(state, onSearch = {}, onRefresh = {}, onOpen = {})
                        MainTab.CALENDAR -> CalendarScreen(state.library, onOpen = {})
                        MainTab.LIBRARY -> error("The library tab is not part of this screenshot suite")
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(500)

        val outputDirectory = File(requireNotNull(System.getProperty("zhuiju.screenshot.output")))
        outputDirectory.mkdirs()
        val outputFile = File(outputDirectory, "$fileName.png")
        val decor = composeRule.activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(decor.width.coerceAtLeast(1), decor.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        decor.draw(android.graphics.Canvas(bitmap))
        FileOutputStream(outputFile).use { out -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
        assertTrue("Screenshot was not written: $outputFile", outputFile.isFile && outputFile.length() > 0)
    }

    private fun sampleState(): ZhuijuUiState {
        val today = LocalDate.now()
        val shows = listOf(
            MediaItem(
                key = "sample:bear",
                id = 1001,
                kind = MediaKind.SHOW,
                title = "熊家餐馆",
                originalTitle = "The Bear",
                summary = "一位年轻主厨回到芝加哥，接手家族经营的小餐馆。",
                status = "Returning Series",
                firstAirDate = today.minusMonths(4).toString(),
                rating = 8.5,
                genres = listOf("剧情", "喜剧"),
                network = "FX",
                runtimeMinutes = 35,
                seasons = listOf(
                    Season(
                        number = 3,
                        name = "第三季",
                        episodes = listOf(
                            Episode(3, 4, "新菜单", today.toString(), "20:00", 35),
                            Episode(3, 5, "晚餐服务", today.plusDays(2).toString(), "20:00", 35),
                        ),
                    ),
                ),
            ),
            MediaItem(
                key = "sample:shogun",
                id = 1002,
                kind = MediaKind.SHOW,
                title = "幕府将军",
                originalTitle = "Shōgun",
                summary = "一名英国航海家与日本领主在战国时代相遇。",
                status = "Ended",
                firstAirDate = today.minusMonths(6).toString(),
                rating = 8.7,
                genres = listOf("剧情", "历史"),
                network = "FX",
                runtimeMinutes = 60,
                seasons = listOf(
                    Season(
                        number = 1,
                        name = "第一季",
                        episodes = listOf(Episode(1, 8, "深夜", today.plusDays(1).toString(), "21:00", 60)),
                    ),
                ),
            ),
        )
        val movie = MediaItem(
            key = "sample:dune-two",
            id = 1003,
            kind = MediaKind.MOVIE,
            title = "沙丘：第二部",
            originalTitle = "Dune: Part Two",
            summary = "保罗·厄崔迪与弗雷曼人并肩踏上复仇之路。",
            firstAirDate = today.minusMonths(1).toString(),
            rating = 8.2,
            genres = listOf("科幻", "冒险"),
        )
        val items = shows + movie
        val library = LibrarySnapshot(
            items = shows.associateBy { it.key },
            entries = shows.associate { it.key to Entry(tracked = true) },
        )
        return ZhuijuUiState(library = library, trending = items)
    }
}