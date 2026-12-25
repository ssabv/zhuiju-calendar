package app.zhuiju.nativeapp.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.zhuiju.nativeapp.data.RankingSection
import app.zhuiju.nativeapp.data.hasCalendarPermissions
import app.zhuiju.nativeapp.domain.Airing
import app.zhuiju.nativeapp.domain.CustomSchedule
import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.ShowProgress
import app.zhuiju.nativeapp.domain.activeTrackingCount
import app.zhuiju.nativeapp.domain.effectiveAirings
import app.zhuiju.nativeapp.domain.nextAiring
import app.zhuiju.nativeapp.domain.watchedMinutes
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

@Composable
fun NativeAppContent(viewModel: ZhuijuViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (hasCalendarPermissions(context)) {
            viewModel.syncSystemCalendar()
        } else {
            viewModel.showMessage("需要日历权限，才能自动同步本月剧集")
        }
    }
    var selectedTab by remember { mutableStateOf(MainTab.HOME) }

    LaunchedEffect(viewModel) {
        if (hasCalendarPermissions(context)) {
            viewModel.syncSystemCalendar()
        } else {
            calendarPermissionLauncher.launch(CALENDAR_PERMISSIONS)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (hasCalendarPermissions(context)) viewModel.syncSystemCalendar()
    }
    BackHandler(enabled = state.selectedItem != null) { viewModel.closeDetail() }
    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(2_600)
            viewModel.clearMessage()
        }
    }

    val backdrop = rememberLayerBackdrop()
    val selectedItem = state.selectedItem

    Box(Modifier.fillMaxSize()) {
        // Capture everything the glass should refract, including the dock scrim.
        CompositionLocalProvider(LocalLiquidBackdrop provides null) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                AppBackground()
                if (selectedItem != null) {
                    DetailScreen(
                        state = state,
                        item = selectedItem,
                        onBack = viewModel::closeDetail,
                        onNewSeasonAlert = viewModel::setNewSeasonAlert,
                        onUnscheduledAlert = viewModel::setUnscheduledAlert,
                        onWatched = viewModel::setEpisodeWatched,
                    )
                } else {
                    AnimatedContent(
                        targetState = selectedTab,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                        label = "main-screen",
                    ) { tab ->
                        when (tab) {
                            MainTab.HOME -> HomeScreen(state, viewModel::refresh, viewModel::openDetail)
                            MainTab.DISCOVER -> DiscoverScreen(
                                state,
                                viewModel::search,
                                viewModel::refreshDiscover,
                                viewModel::openDetail,
                                viewModel::selectRanking,
                                viewModel::selectRankingSection,
                            )
                            MainTab.CALENDAR -> CalendarScreen(state.library, viewModel::openDetail)
                            MainTab.LIBRARY -> LibraryScreen(
                                state.library,
                                viewModel::openDetail,
                                viewModel::drop,
                                viewModel::restore,
                            )
                        }
                    }
                }
                DockScrim(
                    detailVisible = selectedItem != null,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        if (selectedItem == null) {
            CompositionLocalProvider(LocalLiquidBackdrop provides backdrop) {
                Box(Modifier.align(Alignment.BottomCenter)) {
                    LiquidDock(
                        selected = selectedTab,
                        onSelect = { selectedTab = it },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        } else {
            Box(Modifier.align(Alignment.BottomCenter)) {
                DetailActionButtons(
                    item = selectedItem,
                    entry = state.library.entries[selectedItem.key] ?: Entry(),
                    progress = state.library.progress[selectedItem.key] ?: ShowProgress(),
                    onSubscribe = viewModel::toggleSubscription,
                    onReminder = viewModel::toggleReminder,
                    onSchedule = viewModel::saveCustomSchedule,
                    onMovieWatched = viewModel::setMovieWatched,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
        state.message?.let { message ->
            val bottomPadding = if (selectedItem == null) 100.dp else 200.dp
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomPadding)
                    .navigationBarsPadding(),
            ) {
                ToastMessage(message)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    state: ZhuijuUiState,
    onRefresh: () -> Unit,
    onOpen: (MediaItem) -> Unit,
) {
    val today = LocalDate.now()
    var selectedDay by remember { mutableStateOf(today) }
    val window = remember(today) { (0L..6L).map { today.plusDays(it) } }
    val airings = remember(state.library, today) {
        trackedAirings(state.library).filter { it.second.date in window }
    }
    val counts = airings.groupingBy { it.second.date }.eachCount()
    val dayRows = airings
        .filter { it.second.date == selectedDay }
        .sortedWith(compareBy({ it.second.time.orEmpty() }, { it.second.season }, { it.second.episode }))
    val upcoming = airings
        .filter { it.second.date.isAfter(selectedDay) }
        .sortedWith(compareBy({ it.second.date }, { it.second.time.orEmpty() }, { it.second.season }, { it.second.episode }))
    val todayCount = counts[today] ?: 0
    val trackedCount = activeTrackingCount(state.library)
    val upcomingDays = ChronoUnit.DAYS.between(selectedDay, window.last()).toInt().coerceAtLeast(0)
    val upcomingTitle = if (upcomingDays > 0) "接下来 $upcomingDays 天" else "后续排期"

    PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 54.dp, bottom = 170.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ScreenHeader(
                    eyebrow = today.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)),
                    title = greeting(),
                    subtitle = (if (todayCount > 0) {
                        "今天有 $todayCount 集待看 · 订阅 $trackedCount/${ZhuijuViewModel.FREE_TRACK_LIMIT} 部"
                    } else {
                        "今天暂无排期 · 订阅 $trackedCount/${ZhuijuViewModel.FREE_TRACK_LIMIT} 部"
                    }) + "\n上次刷新 · ${formatLastRefreshAt(state.lastRefreshAt)}",
                )
            }
            item {
                DateRail(days = window, counts = counts, selected = selectedDay, onSelect = { selectedDay = it })
            }
            item {
                SectionHeader(
                    if (selectedDay == today) {
                        "今天播出"
                    } else {
                        selectedDay.format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)) + "播出"
                    },
                    "${dayRows.size} 集",
                )
            }
            if (dayRows.isEmpty()) {
                item {
                    EmptyState(
                        if (selectedDay == today) "今天暂无更新" else "这天暂无排期",
                        "订阅剧集并开启日历提醒，下一集播出时就不会错过。",
                    )
                }
            } else {
                items(dayRows, key = { "day-${it.first.key}-${it.second.season}-${it.second.episode}" }) { row ->
                    AiringCard(row.first, row.second, onClick = { onOpen(row.first) })
                }
            }
            item { SectionHeader(upcomingTitle, "${upcoming.size} 集") }
            if (upcoming.isEmpty()) {
                item { EmptyState("暂无近期排期", "当前订阅剧集的未来七天没有已公布的播出日期。") }
            } else {
                items(upcoming.take(8), key = { "upcoming-${it.first.key}-${it.second.season}-${it.second.episode}" }) { row ->
                    AiringCard(row.first, row.second, onClick = { onOpen(row.first) })
                }
            }
            item {
                Text(
                    "剧集与图片数据由 TMDB 提供。This product uses the TMDB API but is not endorsed or certified by TMDB.",
                    color = Faint,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

private fun formatLastRefreshAt(value: String?): String = value?.let { timestamp ->
    runCatching {
        DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
            .withZone(ZoneId.systemDefault())
            .format(Instant.parse(timestamp))
    }.getOrNull()
} ?: "尚未刷新"

@Composable
private fun DateRail(
    days: List<LocalDate>,
    counts: Map<LocalDate, Int>,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
) {
    AppCard(Modifier.fillMaxWidth(), corner = 24.dp, contentPadding = 8.dp) {
        Row(Modifier.fillMaxWidth()) {
            days.forEach { day ->
                val active = day == selected
                val hasAirings = (counts[day] ?: 0) > 0
                val weekday = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[day.dayOfWeek.value - 1]
                val interaction = remember { MutableInteractionSource() }
                Column(
                    Modifier
                        .weight(1f)
                        .rememberPressScale(interaction, pressedScale = 0.95f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (active) Ink else Color.Transparent)
                        .selectable(
                            selected = active,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(day) },
                        )
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        weekday,
                        color = if (active) Paper.copy(alpha = .72f) else Faint,
                        fontSize = 10.5.sp,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "${day.dayOfMonth}",
                        color = if (active) Paper else Ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    active -> Accent
                                    hasAirings -> Accent.copy(alpha = .55f)
                                    else -> Color.Transparent
                                },
                            ),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverScreen(
    state: ZhuijuUiState,
    onSearch: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSelectRanking: (DiscoverRanking) -> Unit = {},
    onSelectSection: (RankingSection) -> Unit = {},
) {
    val searching = state.query.isNotBlank()
    val selectedRanking = state.selectedRanking
    LaunchedEffect(searching) {
        if (!searching) onSelectRanking(selectedRanking)
    }
    val section = state.selectedSections[selectedRanking]
    val results = if (searching) state.searchResults else section?.items.orEmpty()
    val visibleResults = if (searching) results else results.take(20)
    val sectionTitle = if (searching) "搜索结果" else {
        listOf(section?.group.orEmpty().ifBlank { selectedRanking.label }, section?.label.orEmpty())
            .filter(String::isNotBlank).joinToString(" · ")
    }
    val headerSubtitle = if (searching) {
        "TMDB 剧集与电影 · 搜索结果仅用于展示资料"
    } else {
        selectedRanking.sourceNote + if (visibleResults.isEmpty()) "" else " · 精选 ${visibleResults.size} 部"
    }
    val rankingError = state.rankingErrors[selectedRanking]
    val refreshing = if (searching) state.loadingSearch else selectedRanking in state.loadingRankings
    PullToRefreshBox(isRefreshing = refreshing && results.isNotEmpty(), onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 54.dp, bottom = 170.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ScreenHeader(
                    "DISCOVER",
                    "找一部想看的",
                    headerSubtitle,
                )
            }
            item {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onSearch,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            SearchIcon,
                            contentDescription = null,
                            tint = if (searching) Accent else Faint,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailingIcon = {
                        if (searching) {
                            IconButton(onClick = { onSearch("") }) {
                                Icon(CloseIcon, contentDescription = "清除搜索", tint = Faint, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    placeholder = { Text("搜索剧名、电影名或英文原名", color = Faint, fontSize = 13.sp) },
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Ink,
                        unfocusedTextColor = Ink,
                        focusedContainerColor = CardWhite,
                        unfocusedContainerColor = CardWhite,
                        focusedBorderColor = Accent,
                        unfocusedBorderColor = Hairline,
                        cursorColor = Accent,
                    ),
                )
            }
            if (!searching) {
                item {
                    RankingSwitcher(
                        selectedRanking,
                        state.rankingSections[selectedRanking].orEmpty(),
                        section,
                        onSelectRanking,
                        onSelectSection,
                    )
                }
            }
            item {
                SectionHeader(
                    sectionTitle,
                    if (searching) "${results.size} 条" else visibleResults.takeIf { it.isNotEmpty() }?.let { "TOP ${it.size}" },
                )
            }
            when {
                searching && state.loadingSearch -> item { LoadingState("正在搜索 TMDB…") }
                searching && state.error != null && results.isEmpty() -> item { EmptyState("搜索暂不可用", state.error) }
                searching && results.isEmpty() -> item { EmptyState("没有找到相关内容", "试试剧名的另一种写法，或搜索英文原名。") }
                !searching && refreshing && results.isEmpty() -> item { LoadingState("正在获取榜单…") }
                !searching && rankingError != null ->
                    item { EmptyState(if (results.isEmpty()) "榜单暂不可用" else "榜单未完整更新", rankingError) }
                !searching && results.isEmpty() ->
                    item { EmptyState("暂无榜单内容", "下拉刷新，重新获取榜单。") }
            }
            itemsIndexed(visibleResults, key = { _, item -> "discover-${item.key}" }) { index, item ->
                MediaRow(
                    item,
                    onClick = { onOpen(item) },
                    subscribed = state.library.entries[item.key]?.let { it.tracked && !it.dropped } == true,
                    rank = if (searching) null else index + 1,
                )
            }
            item {
                Text(
                    when {
                        searching -> "数据与海报来自 TMDB · 搜索结果不会被用于播放或下载内容。"
                        selectedRanking == DiscoverRanking.TRENDING -> "数据与海报来自 TMDB · 仅用于发现内容。"
                        selectedRanking == DiscoverRanking.UPCOMING_MOVIES -> "榜单来自豆瓣 · 详情由 TMDB 提供。"
                        else -> "榜单数据来自 List · 详情由 TMDB 提供 · 仅用于发现内容。"
                    },
                    color = Faint,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun RankingSwitcher(
    selected: DiscoverRanking,
    sections: List<RankingSection>,
    section: RankingSection?,
    onSelect: (DiscoverRanking) -> Unit,
    onSelectSection: (RankingSection) -> Unit,
) {
    val sources = DiscoverRanking.entries.filter { it.category == selected.category }
    val groups = sections.map { it.group }.distinct()
    val charts = sections.filter { it.group == section?.group }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RankingPills(RankingCategory.entries, selected.category, { it.label }) { category ->
            if (category != selected.category) onSelect(DiscoverRanking.entries.first { it.category == category })
        }
        val global = selected.category == RankingCategory.GLOBAL
        val flixPatrol = global && selected != DiscoverRanking.TRENDING
        key(selected.category) {
            if (global) {
                RankingPills(
                    listOf(if (flixPatrol) selected else DiscoverRanking.WORLD, DiscoverRanking.TRENDING),
                    selected,
                    { if (it == DiscoverRanking.TRENDING) it.label else "FlixPatrol" },
                    onSelect,
                )
            } else {
                RankingPills(sources, selected, { it.label }, onSelect)
            }
        }
        key(selected) {
            if (flixPatrol || groups.size > 1 || charts.size > 5) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (flixPatrol) {
                        RankingMenu(sources.filter { it.listSource != null }, selected, { it.label }, onSelect)
                    }
                    if (section != null && groups.size > 1) {
                        RankingMenu(groups, section.group, { it }) { group ->
                            onSelectSection(
                                sections.firstOrNull { it.group == group && it.label == section.label }
                                    ?: sections.first { it.group == group },
                            )
                        }
                    }
                    if (section != null && charts.size > 1) {
                        RankingMenu(charts, section, { it.label }, onSelectSection)
                    }
                }
            } else if (section != null && charts.size > 1) {
                RankingPills(charts, section, { it.label }, onSelectSection)
            }
        }
    }
}

@Composable
private fun <T> RankingMenu(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Box {
        Row(
            Modifier.clip(shape).background(CardWhite).border(1.dp, Hairline, shape)
                .clickable { expanded = true }.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(label(selected), color = InkSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Icon(ChevronRightIcon, null, Modifier.size(13.dp).graphicsLayer { rotationZ = 90f }, tint = InkSoft)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = CardWhite,
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option), color = if (option == selected) Accent else InkSoft, fontSize = 13.sp) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun <T> RankingPills(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            val active = option == selected
            val shape = RoundedCornerShape(999.dp)
            val interaction = remember { MutableInteractionSource() }
            Text(
                label(option),
                color = if (active) CardWhite else InkSoft,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .rememberPressScale(interaction, pressedScale = 0.95f)
                    .clip(shape)
                    .background(if (active) Accent else CardWhite)
                    .border(1.dp, if (active) Accent else Hairline, shape)
                    .selectable(
                        selected = active,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    )
                    .padding(horizontal = 13.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun CalendarScreen(
    library: LibrarySnapshot,
    onOpen: (MediaItem) -> Unit,
) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    val today = LocalDate.now()
    val allAirings = trackedAirings(library)
    val inMonth = allAirings.filter { YearMonth.from(it.second.date) == month }
    val selectedRows = inMonth
        .filter { it.second.date == selectedDate }
        .sortedBy { it.second.time.orEmpty() }
    val first = month.atDay(1)
    val emptyCount = first.dayOfWeek.value % 7
    val days: List<LocalDate?> =
        (0 until emptyCount).map { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    val eventDays = inMonth.groupingBy { it.second.date }.eachCount()
    val weeks = days.chunked(7).map { week ->
        if (week.size < 7) week + List(7 - week.size) { null } else week
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 54.dp, bottom = 170.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ScreenHeader("CALENDAR", "播出日历", "已订阅剧集的档期 · 自动同步到系统日历") }
        item {
            AppCard(Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${month.year} 年 ${month.monthValue} 月",
                            color = Ink,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text("${inMonth.size} 集排期", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    CircleArrow(ChevronLeftIcon, "上个月") {
                        val target = month.minusMonths(1)
                        month = target
                        selectedDate = if (YearMonth.from(today) == target) today else target.atDay(1)
                    }
                    Spacer(Modifier.width(8.dp))
                    CircleArrow(ChevronRightIcon, "下个月") {
                        val target = month.plusMonths(1)
                        month = target
                        selectedDate = if (YearMonth.from(today) == target) today else target.atDay(1)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    listOf("日", "一", "二", "三", "四", "五", "六").forEach { label ->
                        Text(label, Modifier.weight(1f), color = Faint, fontSize = 10.sp, textAlign = TextAlign.Center)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    weeks.forEach { week ->
                        Row(Modifier.fillMaxWidth()) {
                            week.forEach { date ->
                                DayCell(
                                    date = date,
                                    selected = selectedDate,
                                    eventDays = eventDays,
                                    today = today,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    date?.let { selectedDate = it }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            SectionHeader(
                selectedDate.format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)),
                "${selectedRows.size} 集",
            )
        }
        if (selectedRows.isEmpty()) {
            item { EmptyState("这一天没有已知排期", "选择其他日期查看已订阅剧集的排期。") }
        } else {
            items(selectedRows, key = { "calendar-${it.first.key}-${it.second.season}-${it.second.episode}" }) { row ->
                AiringCard(row.first, row.second, onClick = { onOpen(row.first) })
            }
        }
    }
}

@Composable
private fun CircleArrow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(40.dp)
            .rememberPressScale(interaction, pressedScale = 0.92f)
            .shadow(2.dp, CircleShape, clip = false, ambientColor = ShadowTint, spotColor = Ink.copy(alpha = .08f))
            .clip(CircleShape)
            .background(CardWhite)
            .border(1.dp, Hairline, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Ink, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun DayCell(
    date: LocalDate?,
    selected: LocalDate,
    eventDays: Map<LocalDate, Int>,
    today: LocalDate,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .height(44.dp)
            .rememberPressScale(interaction, pressedScale = 0.94f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                enabled = date != null,
                interactionSource = interaction,
                indication = null,
                onClickLabel = date?.let { "${it.monthValue}月${it.dayOfMonth}日" },
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (date != null) {
            val active = date == selected
            val isToday = date == today
            val hasEvents = (eventDays[date] ?: 0) > 0
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(30.dp)
                        .then(
                            if (active)
                                Modifier.shadow(
                                    3.dp,
                                    CircleShape,
                                    clip = false,
                                    ambientColor = ShadowTint,
                                    spotColor = Accent.copy(alpha = .35f),
                                )
                            else Modifier
                        )
                        .clip(CircleShape)
                        .background(if (active) Accent else Color.Transparent)
                        .then(if (isToday && !active) Modifier.border(1.5.dp, Accent, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${date.dayOfMonth}",
                        color = when {
                            active -> Paper
                            isToday -> AccentDeep
                            else -> InkSoft
                        },
                        fontSize = 13.sp,
                        fontWeight = if (active || isToday) FontWeight.SemiBold else FontWeight.Normal,
                        letterSpacing = (-0.1).sp,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (hasEvents) if (active) Paper else Accent else Color.Transparent),
                )
            }
        }
    }
}

private enum class LibraryFilter(val label: String) {
    SUBSCRIBED("订阅"), FINISHED("已看完"), DROPPED("弃剧")
}

@Composable
private fun LibraryScreen(
    library: LibrarySnapshot,
    onOpen: (MediaItem) -> Unit,
    onDrop: (MediaItem) -> Unit,
    onRestore: (MediaItem) -> Unit,
) {
    var filter by remember { mutableStateOf(LibraryFilter.SUBSCRIBED) }
    val activeCount = activeTrackingCount(library)
    val totalMinutes = library.items.values.sumOf { item -> watchedMinutes(item, library.progress[item.key]) }
    val watchLabel = when {
        totalMinutes <= 0 -> "已看 0 分钟"
        totalMinutes < 60 -> "已看 $totalMinutes 分钟"
        totalMinutes % 60 == 0 -> "已看 ${totalMinutes / 60} 小时"
        else -> "已看 ${totalMinutes / 60} 小时 ${totalMinutes % 60} 分"
    }
    val cards = library.items.values.mapNotNull { item ->
        val entry = library.entries[item.key] ?: Entry()
        val progress = library.progress[item.key]
        val episodeCount = progress?.watchedBySeason.orEmpty().values.sumOf { it.size }
        val totalEpisodes = item.seasons.sumOf { it.episodes.size }
        val watchedMovie = progress?.movieWatchedAt != null
        val finished = if (item.kind == MediaKind.MOVIE) watchedMovie else totalEpisodes > 0 && episodeCount >= totalEpisodes
        val matches = when (filter) {
            LibraryFilter.SUBSCRIBED -> entry.tracked && !entry.dropped
            LibraryFilter.FINISHED -> finished
            LibraryFilter.DROPPED -> entry.dropped
        }
        if (matches) Triple(item, entry, episodeCount) else null
    }.sortedBy { it.first.title.lowercase(Locale.ROOT) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 54.dp, bottom = 170.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                "LIBRARY",
                "我的追剧",
                "订阅 $activeCount/${ZhuijuViewModel.FREE_TRACK_LIMIT} 部 · $watchLabel",
            )
        }
        item { FilterBar(filter) { filter = it } }
        item { SectionHeader(filter.label, "${cards.size} 部") }
        if (cards.isEmpty()) {
            item {
                EmptyState(
                    when (filter) {
                        LibraryFilter.SUBSCRIBED -> "还没有订阅作品"
                        LibraryFilter.FINISHED -> "还没有看完的作品"
                        LibraryFilter.DROPPED -> "弃剧会保留观看记录"
                    },
                    if (filter == LibraryFilter.SUBSCRIBED) "在发现页搜索作品，打开详情后点「订阅」。" else null,
                )
            }
        }
        items(cards, key = { it.first.key }) { (item, entry, watched) ->
            val totalEpisodes = item.seasons.sumOf { it.episodes.size }
            val fraction = if (totalEpisodes > 0) watched.toFloat() / totalEpisodes else null
            MediaRow(
                item,
                onClick = { onOpen(item) },
                progress = if (item.kind == MediaKind.SHOW) fraction else null,
                progressLabel = if (item.kind == MediaKind.SHOW && totalEpisodes > 0) "$watched/$totalEpisodes 集" else null,
            ) {
                if (entry.dropped) {
                    TextButton(
                        onClick = { onRestore(item) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Confirm),
                    ) {
                        Text("恢复", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else if (item.kind == MediaKind.SHOW) {
                    if (entry.tracked) {
                        TextButton(
                            onClick = { onDrop(item) },
                            colors = ButtonDefaults.textButtonColors(contentColor = Estimate),
                        ) {
                            Text("弃剧", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterBar(selected: LibraryFilter, onSelect: (LibraryFilter) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(PaperDeep)
            .selectableGroup()
            .padding(4.dp),
    ) {
        LibraryFilter.entries.forEach { option ->
            val active = option == selected
            val interaction = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .weight(1f)
                    .height(38.dp)
                    .rememberPressScale(interaction, pressedScale = 0.96f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) CardWhite else Color.Transparent)
                    .then(
                        if (active) Modifier.shadow(2.dp, RoundedCornerShape(999.dp), clip = false, spotColor = Ink.copy(alpha = .10f))
                        else Modifier
                    )
                    .selectable(
                        selected = active,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(option) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.label,
                    color = if (active) Ink else Muted,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun DetailScreen(
    state: ZhuijuUiState,
    item: MediaItem,
    onBack: () -> Unit,
    onNewSeasonAlert: (MediaItem, Boolean) -> Unit,
    onUnscheduledAlert: (MediaItem, Boolean) -> Unit,
    onWatched: (MediaItem, Int, Int, Boolean) -> Unit,
) {
    val entry = state.library.entries[item.key] ?: Entry()
    val progress = state.library.progress[item.key] ?: ShowProgress()
    val next = nextAiring(item, entry)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 42.dp, bottom = 210.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleArrow(ChevronLeftIcon, "返回", onBack)
                Spacer(Modifier.width(10.dp))
                Text("作品详情", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp)
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    Poster(item.posterUrl, item.title, Modifier.width(104.dp).height(156.dp), corner = 14.dp)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            item.title,
                            color = Ink,
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.originalTitle.isNotBlank() && item.originalTitle != item.title) {
                            Spacer(Modifier.height(4.dp))
                            Text(item.originalTitle, color = Faint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(9.dp))
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MetaPill(if (item.kind == MediaKind.MOVIE) "电影" else "剧集", emphasized = true)
                            item.firstAirDate?.take(4)?.let { MetaPill(it) }
                            statusLabel(item.status)?.let { MetaPill(it) }
                        }
                        item.rating?.takeIf { it > 0 }?.let { rating ->
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("★", color = Accent, fontSize = 13.sp)
                                Spacer(Modifier.width(3.dp))
                                Text("%.1f".format(Locale.ROOT, rating), color = InkSoft, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(6.dp))
                                Text("TMDB 评分", color = Faint, fontSize = 10.sp)
                            }
                        }
                        if (item.seasons.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("${item.seasons.size} 季 · ${item.seasons.sumOf { it.episodes.size }} 集", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
                if (item.genres.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(item.genres.joinToString(" · "), color = Muted, fontSize = 11.sp)
                }
                if (item.summary.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(item.summary, color = InkSoft, fontSize = 12.sp, lineHeight = 19.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (state.loadingDetail) item { LoadingState("正在加载季集与播出时间…") }
        state.detailError?.let { error -> item { EmptyState("详情加载失败", error) } }
        item {
            AppCard(
                Modifier.fillMaxWidth(),
                container = AccentSoft,
                borderColor = Accent.copy(alpha = .22f),
                contentPadding = 16.dp,
            ) {
                if (item.kind == MediaKind.MOVIE) {
                    Text("上映日期", color = AccentDeep, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        next?.date?.format(DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日", Locale.CHINA)) ?: "尚未公布",
                        color = Ink,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("电影只播一次，订阅后会按上映日期同步到系统日历。", color = Muted, fontSize = 10.sp, lineHeight = 16.sp)
                } else {
                    Text("下一集", color = AccentDeep, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    if (next == null) {
                        Spacer(Modifier.height(6.dp))
                        Text("暂无下一集排期", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text("订阅后会根据 TMDB / TVDB 的排期自动更新。", color = Muted, fontSize = 11.sp, lineHeight = 17.sp)
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            next.episodeLabel,
                            color = Ink,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                        )
                        next.name.takeIf(String::isNotBlank)?.let {
                            Spacer(Modifier.height(3.dp))
                            Text(it, color = InkSoft, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            airingLabel(next),
                            color = if (next.dateConflict || next.estimated) Estimate else Confirm,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (next.dateConflict) {
                            Spacer(Modifier.height(4.dp))
                            Text("TMDB 和 TVDB 的播出日期有出入，已标记待核对。", color = Estimate, fontSize = 10.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("订阅并开启提醒后，排期自动同步到系统日历。", color = Muted, fontSize = 10.sp)
                        if (next.time != null && entry.customSchedule == null && item.sourceTimeZone != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "TVDB 常规排期 · ${item.sourceTimeZone} · ${item.sourceAirTime.orEmpty()}",
                                color = Faint,
                                fontSize = 9.sp,
                            )
                        }
                    }
                }
            }
        }
        if (item.kind == MediaKind.SHOW) {
            item {
                AppCard(Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                    Text("新季与定档提醒", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    PreferenceSwitch("新一季更新时提醒", entry.notifyNewSeason) { onNewSeasonAlert(item, it) }
                    PreferenceSwitch("新季尚未定档时提醒", entry.notifyUnscheduled) { onUnscheduledAlert(item, it) }
                }
            }
            items(item.seasons, key = { "season-${it.number}" }) { season ->
                AppCard(Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "第 ${season.number} 季",
                            color = Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text("${season.episodes.size} 集", color = Muted, fontSize = 11.sp)
                    }
                    season.episodes.forEachIndexed { index, episode ->
                        if (index > 0) {
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Hairline, thickness = 1.dp)
                        }
                        val watched = episode.number in progress.watchedBySeason[season.number].orEmpty()
                        EpisodeProgressRow(episode, watched) {
                            onWatched(item, season.number, episode.number, !watched)
                        }
                    }
                }
            }
            if (item.seasons.isEmpty() && !state.loadingDetail) {
                item { EmptyState("暂无季集详情", "检查网络后重试，或稍后刷新 TMDB 数据。") }
            }
        }
        item {
            Text(
                "资料与海报 © TMDB · 内容版权归各自权利人所有",
                color = Faint,
                fontSize = 10.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun MetaPill(text: String, emphasized: Boolean = false) {
    Text(
        text,
        color = if (emphasized) AccentDeep else Muted,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (emphasized) AccentSoft else PaperDeep)
            .padding(horizontal = 9.dp, vertical = 3.5.dp),
    )
}

@Composable
private fun DetailActionButtons(
    item: MediaItem,
    entry: Entry,
    progress: ShowProgress,
    onSubscribe: (MediaItem) -> Unit,
    onReminder: (MediaItem) -> Unit,
    onSchedule: (MediaItem, CustomSchedule) -> Unit,
    onMovieWatched: (MediaItem, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showScheduleDialog by remember(item.key) { mutableStateOf(false) }
    val subscribed = entry.tracked && !entry.dropped
    Column(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.kind == MediaKind.MOVIE) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    label = if (subscribed) "已订阅" else "订阅",
                    onClick = { onSubscribe(item) },
                    modifier = Modifier.weight(1f),
                    container = if (subscribed) Confirm else Accent,
                    contentColor = Color.White,
                )
                PillButton(
                    label = if (progress.movieWatchedAt != null) "已看过" else "标记看过",
                    onClick = { onMovieWatched(item, progress.movieWatchedAt == null) },
                    modifier = Modifier.weight(1f),
                    container = if (progress.movieWatchedAt != null) ConfirmSoft else CardWhite,
                    contentColor = if (progress.movieWatchedAt != null) Confirm else Ink,
                    border = if (progress.movieWatchedAt != null) Confirm.copy(alpha = .35f) else Line,
                )
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    label = if (subscribed) "已订阅" else "订阅",
                    onClick = { onSubscribe(item) },
                    modifier = Modifier.weight(1f),
                    container = if (subscribed) Confirm else Accent,
                    contentColor = Color.White,
                )
                PillButton(
                    label = "自定义排期",
                    onClick = { showScheduleDialog = true },
                    modifier = Modifier.weight(1f),
                    container = if (entry.customSchedule != null) ConfirmSoft else CardWhite,
                    contentColor = if (entry.customSchedule != null) Confirm else Ink,
                    border = if (entry.customSchedule != null) Confirm.copy(alpha = .35f) else Line,
                )
            }
            PillButton(
                label = if (entry.remind) "提醒已开" else "开启提醒",
                onClick = { onReminder(item) },
                modifier = Modifier.fillMaxWidth(),
                container = if (entry.remind) ConfirmSoft else CardWhite,
                contentColor = if (entry.remind) Confirm else Ink,
                border = if (entry.remind) Confirm.copy(alpha = .35f) else Line,
            )
        }
    }
    if (showScheduleDialog) {
        CustomScheduleDialog(
            current = entry.customSchedule,
            onDismiss = { showScheduleDialog = false },
            onSave = { schedule ->
                onSchedule(item, schedule)
                showScheduleDialog = false
            },
        )
    }
}

@Composable
private fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color,
    contentColor: Color,
    border: Color? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) .97f else 1f,
        animationSpec = tween(durationMillis = 110),
        label = "pill-press",
    )
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(container)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PreferenceSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Column {
        HorizontalDivider(color = Hairline, thickness = 1.dp)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = InkSoft, fontSize = 13.sp)
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun EpisodeProgressRow(
    episode: Episode,
    watched: Boolean,
    onToggle: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .rememberPressScale(interaction, pressedScale = 0.98f)
            .clickable(interactionSource = interaction, indication = null, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = watched, onCheckedChange = { onToggle() })
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Text(
                "${episode.label}${episode.name.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}",
                color = Ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(episode.airDate, episode.runtimeMinutes?.let { "$it 分钟" })
                    .joinToString(" · ").ifBlank { "尚未公布播出日期" },
                color = Muted,
                fontSize = 11.sp,
            )
        }
        if (watched) {
            Text(
                "已看",
                color = Confirm,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(ConfirmSoft)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun CustomScheduleDialog(current: CustomSchedule?, onDismiss: () -> Unit, onSave: (CustomSchedule) -> Unit) {
    var date by remember { mutableStateOf(current?.premiereDate ?: LocalDate.now().toString()) }
    var time by remember { mutableStateOf(current?.airTime ?: "20:00") }
    var total by remember { mutableStateOf((current?.totalEpisodes ?: 12).toString()) }
    var repeatUnit by remember { mutableStateOf(current?.repeatUnit ?: "week") }
    var interval by remember { mutableStateOf((current?.repeatInterval ?: 1).toString()) }
    val weekdays = remember { mutableStateListOf<Int>().also { it.addAll(current?.weekdays.orEmpty()) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = CardWhite,
        title = { Text("自定义播出排期", color = Ink, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("首播日期 · 重复规律 · 总集数", color = Muted, fontSize = 11.sp)
                TextField(
                    value = date,
                    onValueChange = { date = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("日期 YYYY-MM-DD") },
                    shape = RoundedCornerShape(12.dp),
                    colors = dialogFieldColors(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = repeatUnit == "week",
                        onClick = { repeatUnit = "week" },
                        colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = Muted),
                    )
                    Text("每周", color = Ink, fontSize = 12.sp)
                    Spacer(Modifier.width(4.dp))
                    RadioButton(
                        selected = repeatUnit == "day",
                        onClick = { repeatUnit = "day" },
                        colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = Muted),
                    )
                    Text("每天", color = Ink, fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    TextField(
                        value = interval,
                        onValueChange = { interval = it.filter(Char::isDigit).take(2) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("间隔") },
                        shape = RoundedCornerShape(12.dp),
                        colors = dialogFieldColors(),
                    )
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf("日", "一", "二", "三", "四", "五", "六").forEachIndexed { day, label ->
                        val selected = day in weekdays
                        FilterChip(
                            selected = selected,
                            onClick = { if (selected) weekdays.remove(day) else weekdays.add(day) },
                            label = { Text(label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = PaperDeep,
                                selectedContainerColor = Ink,
                                labelColor = Muted,
                                selectedLabelColor = Paper,
                            ),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        value = total,
                        onValueChange = { total = it.filter(Char::isDigit).take(4) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("总集数") },
                        shape = RoundedCornerShape(12.dp),
                        colors = dialogFieldColors(),
                    )
                    TextField(
                        value = time,
                        onValueChange = { time = it.take(5) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("时间 HH:mm") },
                        shape = RoundedCornerShape(12.dp),
                        colors = dialogFieldColors(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val validDate = runCatching { LocalDate.parse(date) }.isSuccess
                    val validTime = runCatching { LocalTime.parse(time) }.isSuccess
                    val count = total.toIntOrNull()?.coerceIn(1, 2000)
                    if (validDate && validTime && count != null) {
                        onSave(
                            CustomSchedule(
                                date,
                                repeatUnit,
                                interval.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                                weekdays.toList(),
                                count,
                                time,
                            ),
                        )
                    }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = Accent),
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = Muted)) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun dialogFieldColors() = TextFieldDefaults.colors(
    focusedTextColor = Ink,
    unfocusedTextColor = Ink,
    focusedContainerColor = PaperDeep,
    unfocusedContainerColor = PaperDeep,
    focusedIndicatorColor = Accent,
    unfocusedIndicatorColor = Line,
    cursorColor = Accent,
    focusedLabelColor = AccentDeep,
    unfocusedLabelColor = Muted,
)

internal fun trackedAirings(library: LibrarySnapshot): List<Pair<MediaItem, Airing>> = library.entries.mapNotNull { (key, entry) ->
    if (!entry.tracked || entry.dropped || !entry.remind) return@mapNotNull null
    val item = library.items[key] ?: return@mapNotNull null
    item to effectiveAirings(item, entry)
}.flatMap { (item, airings) -> airings.map { item to it } }.sortedWith(
    compareBy({ it.second.date }, { it.second.time.orEmpty() }, { it.second.season }, { it.second.episode }),
)

private fun airingLabel(airing: Airing, isMovie: Boolean = false): String = buildString {
    append(airing.date.format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)))
    when {
        isMovie -> append(" · 上映")
        airing.dateConflict -> append(" · 日期待核对")
        airing.time == null -> append(" · 时刻未定")
        airing.estimated -> append(" · 预计 ${airing.time}")
        else -> append(" · ${airing.time}")
    }
}

private fun greeting(): String = when (java.time.LocalTime.now().hour) {
    in 5..10 -> "早上好"
    in 11..13 -> "中午好"
    in 14..17 -> "下午好"
    else -> "晚上好"
}

private val CALENDAR_PERMISSIONS = arrayOf(
    android.Manifest.permission.READ_CALENDAR,
    android.Manifest.permission.WRITE_CALENDAR,
)
