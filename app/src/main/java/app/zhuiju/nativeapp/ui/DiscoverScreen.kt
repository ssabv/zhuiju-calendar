package app.zhuiju.nativeapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zhuiju.nativeapp.data.RankingSection
import app.zhuiju.nativeapp.domain.MediaItem
import java.util.Locale
import kotlinx.coroutines.flow.first

private val SearchHeight = 38.dp
private val CategoryHeight = 32.dp
private val CategoryInset = 3.dp
private val SourceHeight = 30.dp
private val FilterGap = 7.dp
private val CaptionGap = 5.dp
private const val PaginationItem = "ranking-pagination"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverScreen(
    state: ZhuijuUiState,
    onSearch: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSelectRanking: (DiscoverRanking) -> Unit = {},
    onSelectSection: (RankingSection) -> Unit = {},
    onLoadMoreRanking: () -> Unit = {},
    onVisiblePosters: (DiscoverRanking, Set<String>) -> Unit = { _, _ -> },
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val searching = state.query.isNotBlank()
    val ranking = state.selectedRanking
    LaunchedEffect(searching) {
        if (!searching) onSelectRanking(ranking)
    }
    val section = state.selectedSections[ranking]
    val allResults = if (searching) state.searchResults else section?.items.orEmpty()
    val visibleCount = state.rankingVisibleCounts[ranking]
    val results = if (searching || visibleCount == null) allResults else allResults.take(visibleCount)
    val rankingError = state.rankingErrors[ranking]
    val refreshing = if (searching) state.loadingSearch else ranking in state.loadingRankings
    val showingAnime = !searching && ranking == DiscoverRanking.UPCOMING_ANIME
    val rankingEntries = if (searching) emptyList() else buildRankingGridEntries(allResults, showingAnime, visibleCount)
    val visibleMediaKeys by rememberUpdatedState(
        rankingEntries.mapNotNull { entry -> entry.item?.let { entry.key to it.key } }.toMap(),
    )
    val loadMoreRanking by rememberUpdatedState(onLoadMoreRanking)
    val visiblePosters by rememberUpdatedState(onVisiblePosters)
    val hasMore = !searching && ranking in state.rankingsWithMore
    val pageError = state.rankingPageErrors[ranking]
    val canLoadMore = hasMore && !refreshing && ranking !in state.loadingRankingPages && pageError == null
    LaunchedEffect(ranking, canLoadMore, results.size) {
        if (canLoadMore) {
            snapshotFlow { gridState.layoutInfo.visibleItemsInfo.any { it.key == PaginationItem } }.first { it }
            loadMoreRanking()
        }
    }
    val shouldEnrichPosters = !searching && !refreshing && ranking.listSource != null
    LaunchedEffect(shouldEnrichPosters, ranking, section?.group, section?.label, results.size) {
        if (shouldEnrichPosters) {
            snapshotFlow {
                gridState.layoutInfo.visibleItemsInfo.mapNotNull {
                    (it.key as? String)?.let { key -> visibleMediaKeys[key] }
                }.toSet()
            }.collect { keys -> visiblePosters(ranking, keys) }
        }
    }
    PullToRefreshBox(
        isRefreshing = refreshing && results.isNotEmpty(),
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val availableHeight = maxHeight - WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val compact = availableHeight < 700.dp
            val side = 16.dp
            val rowGap = if (compact) 7.dp else 10.dp
            val columnGap = 10.dp
            val cellWidth = (maxWidth - side * 2 - columnGap * 2) / 3
            val controls = SearchHeight + CategoryHeight + CategoryInset * 2 + FilterGap + SourceHeight
            val caption = CaptionGap + with(LocalDensity.current) { 20.sp.toDp() }
            // Allow for the dock and five gaps through row three. Keep portrait covers on shorter screens.
            val posterHeight = ((availableHeight - 76.dp - controls - rowGap * 5) / 3 - caption)
                .coerceIn(cellWidth * 1.10f, cellWidth * 1.5f)

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = side, end = side, top = rowGap, bottom = 132.dp),
                horizontalArrangement = Arrangement.spacedBy(columnGap),
                verticalArrangement = Arrangement.spacedBy(rowGap),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DiscoverHeader(state.query, onSearch)
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    if (searching) {
                        SectionHeader("搜索结果", "${results.size} 条")
                    } else {
                        RankingSwitcher(
                            ranking,
                            state.rankingSections[ranking].orEmpty(),
                            section,
                            onSelectRanking,
                            onSelectSection,
                        )
                    }
                }
                if (results.isEmpty() || (!searching && rankingError != null)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        when {
                            searching && refreshing -> LoadingState("正在搜索 TMDB…")
                            searching && state.error != null -> EmptyState("搜索暂不可用", state.error)
                            searching -> EmptyState("没有找到相关内容", "试试剧名的另一种写法，或搜索英文原名。")
                            showingAnime && refreshing && results.isEmpty() -> LoadingState("正在获取待播番剧…")
                            refreshing && results.isEmpty() -> LoadingState("正在获取榜单…")
                            showingAnime && rankingError != null && results.isEmpty() -> EmptyState("待播番剧暂不可用", rankingError)
                            rankingError != null && results.isEmpty() -> EmptyState("榜单暂不可用", rankingError)
                            rankingError != null -> Text(rankingError, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                            showingAnime -> EmptyState("暂无待播番剧", "下拉刷新，重新获取 AniList 排期。")
                            else -> EmptyState("暂无榜单内容", "下拉刷新，重新获取榜单。")
                        }
                    }
                }
                if (searching) {
                    items(results, key = { it.key }, span = { GridItemSpan(maxLineSpan) }) { item ->
                        MediaRow(
                            item,
                            onClick = { onOpen(item) },
                            subscribed = state.library.entries[item.key]?.let { it.tracked && !it.dropped } == true,
                        )
                    }
                } else {
                    items(
                        rankingEntries,
                        key = { it.key },
                        span = { if (it.item == null) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                    ) { entry ->
                        if (entry.seasonLabel != null) {
                            UpcomingSeasonHeader(entry.seasonLabel)
                        } else {
                            entry.item?.let { item ->
                                RankingPoster(item, entry.rank, posterHeight) { onOpen(item) }
                            }
                        }
                    }
                }
                if (hasMore) {
                    item(key = PaginationItem, span = { GridItemSpan(maxLineSpan) }) {
                        if (pageError != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(pageError, color = Muted, fontSize = 12.sp)
                                TextButton(onClick = onLoadMoreRanking) { Text("重试加载") }
                            }
                        } else if (ranking in state.loadingRankingPages) {
                            Text("正在加载更多…", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
                        } else {
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        when {
                            searching -> "数据与海报来自 TMDB · 搜索结果不会被用于播放或下载内容。"
                            ranking == DiscoverRanking.TRENDING -> "数据与海报来自 TMDB · 仅用于发现内容。"
                            showingAnime -> "榜单来自 AniList · 详情由 TMDB 提供。"
                            ranking == DiscoverRanking.UPCOMING_MOVIES -> "榜单来自豆瓣 · 详情由 TMDB 提供。"
                            ranking.category == RankingCategory.GLOBAL -> "榜单来自 List · FlixPatrol · 详情由 TMDB 提供。"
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
}

internal data class RankingGridEntry(
    val key: String,
    val item: MediaItem? = null,
    val rank: Int? = null,
    val seasonLabel: String? = null,
)

internal fun buildRankingGridEntries(
    results: List<MediaItem>,
    showingAnime: Boolean,
    visibleCount: Int? = null,
): List<RankingGridEntry> = buildList {
    val limit = visibleCount ?: results.size
    if (!showingAnime) {
        results.take(limit).forEachIndexed { index, item ->
            add(RankingGridEntry(item.key, item, rank = index + 1))
        }
        return@buildList
    }

    val groups = results.groupBy { it.upcomingSeasonLabel?.takeIf(String::isNotBlank) }
    var remaining = limit
    for ((season, items) in groups.entries.sortedBy { it.key == null }) {
        if (remaining == 0) break
        val header = season ?: "季度未定".takeIf { groups.size > 1 }
        if (header != null) add(RankingGridEntry("upcoming-season-$header", seasonLabel = header))
        val visibleItems = items.take(remaining)
        visibleItems.forEach { item ->
            add(RankingGridEntry(item.rankingEntryKey ?: item.key, item))
        }
        remaining -= visibleItems.size
    }
}

@Composable
private fun UpcomingSeasonHeader(label: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(4.dp, 17.dp).background(Accent, RoundedCornerShape(2.dp)))
        Text(label, color = Ink, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.weight(1f).height(1.dp).background(Hairline))
    }
}

@Composable
private fun DiscoverHeader(query: String, onSearch: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(
            visible = !focused && query.isEmpty(),
            enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
            exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(3.dp, 18.dp).background(Accent, CircleShape))
                Spacer(Modifier.width(7.dp))
                Text(
                    if (LocalDensity.current.fontScale > 1.3f) "发现" else "找一部想看的",
                    color = Ink,
                    fontSize = 18.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(12.dp))
            }
        }
        BasicTextField(
            value = query,
            onValueChange = onSearch,
            modifier = Modifier.weight(1f)
                .background(CardWhite.copy(alpha = .85f), CircleShape)
                .border(1.dp, if (focused) InkSoft else Hairline, CircleShape)
                .semantics { contentDescription = "搜索剧集或电影" },
            interactionSource = interaction,
            singleLine = true,
            textStyle = TextStyle(color = Ink, fontSize = 14.sp, lineHeight = 20.sp),
            cursorBrush = SolidColor(Ink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Row(
                    Modifier.heightIn(min = SearchHeight).padding(start = 12.dp, end = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SearchIcon, null, Modifier.size(16.dp), tint = Muted)
                    Spacer(Modifier.width(7.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text("搜索剧集或电影", color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        input()
                    }
                    if (focused || query.isNotEmpty()) {
                        Box(
                            Modifier.size(SearchHeight).clip(CircleShape).clickable(role = Role.Button) {
                                if (query.isNotEmpty()) onSearch("")
                                focus.clearFocus()
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(CloseIcon, if (query.isEmpty()) "收起搜索" else "清除搜索", Modifier.size(16.dp), tint = Muted)
                        }
                    }
                }
            },
        )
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
    Column(verticalArrangement = Arrangement.spacedBy(FilterGap)) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().background(Ink.copy(alpha = .055f), CircleShape).padding(CategoryInset),
        ) {
            // Let the strip scroll if larger accessibility fonts need more than a quarter of the width.
            val segmentWidth = maxWidth / RankingCategory.entries.size
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
                RankingCategory.entries.forEach { category ->
                    RankingChoice(
                        label = category.label,
                        active = category == selected.category,
                        modifier = Modifier.widthIn(min = segmentWidth),
                        primary = true,
                    ) {
                        onSelect(DiscoverRanking.entries.first { it.category == category })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            key(selected.category) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DiscoverRanking.entries.filter { it.category == selected.category }.forEach { source ->
                        RankingChoice(source.label, source == selected) { onSelect(source) }
                    }
                }
            }
            if (section != null && sections.size > 1) {
                Spacer(Modifier.padding(horizontal = 6.dp).size(1.dp, 16.dp).background(Ink.copy(alpha = .14f)))
                RankingMenu(sections, section, onSelectSection)
            }
        }
    }
}

@Composable
private fun RankingChoice(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onSelect: () -> Unit,
) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        if (active) requester.bringIntoView()
    }
    val interaction = remember { MutableInteractionSource() }
    val background by animateColorAsState(
        when {
            active -> if (primary) Ink else InkSoft
            primary -> Color.Transparent
            else -> CardWhite.copy(alpha = .72f)
        },
        animationSpec = tween(160),
        label = "ranking-choice",
    )
    val foreground by animateColorAsState(
        if (active) CardWhite else InkSoft,
        animationSpec = tween(160),
        label = "ranking-label",
    )
    Box(
        modifier
            .bringIntoViewRequester(requester)
            .heightIn(min = if (primary) CategoryHeight else SourceHeight)
            .rememberPressScale(interaction, pressedScale = .96f)
            .clip(CircleShape)
            .background(background)
            .then(if (primary) Modifier else Modifier.border(1.dp, Line, CircleShape))
            .selectable(
                selected = active,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = { if (!active) onSelect() },
            )
            .padding(horizontal = if (primary) 5.dp else 11.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = foreground,
            fontSize = if (primary) 13.sp else 12.sp,
            lineHeight = 18.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private val RankingSection.menuLabel: String
    get() = listOf(group, label).filter(String::isNotBlank).joinToString(" · ").ifBlank { "全部" }

@Composable
private fun RankingMenu(
    options: List<RankingSection>,
    selected: RankingSection,
    onSelect: (RankingSection) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.widthIn(max = 132.dp).heightIn(min = SourceHeight).clip(CircleShape)
                .clickable(role = Role.Button) { expanded = true }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                selected.menuLabel,
                modifier = Modifier.weight(1f, fill = false),
                color = Ink,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(ChevronRightIcon, null, Modifier.size(13.dp).rotate(90f), tint = Muted)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = CardWhite,
        ) {
            options.forEach { option ->
                val active = option == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            option.menuLabel,
                            color = if (active) Ink else InkSoft,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    modifier = Modifier.background(if (active) Paper else Color.Transparent),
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
private fun RankingPoster(item: MediaItem, rank: Int?, height: Dp, onOpen: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .rememberPressScale(interaction, pressedScale = .97f)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onOpen),
    ) {
        Box(Modifier.fillMaxWidth().height(height).clip(shape)) {
            Poster(item.posterUrl, item.title, Modifier.matchParentSize().clearAndSetSemantics {}, corner = 0.dp)
            item.seasonLabel?.let { label ->
                Text(
                    label,
                    color = Color.White,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(Ink.copy(alpha = .9f), RoundedCornerShape(topStart = 8.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            if (rank != null) {
                Text(
                    rank.toString().padStart(2, '0'),
                    color = Color(0xFFFF9968),
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.background(Ink.copy(alpha = .92f), RoundedCornerShape(bottomEnd = 10.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = CaptionGap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                item.title,
                modifier = Modifier.weight(1f),
                color = Ink,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item.rating?.takeIf { it > 0 }?.let { rating ->
                Text(
                    "★${"%.1f".format(Locale.ROOT, rating)}",
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        if (rank == null) {
            item.firstAirDate?.let { date ->
                Text(date, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
    }
}
