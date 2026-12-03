package app.zhuiju.nativeapp.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import java.io.File
import java.io.FileOutputStream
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
                val backdrop = rememberLayerBackdrop()
                Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalLiquidBackdrop provides null) {
                        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                            AppBackground()
                            when (tab) {
                                MainTab.HOME -> HomeScreen(state, onRefresh = {}, onOpen = {})
                                MainTab.DISCOVER -> DiscoverScreen(state, onSearch = {}, onRefresh = {}, onOpen = {})
                                MainTab.CALENDAR -> CalendarScreen(state.library, onOpen = {})
                                MainTab.LIBRARY -> error("The library tab is not part of this screenshot suite")
                            }
                            DockScrim(
                                detailVisible = false,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                    CompositionLocalProvider(LocalLiquidBackdrop provides backdrop) {
                        Box(Modifier.align(Alignment.BottomCenter)) {
                            LiquidDock(
                                selected = tab,
                                onSelect = {},
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(500)
        MainTab.entries.forEach { dockTab ->
            composeRule.onNodeWithText(dockTab.label).assertIsDisplayed()
        }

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
                key = "tmdb:130853",
                id = 130853,
                kind = MediaKind.SHOW,
                title = "坏猴子",
                originalTitle = "Bad Monkey",
                summary = "一位年轻主厨回到芝加哥，接手家族经营的小餐馆。",
                status = "Returning Series",
                firstAirDate = today.minusMonths(4).toString(),
                rating = 7.2,
                genres = listOf("剧情", "喜剧"),
                network = "Apple TV+",
                runtimeMinutes = 48,
                posterUrl = "https://image.tmdb.org/t/p/w500/hE0F8gAafaNWadntvcnkWFt6SFj.jpg",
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
                key = "tmdb:171802",
                id = 171802,
                kind = MediaKind.SHOW,
                title = "Blade Runner 2099",
                originalTitle = "Blade Runner 2099",
                summary = "一名英国航海家与日本领主在战国时代相遇。",
                status = "Ended",
                firstAirDate = today.minusMonths(6).toString(),
                rating = 6.2,
                genres = listOf("剧情", "历史"),
                runtimeMinutes = 60,
                posterUrl = "https://image.tmdb.org/t/p/w500/q3n6nEjq433I1OE64ZYkAvCqlKO.jpg",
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
            key = "tmdb:84773",
            id = 84773,
            kind = MediaKind.SHOW,
            title = "指环王：力量之戒",
            originalTitle = "The Lord of the Rings: The Rings of Power",
            summary = "保罗·厄崔迪与弗雷曼人并肩踏上复仇之路。",
            firstAirDate = today.minusMonths(1).toString(),
            rating = 7.2,
            genres = listOf("科幻", "冒险"),
            posterUrl = "https://image.tmdb.org/t/p/w500/x4puqjv2DJL5JnicLzEl8YmEkNc.jpg",
        )
        val items = shows + movie
        val library = LibrarySnapshot(
            items = shows.associateBy { it.key },
            entries = shows.associate { it.key to Entry(tracked = true) },
        )
        return ZhuijuUiState(library = library, trending = items)
    }
}