package app.zhuiju.nativeapp.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.zhuiju.nativeapp.data.ANILIST_MEDIA_PREFIX
import app.zhuiju.nativeapp.data.AniListCursor
import app.zhuiju.nativeapp.data.AniListRepository
import app.zhuiju.nativeapp.data.AnimeTmdbMappingRepository
import app.zhuiju.nativeapp.data.DoubanRankingRepository
import app.zhuiju.nativeapp.data.LibraryStore
import app.zhuiju.nativeapp.data.ListRankingRepository
import app.zhuiju.nativeapp.data.ListRankingSource
import app.zhuiju.nativeapp.data.RankingResult
import app.zhuiju.nativeapp.data.RankingSection
import app.zhuiju.nativeapp.data.SystemCalendarSync
import app.zhuiju.nativeapp.data.TmdbRepository
import app.zhuiju.nativeapp.data.TvdbScheduleRepository
import app.zhuiju.nativeapp.data.hasCalendarPermissions
import app.zhuiju.nativeapp.data.withRefreshedItem
import app.zhuiju.nativeapp.domain.CustomSchedule
import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.SubscribeResult
import app.zhuiju.nativeapp.domain.activeTrackingCount
import app.zhuiju.nativeapp.domain.markDropped
import app.zhuiju.nativeapp.domain.restoreDropped
import app.zhuiju.nativeapp.domain.setWatched
import app.zhuiju.nativeapp.domain.subscribe
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update

enum class RankingCategory(val label: String) {
    UPCOMING("近期上线"), DOMESTIC("国内热榜"), ANIME("热门番剧"), GLOBAL("全球热榜"),
}

enum class DiscoverRanking(
    val category: RankingCategory,
    val label: String,
    val listSource: ListRankingSource? = null,
) {
    UPCOMING_MOVIES(RankingCategory.UPCOMING, "待映电影"),
    UPCOMING_SHOWS(RankingCategory.UPCOMING, "待播剧集", ListRankingSource.DOUBAN_UPCOMING),
    UPCOMING_ANIME(RankingCategory.UPCOMING, "待播番剧"),
    DOUBAN(RankingCategory.DOMESTIC, "豆瓣热榜", ListRankingSource.DOUBAN_HOT),
    ANIGAMER(RankingCategory.ANIME, "动画疯", ListRankingSource.ANIGAMER_HOT),
    WORLD(RankingCategory.GLOBAL, "全球", ListRankingSource.FLIX_WORLD),
    US(RankingCategory.GLOBAL, "美国", ListRankingSource.FLIX_US),
    TW(RankingCategory.GLOBAL, "台湾", ListRankingSource.FLIX_TW),
    HK(RankingCategory.GLOBAL, "香港", ListRankingSource.FLIX_HK),
    SG(RankingCategory.GLOBAL, "新加坡", ListRankingSource.FLIX_SG),
    KR(RankingCategory.GLOBAL, "韩国", ListRankingSource.FLIX_KR),
    JP(RankingCategory.GLOBAL, "日本", ListRankingSource.FLIX_JP),
    TRENDING(RankingCategory.GLOBAL, "正在流行"),
    ;

    val cacheKey: String get() = when (this) {
        UPCOMING_MOVIES -> "movie_soon"
        UPCOMING_ANIME -> "anilist-upcoming"
        TRENDING -> "tmdb-trending"
        else -> requireNotNull(listSource).cacheKey
    }
}

internal suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (error: Throwable) {
    Result.failure(error)
}

data class ZhuijuUiState(
    val library: LibrarySnapshot = LibrarySnapshot(),
    val selectedRanking: DiscoverRanking = DiscoverRanking.UPCOMING_MOVIES,
    val rankingSections: Map<DiscoverRanking, List<RankingSection>> = emptyMap(),
    val selectedSections: Map<DiscoverRanking, RankingSection> = emptyMap(),
    val loadingRankings: Set<DiscoverRanking> = emptySet(),
    val rankingErrors: Map<DiscoverRanking, String> = emptyMap(),
    val rankingsWithMore: Set<DiscoverRanking> = emptySet(),
    val loadingRankingPages: Set<DiscoverRanking> = emptySet(),
    val rankingPageErrors: Map<DiscoverRanking, String> = emptyMap(),
    val rankingVisibleCounts: Map<DiscoverRanking, Int> = emptyMap(),
    val searchResults: List<MediaItem> = emptyList(),
    val query: String = "",
    val loadingSearch: Boolean = false,
    val loadingDetail: Boolean = false,
    val refreshing: Boolean = false,
    val lastRefreshAt: String? = null,
    val error: String? = null,
    val detailError: String? = null,
    val selectedItem: MediaItem? = null,
    val message: String? = null,
)

internal fun ZhuijuUiState.withSearchQuery(query: String): ZhuijuUiState = copy(
    query = query,
    searchResults = emptyList(),
    loadingSearch = query.isNotBlank(),
    error = null,
)

internal fun ZhuijuUiState.withRankingSections(ranking: DiscoverRanking, sections: List<RankingSection>): ZhuijuUiState {
    val previous = selectedSections[ranking]
    val selected = sections.firstOrNull { it.group == previous?.group && it.label == previous.label }
        ?: sections.firstOrNull { it.group == previous?.group }
        ?: sections.firstOrNull() ?: return this
    return copy(
        rankingSections = rankingSections + (ranking to sections),
        selectedSections = selectedSections + (ranking to selected),
    )
}

internal fun ZhuijuUiState.withRankingResult(ranking: DiscoverRanking, result: RankingResult): ZhuijuUiState {
    val error = when {
        result.stale -> "更新失败，正在显示上次保存的榜单。"
        !result.complete -> "部分条目未能匹配，下拉刷新可重试。"
        else -> null
    }
    return withRankingSections(ranking, result.sections).copy(
        rankingErrors = if (error == null) rankingErrors - ranking else rankingErrors + (ranking to error),
    )
}

private const val DISCOVER_PAGE_SIZE = 20

private fun isNetworkPagedRanking(ranking: DiscoverRanking): Boolean =
    ranking == DiscoverRanking.UPCOMING_ANIME || ranking == DiscoverRanking.TRENDING

private fun prioritizeMappedAnime(items: List<MediaItem>): List<MediaItem> {
    val (mapped, pending) = items.partition { !it.key.startsWith(ANILIST_MEDIA_PREFIX) }
    return mapped + pending
}

private fun ZhuijuUiState.withPageState(ranking: DiscoverRanking, networkHasMore: Boolean): ZhuijuUiState {
    val size = selectedSections[ranking]?.items?.size ?: 0
    if (isNetworkPagedRanking(ranking)) {
        return copy(rankingsWithMore = if (networkHasMore) rankingsWithMore + ranking else rankingsWithMore - ranking)
    }
    val visible = (rankingVisibleCounts[ranking] ?: DISCOVER_PAGE_SIZE).coerceAtMost(size)
    return copy(
        rankingVisibleCounts = rankingVisibleCounts + (ranking to visible),
        rankingsWithMore = if (visible < size) rankingsWithMore + ranking else rankingsWithMore - ranking,
    )
}

internal fun trackedShows(snapshot: LibrarySnapshot): List<MediaItem> = snapshot.entries.entries
    .asSequence()
    .filter { (_, entry) -> entry.tracked && !entry.dropped }
    .mapNotNull { (key, _) -> snapshot.items[key]?.takeIf { it.kind == MediaKind.SHOW } }
    .toList()

internal fun MediaItem.withRefreshedSchedule(refreshed: MediaItem): MediaItem = copy(
    seasons = refreshed.seasons,
    externalTvdbId = refreshed.externalTvdbId ?: externalTvdbId,
    sourceAirTime = refreshed.sourceAirTime,
    sourceTimeZone = refreshed.sourceTimeZone,
    timeSource = refreshed.timeSource,
    networkCountry = refreshed.networkCountry ?: networkCountry,
)

internal suspend fun <T, R> mapWithConcurrency(
    items: List<T>,
    concurrency: Int,
    transform: suspend (T) -> R,
): List<R> = coroutineScope {
    require(concurrency > 0)
    val semaphore = Semaphore(concurrency)
    items.map { item ->
        async { semaphore.withPermit { transform(item) } }
    }.awaitAll()
}

class ZhuijuViewModel(application: Application) : AndroidViewModel(application) {
    private val store = LibraryStore(application)
    private val calendarSync = SystemCalendarSync(application)
    private val calendarSyncMutex = Mutex()
    private val snapshotSaveMutex = Mutex()
    private val tmdb = TmdbRepository()
    private val listRankings = ListRankingRepository(application.filesDir, enrich = tmdb::enrichMissingPosters)
    private val doubanRankings by lazy { DoubanRankingRepository(application.filesDir, tmdb) }
    private val aniList = AniListRepository()
    private val animeMappings by lazy { AnimeTmdbMappingRepository(application.cacheDir) }
    private val tvdb = TvdbScheduleRepository(tmdb = tmdb)
    private val mutableState = MutableStateFlow(ZhuijuUiState())
    private val rankingLoadLock = Any()
    val state: StateFlow<ZhuijuUiState> = mutableState.asStateFlow()

    private var refreshJob: Job? = null
    private var searchJob: Job? = null
    private var rankingPosterJob: Job? = null
    private var detailJob: Job? = null
    private var calendarSyncJob: Job? = null
    private var animeLoadedDate: LocalDate? = null
    private var nextAnimePage: AniListCursor? = null
    private var nextTrendingPage: Int? = null
    private var libraryLoaded = false
    private var persistedLibrary = LibrarySnapshot()
    private val libraryReady = CompletableDeferred<Unit>()

    init {
        viewModelScope.launch {
            store.snapshots.collect { snapshot ->
                libraryLoaded = true
                persistedLibrary = snapshot
                libraryReady.complete(Unit)
                mutableState.update { it.copy(library = snapshot) }
                scheduleCalendarSync(snapshot)
            }
        }
        viewModelScope.launch {
            store.lastRefreshAt.collect { value ->
                mutableState.update { it.copy(lastRefreshAt = value) }
            }
        }
        viewModelScope.launch {
            var syncedMonth = YearMonth.now()
            while (isActive) {
                delay(CALENDAR_MONTH_CHECK_INTERVAL_MILLIS)
                val currentMonth = YearMonth.now()
                if (currentMonth != syncedMonth) {
                    syncedMonth = currentMonth
                    syncSystemCalendar()
                }
            }
        }
        refresh()
    }

    fun syncSystemCalendar() {
        scheduleCalendarSync(mutableState.value.library)
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        mutableState.update { it.copy(refreshing = true) }
        refreshJob = viewModelScope.launch {
            try {
                libraryReady.await()
                val refreshResults = mapWithConcurrency(
                    trackedShows(mutableState.value.library),
                    MAX_CONCURRENT_SCHEDULE_REFRESHES,
                ) { item ->
                    item to runCatchingCancellable { tvdb.enrich(tmdb.detail(item), item) }
                }
                val updates = refreshResults.mapNotNull { (item, result) ->
                    result.getOrNull()?.let { refreshed -> item.key to item.withRefreshedSchedule(refreshed) }
                }.toMap()
                val failed = refreshResults.any { (_, result) -> result.isFailure }

                val current = mutableState.value.library
                val stillTracked = trackedShows(current).mapTo(mutableSetOf()) { it.key }
                val currentUpdates = updates.filterKeys { it in stillTracked }
                if (currentUpdates.isNotEmpty()) saveSnapshot(current.copy(items = current.items + currentUpdates))
                if (failed) showMessage("部分订阅剧集更新失败，已保留现有信息")

                val refreshedAt = Instant.now().toString()
                try {
                    store.saveLastRefreshAt(refreshedAt)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    Unit
                }
                mutableState.update { it.copy(lastRefreshAt = refreshedAt) }
            } finally {
                mutableState.update { it.copy(refreshing = false) }
            }
        }
    }

    fun search(query: String) {
        mutableState.update { it.withSearchQuery(query) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(320)
            if (query.isBlank()) {
                mutableState.update { it.copy(searchResults = emptyList(), loadingSearch = false) }
                return@launch
            }
            mutableState.update { it.copy(loadingSearch = true, error = null) }
            runCatchingCancellable { tmdb.search(query) }
                .onSuccess { items -> mutableState.update { it.copy(searchResults = items, error = null) } }
                .onFailure { error -> mutableState.update { it.copy(error = error.message ?: "搜索失败，请稍后重试") } }
            mutableState.update { it.copy(loadingSearch = false) }
        }
    }

    fun selectRanking(ranking: DiscoverRanking) {
        mutableState.update { it.copy(selectedRanking = ranking) }
        loadRanking(ranking)
    }

    fun selectRankingSection(section: RankingSection) {
        rankingPosterJob?.cancel()
        mutableState.update { state ->
            val ranking = state.selectedRanking
            if (section !in state.rankingSections[ranking].orEmpty()) state
            else {
                val visible = section.items.size.takeUnless { isNetworkPagedRanking(ranking) }
                    ?.coerceAtMost(DISCOVER_PAGE_SIZE)
                state.copy(
                    selectedSections = state.selectedSections + (ranking to section),
                    rankingVisibleCounts = if (visible == null) state.rankingVisibleCounts
                    else state.rankingVisibleCounts + (ranking to visible),
                    rankingsWithMore = if (visible != null && visible < section.items.size) {
                        state.rankingsWithMore + ranking
                    } else if (visible != null) {
                        state.rankingsWithMore - ranking
                    } else state.rankingsWithMore,
                )
            }
        }
    }

    fun loadSelectedPosters(ranking: DiscoverRanking, visibleKeys: Set<String>) {
        val current = mutableState.value
        val source = ranking.listSource ?: return
        val section = current.selectedSections[ranking] ?: return
        if (current.selectedRanking != ranking || current.query.isNotBlank() || ranking in current.loadingRankings) return
        if (section.items.none { it.key in visibleKeys && it.posterUrl.isNullOrBlank() }) return
        rankingPosterJob?.cancel()
        rankingPosterJob = viewModelScope.launch {
            val sections = listRankings.enrichSection(source, section, visibleKeys) ?: return@launch
            mutableState.update { it.withRankingSections(ranking, sections) }
        }
    }

    fun refreshDiscover() {
        val current = mutableState.value
        if (current.query.isNotBlank()) search(current.query)
        else loadRanking(current.selectedRanking, forceRefresh = true)
    }

    private suspend fun fetchRanking(ranking: DiscoverRanking, forceRefresh: Boolean): RankingResult {
        ranking.listSource?.let { return listRankings.load(it, forceRefresh) }
        return listRankings.loadCached(ranking.cacheKey, forceRefresh) {
            if (ranking == DiscoverRanking.UPCOMING_MOVIES) {
                val movies = doubanRankings.load(ranking.cacheKey, MediaKind.MOVIE, forceRefresh)
                RankingResult(listOf(RankingSection(movies.items)), complete = movies.complete)
            } else {
                tmdb.trendingPage()
            }
        }
    }

    private fun loadRanking(ranking: DiscoverRanking, forceRefresh: Boolean = false) {
        rankingPosterJob?.cancel()
        if (ranking == DiscoverRanking.UPCOMING_ANIME) {
            loadUpcomingAnime(forceRefresh = forceRefresh)
            return
        }
        synchronized(rankingLoadLock) {
            val current = mutableState.value
            if (ranking in current.loadingRankings || ranking in current.loadingRankingPages) return
            if (ranking == DiscoverRanking.TRENDING && !forceRefresh && ranking in current.rankingSections) return
            mutableState.update {
                it.copy(
                    loadingRankings = it.loadingRankings + ranking,
                    rankingErrors = it.rankingErrors - ranking,
                )
            }
        }
        viewModelScope.launch {
            try {
                // Show even expired data while the selected feed tries its mirrors.
                val cached = listRankings.cachedRankingList(ranking.cacheKey)
                if (cached != null) {
                    if (ranking !in mutableState.value.rankingSections || (!cached.stale && !forceRefresh)) {
                        applyRankingResult(ranking, cached.copy(stale = false))
                    }
                    if (!cached.stale && !forceRefresh) return@launch
                }
                val result = runCatchingCancellable { fetchRanking(ranking, forceRefresh) }
                result.onSuccess {
                    applyRankingResult(ranking, it)
                }.onFailure { error ->
                    mutableState.update {
                        it.copy(rankingErrors = it.rankingErrors + (ranking to (error.message ?: "榜单暂时无法加载")))
                    }
                }
            } finally {
                mutableState.update { it.copy(loadingRankings = it.loadingRankings - ranking) }
            }
        }
    }

    private fun applyRankingResult(ranking: DiscoverRanking, result: RankingResult) {
        if (ranking == DiscoverRanking.TRENDING) {
            if (result.stale && ranking in mutableState.value.rankingSections) {
                mutableState.update { it.withRankingResult(ranking, result.copy(sections = emptyList())) }
                return
            }
            nextTrendingPage = result.nextPage
        }
        mutableState.update { state ->
            state.withRankingResult(ranking, result)
                .withPageState(ranking, result.nextPage != null)
                .copy(rankingPageErrors = state.rankingPageErrors - ranking)
        }
    }

    fun loadMoreRanking() {
        val current = mutableState.value
        val ranking = current.selectedRanking
        if (current.query.isNotBlank() || ranking in current.loadingRankings ||
            ranking in current.loadingRankingPages || ranking !in current.rankingsWithMore
        ) return

        if (!isNetworkPagedRanking(ranking)) {
            val currentCount = current.rankingVisibleCounts[ranking] ?: DISCOVER_PAGE_SIZE
            val total = current.selectedSections[ranking]?.items?.size ?: return
            val nextCount = (currentCount + DISCOVER_PAGE_SIZE).coerceAtMost(total)
            mutableState.update {
                it.copy(
                    rankingVisibleCounts = it.rankingVisibleCounts + (ranking to nextCount),
                    rankingsWithMore = if (nextCount < total) it.rankingsWithMore + ranking else it.rankingsWithMore - ranking,
                )
            }
            return
        }

        val fetch: suspend () -> Pair<List<MediaItem>, Boolean> = when (ranking) {
            DiscoverRanking.UPCOMING_ANIME -> {
                val cursor = nextAnimePage ?: return
                suspend {
                    val page = aniList.load(cursor)
                    nextAnimePage = page.next
                    prioritizeMappedAnime(mapAnimeItems(page.items)) to (page.next != null)
                }
            }
            DiscoverRanking.TRENDING -> {
                val cursor = nextTrendingPage ?: return
                suspend {
                    val page = tmdb.trendingPage(cursor)
                    nextTrendingPage = page.nextPage
                    page.sections.single().items to (page.nextPage != null)
                }
            }
            else -> return
        }
        mutableState.update {
            it.copy(loadingRankingPages = it.loadingRankingPages + ranking, rankingPageErrors = it.rankingPageErrors - ranking)
        }
        viewModelScope.launch {
            try {
                runCatchingCancellable(fetch).onSuccess { (items, hasMore) ->
                    mutableState.update { state ->
                        val previous = state.selectedSections[ranking]?.items.orEmpty()
                        val merged = (previous + items).distinctBy { it.key }
                        val ordered = if (ranking == DiscoverRanking.UPCOMING_ANIME) prioritizeMappedAnime(merged) else merged
                        state.withRankingSections(ranking, listOf(RankingSection(ordered)))
                            .withPageState(ranking, hasMore)
                    }
                }.onFailure { error ->
                    mutableState.update {
                        val message = (error as? IOException)?.message ?: "下一页暂时无法加载，请重试。"
                        it.copy(rankingPageErrors = it.rankingPageErrors + (ranking to message))
                    }
                }
            } finally {
                mutableState.update { it.copy(loadingRankingPages = it.loadingRankingPages - ranking) }
            }
        }
    }

    private fun loadUpcomingAnime(forceRefresh: Boolean = false) {
        val ranking = DiscoverRanking.UPCOMING_ANIME
        val current = mutableState.value
        if (ranking in current.loadingRankings || ranking in current.loadingRankingPages) return
        val today = LocalDate.now()
        if (!forceRefresh && animeLoadedDate == today) return
        val start = AniListCursor.startingIn(YearMonth.from(today))
        mutableState.update {
            it.copy(loadingRankings = it.loadingRankings + ranking, rankingErrors = it.rankingErrors - ranking)
        }
        viewModelScope.launch {
            try {
                runCatchingCancellable { aniList.load(start) }
                    .onSuccess { page ->
                        animeLoadedDate = today
                        nextAnimePage = page.next
                        mutableState.update { state ->
                            val items = prioritizeMappedAnime(mapAnimeItems(page.items).distinctBy { it.key })
                            state.withRankingResult(ranking, RankingResult(listOf(RankingSection(items))))
                                .withPageState(ranking, page.next != null)
                                .copy(rankingPageErrors = state.rankingPageErrors - ranking)
                        }
                    }
                    .onFailure { error ->
                        val message = (error as? IOException)?.message ?: "AniList 暂时无法加载，请重试。"
                        mutableState.update {
                            it.copy(rankingErrors = it.rankingErrors + (ranking to message))
                        }
                    }
            } finally {
                mutableState.update { it.copy(loadingRankings = it.loadingRankings - ranking) }
            }
        }
    }

    private suspend fun mapAnimeItems(items: List<MediaItem>): List<MediaItem> =
        runCatchingCancellable { animeMappings.resolveAll(items) }.getOrDefault(items)

    fun openDetail(item: MediaItem) {
        detailJob?.cancel()
        val cached = mutableState.value.library.items[item.key] ?: item
        mutableState.update { it.copy(selectedItem = cached, loadingDetail = true, detailError = null) }
        detailJob = viewModelScope.launch {
            val tmdbItem = if (item.key.startsWith(ANILIST_MEDIA_PREFIX)) {
                val mapping = runCatchingCancellable { animeMappings.resolve(item) }
                val matched = mapping.getOrNull()
                if (matched == null) {
                    mutableState.update {
                        it.copy(
                            loadingDetail = false,
                            detailError = mapping.exceptionOrNull()?.let { "TMDB 映射暂时无法加载，请稍后重试。" },
                        )
                    }
                    return@launch
                }
                matched
            } else {
                item
            }
            val old = mutableState.value.library.items[tmdbItem.key]
            val initialItem = old ?: tmdbItem
            mutableState.update { it.copy(selectedItem = initialItem) }
            runCatchingCancellable { tmdb.detail(tmdbItem) }
                .onSuccess { detail ->
                    val enriched = tvdb.enrich(detail, old)
                    saveItem(enriched)
                    mutableState.update { current ->
                        current.copy(selectedItem = enriched, loadingDetail = false, detailError = null)
                    }
                    val entry = mutableState.value.library.entries[tmdbItem.key]
                    val grouped = enriched.seasons.any { season -> season.episodes.any { it.absoluteNumber != null } }
                    val wasGrouped = old?.seasons?.any { season -> season.episodes.any { it.absoluteNumber != null } } == true
                    if (old != null && grouped == wasGrouped && enriched.seasons.size > old.seasons.size) {
                        val newSeason = enriched.seasons.drop(old.seasons.size)
                        val scheduled = newSeason.any { season -> season.episodes.any { it.airDate != null } }
                        when {
                            scheduled && entry?.notifyNewSeason == true ->
                                showMessage("${enriched.title} 有新一季更新")
                            !scheduled && entry?.notifyUnscheduled == true -> showMessage("${enriched.title} 新一季暂未公布档期")
                        }
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(selectedItem = initialItem, loadingDetail = false, detailError = error.message ?: "详情加载失败")
                    }
                }
        }
    }

    fun closeDetail() {
        detailJob?.cancel()
        mutableState.update { it.copy(selectedItem = null, loadingDetail = false, detailError = null) }
    }

    fun toggleSubscription(item: MediaItem) {
        val snapshot = mutableState.value.library
        val existing = snapshot.entries[item.key] ?: Entry()
        if (existing.tracked && !existing.dropped) {
            saveSnapshot(
                snapshot.copy(
                    entries = snapshot.entries + (item.key to existing.copy(tracked = false, remind = false)),
                ),
            ) { showMessage("已取消订阅，观看记录仍会保留") }
            return
        }
        val storedItem = snapshot.items[item.key] ?: item
        when (val result = subscribe(snapshot, storedItem, limit = FREE_TRACK_LIMIT)) {
            is SubscribeResult.Added -> {
                saveSnapshot(result.snapshot) { showMessage("已加入订阅列表") }
            }
            SubscribeResult.AtLimit -> showMessage("已达订阅上限（$FREE_TRACK_LIMIT 部）")
            SubscribeResult.AlreadyTracking -> Unit
        }
    }

    fun saveCustomSchedule(item: MediaItem, schedule: CustomSchedule) {
        val snapshot = mutableState.value.library
        val previous = snapshot.entries[item.key] ?: Entry()
        val storedItem = snapshot.items[item.key] ?: item
        val staged = snapshot.copy(
            items = snapshot.items + (item.key to storedItem),
            entries = snapshot.entries + (item.key to previous.copy(customSchedule = schedule)),
        )
        when (val result = subscribe(staged, storedItem, limit = FREE_TRACK_LIMIT)) {
            is SubscribeResult.Added -> saveSnapshot(result.snapshot)
            SubscribeResult.AlreadyTracking -> saveSnapshot(staged)
            SubscribeResult.AtLimit -> showMessage("已达订阅上限（$FREE_TRACK_LIMIT 部）")
        }
    }

    fun toggleReminder(item: MediaItem) = updateEntry(item) { it.copy(remind = !it.remind) }

    fun setNewSeasonAlert(item: MediaItem, enabled: Boolean) = updateEntry(item) { it.copy(notifyNewSeason = enabled) }

    fun setUnscheduledAlert(item: MediaItem, enabled: Boolean) = updateEntry(item) { it.copy(notifyUnscheduled = enabled) }

    fun drop(item: MediaItem) {
        val snapshot = mutableState.value.library.copy(items = mutableState.value.library.items + (item.key to item))
        saveSnapshot(markDropped(snapshot, item.key)) { showMessage("已弃剧，观看记录已保留") }
    }

    fun restore(item: MediaItem) {
        val library = mutableState.value.library
        if (library.entries[item.key]?.dropped == true && activeTrackingCount(library) >= FREE_TRACK_LIMIT) {
            showMessage("已达订阅上限（$FREE_TRACK_LIMIT 部）")
            return
        }
        val snapshot = library.copy(items = library.items + (item.key to item))
        saveSnapshot(restoreDropped(snapshot, item.key, FREE_TRACK_LIMIT))
    }

    fun setEpisodeWatched(item: MediaItem, season: Int, episode: Int, watched: Boolean) {
        val snapshot = mutableState.value.library.copy(items = mutableState.value.library.items + (item.key to item))
        saveSnapshot(setWatched(snapshot, item.key, season, episode, watched))
    }

    fun setMovieWatched(item: MediaItem, watched: Boolean) {
        val snapshot = mutableState.value.library.copy(items = mutableState.value.library.items + (item.key to item))
        val current = snapshot.progress[item.key] ?: app.zhuiju.nativeapp.domain.ShowProgress()
        val updated = current.copy(movieWatchedAt = if (watched) Instant.now().toString() else null)
        saveSnapshot(snapshot.copy(progress = snapshot.progress + (item.key to updated)))
    }

    fun showMessage(message: String) {
        mutableState.update { it.copy(message = message) }
    }

    fun clearMessage() {
        mutableState.update { it.copy(message = null) }
    }

    private fun updateEntry(item: MediaItem, transform: (Entry) -> Entry) {
        val snapshot = mutableState.value.library
        val previous = snapshot.entries[item.key] ?: Entry()
        saveSnapshot(
            snapshot.copy(
                items = snapshot.items + (item.key to item),
                entries = snapshot.entries + (item.key to transform(previous)),
            ),
        )
    }

    private fun saveItem(item: MediaItem) {
        val snapshot = mutableState.value.library
        saveSnapshot(snapshot.withRefreshedItem(item))
    }

    private fun saveSnapshot(snapshot: LibrarySnapshot, onSaved: () -> Unit = {}) {
        mutableState.update { it.copy(library = snapshot) }
        viewModelScope.launch {
            snapshotSaveMutex.withLock {
                try {
                    store.save(snapshot)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    mutableState.update { current ->
                        if (current.library == snapshot) current.copy(library = persistedLibrary) else current
                    }
                    showMessage("保存失败，本次更改未保存，请重试")
                    return@withLock
                }
                persistedLibrary = snapshot
                scheduleCalendarSync(snapshot)
                onSaved()
            }
        }
    }

    private fun scheduleCalendarSync(snapshot: LibrarySnapshot) {
        if (!libraryLoaded || !hasCalendarPermissions(getApplication())) return
        calendarSyncJob?.cancel()
        calendarSyncJob = viewModelScope.launch {
            delay(CALENDAR_SYNC_DEBOUNCE_MILLIS)
            try {
                calendarSyncMutex.withLock {
                    withContext(Dispatchers.IO) { calendarSync.sync(snapshot, YearMonth.now()) }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                showMessage(calendarSyncError(error))
            }
        }
    }

    companion object {
        const val FREE_TRACK_LIMIT = 20
        private const val MAX_CONCURRENT_SCHEDULE_REFRESHES = 6
        private const val CALENDAR_SYNC_DEBOUNCE_MILLIS = 250L
        private const val CALENDAR_MONTH_CHECK_INTERVAL_MILLIS = 60_000L
    }
}

internal fun calendarSyncError(error: Throwable): String = when (error) {
    is SecurityException -> "无法访问系统日历，请检查日历权限"
    else -> "系统日历同步失败，请稍后重试"
}
