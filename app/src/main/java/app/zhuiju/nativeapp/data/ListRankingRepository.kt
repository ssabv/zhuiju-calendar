package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/** One network request and cache entry per file. Its subcharts are selected locally. */
enum class ListRankingSource(
    val path: String,
    val cacheKey: String = path.removeSuffix(".json").replace('/', '-') + "-v2",
) {
    DOUBAN_HOT("douban-hot.json"),
    ANIGAMER_HOT("anigamer-hot.json"),
    ANILIST_UPCOMING("anilist-upcoming-safe.json", "anilist-upcoming-safe-v1"),
    FLIX_WORLD("flixpatrol/world.json"),
    FLIX_US("flixpatrol/united-states.json"),
    FLIX_TW("flixpatrol/taiwan.json"),
    FLIX_HK("flixpatrol/hong-kong.json"),
    FLIX_SG("flixpatrol/singapore.json"),
    FLIX_KR("flixpatrol/south-korea.json"),
    FLIX_JP("flixpatrol/japan.json"),
    DOUBAN_UPCOMING("douban-upcoming.json", "upcoming"),
}

data class RankingSection(
    val items: List<MediaItem>,
    val group: String = "",
    val label: String = "",
)

internal data class RankingResult(
    val sections: List<RankingSection>,
    val complete: Boolean = true,
    val stale: Boolean = false,
    val nextPage: Int? = null,
)

/**
 * Reads pre-matched TMDB entries from the ranking feeds.
 *
 * The feed is deliberately fetched from several independent public endpoints.
 * A successful response from any endpoint is enough, and a previously saved
 * response remains available when all endpoints are temporarily unreachable.
 */
class ListRankingRepository(
    private val filesDir: File,
    private val enrich: suspend (List<MediaItem>) -> List<MediaItem> = { it },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val cacheLock = Any()
    private val cache = mutableMapOf<String, RankingListCacheEntry>()

    internal suspend fun load(
        source: ListRankingSource,
        forceRefresh: Boolean = false,
        fetch: suspend (String) -> String = ::readUrl,
    ): RankingResult = loadCached(source.cacheKey, forceRefresh) {
        RankingResult(readItems(source, fetch))
    }

    // Publish the chart immediately. Only fetch metadata for the selected subchart, reusing
    // those posters wherever the same title appears without one in this feed.
    internal suspend fun enrichSection(
        source: ListRankingSource,
        section: RankingSection,
        visibleKeys: Set<String> = section.items.mapTo(mutableSetOf()) { it.key },
    ): List<RankingSection>? =
        withContext(Dispatchers.IO) {
            val key = source.cacheKey
            val entry = synchronized(cacheLock) { cache[key] } ?: return@withContext null
            if (section !in entry.sections) return@withContext null
            val missing = section.items
                .filter { it.key in visibleKeys && it.posterUrl.isNullOrBlank() }
                .distinctBy { it.key }
            if (missing.isEmpty()) return@withContext null
            val enriched = enrich(missing).associateBy { it.key }
            currentCoroutineContext().ensureActive()
            val sections = entry.sections.map { chart ->
                chart.copy(items = chart.items.map { item ->
                    val details = enriched[item.key]
                    when {
                        !item.posterUrl.isNullOrBlank() || details == null -> item
                        // TMDB lists the first broadcast of the whole series; AniList lists this season.
                        source == ListRankingSource.ANILIST_UPCOMING -> details.copy(
                            firstAirDate = item.firstAirDate,
                            seasonLabel = item.seasonLabel,
                            upcomingSeasonLabel = item.upcomingSeasonLabel,
                            rankingEntryKey = item.rankingEntryKey,
                        )
                        else -> details
                    }
                })
            }
            if (sections == entry.sections) return@withContext null
            // Keep the original timestamp and discard late results after a refresh.
            if (saveRankingList(key, entry.copy(sections = sections), expected = entry)) sections else null
        }

    // Use the same daily, stale-on-error policy for the two existing TMDB-backed rankings.
    internal suspend fun loadCached(
        cacheKey: String,
        forceRefresh: Boolean,
        fetch: suspend () -> RankingResult,
    ): RankingResult = withContext(Dispatchers.IO) {
        val cached = cachedRankingList(cacheKey)
        if (!forceRefresh && cached != null && !cached.stale) return@withContext cached

        val result = try {
            fetch()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return@withContext cached?.copy(stale = true) ?: throw error
        }
        currentCoroutineContext().ensureActive()
        val isAniList = cacheKey == ListRankingSource.ANILIST_UPCOMING.cacheKey
        if (result.sections.none { it.items.isNotEmpty() }) {
            cached?.let { return@withContext it.copy(stale = true) }
            if (isAniList && result.sections.isNotEmpty()) return@withContext result
            throw IOException("榜单暂无可用内容")
        }
        if (!result.complete) return@withContext cached?.copy(stale = true) ?: result
        // A refreshed source file often only contains the source title and TMDB id. Keep
        // metadata already filled from TMDB so a manual refresh does not trigger the same
        // poster/detail lookup again.
        val merged = result.copy(
            sections = reuseCachedMetadata(
                result.sections,
                cached?.sections.orEmpty(),
                keepFeedSchedule = cacheKey == ListRankingSource.ANILIST_UPCOMING.cacheKey,
            ),
        )
        val entry = RankingListCacheEntry(nowMillis(), merged.sections, merged.nextPage, full = true)
        saveRankingList(cacheKey, entry)
        RankingResult(entry.sections, complete = merged.complete, stale = merged.stale, nextPage = entry.nextPage)
    }

    internal suspend fun cachedRankingList(cacheKey: String): RankingResult? = withContext(Dispatchers.IO) {
        val entry = synchronized(cacheLock) {
            cache[cacheKey] ?: readCache(cacheKey)?.also { cache[cacheKey] = it }
        } ?: return@withContext null
        val missingScheduleKeys = cacheKey == ListRankingSource.ANILIST_UPCOMING.cacheKey &&
            entry.sections.any { section -> section.items.any { it.rankingEntryKey == null } }
        RankingResult(
            entry.sections,
            stale = !entry.full || missingScheduleKeys || nowMillis() - entry.savedAt !in 0L until CACHE_TTL_MILLIS,
            nextPage = entry.nextPage,
        )
    }

    // Race all mirrors in parallel and take the first usable response (fastest wins).
    private suspend fun readItems(source: ListRankingSource, fetch: suspend (String) -> String): List<RankingSection> =
        coroutineScope {
            val results = Channel<Result<List<RankingSection>>>(Channel.UNLIMITED)
            val endpoints = if (source == ListRankingSource.ANILIST_UPCOMING) ANILIST_ENDPOINTS else DATA_ENDPOINTS
            val jobs = endpoints.map { endpoint ->
                launch(Dispatchers.IO) {
                    val result = try {
                        val sections = parseItems(source, JSONObject(fetch("$endpoint${source.path}")))
                        if (sections.isEmpty()) throw IOException("榜单没有可识别的 TMDB 条目")
                        Result.success(sections)
                    } catch (cancellation: CancellationException) {
                        // A cancelled child alone won't wake a parent waiting for its result.
                        results.close(cancellation)
                        throw cancellation
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    results.trySend(result)
                }
            }
            try {
                var lastFailure: Throwable? = null
                var emptyResponse: List<RankingSection>? = null
                repeat(endpoints.size) {
                    val result = results.receive()
                    val sections = result.getOrNull()
                    if (sections == null) {
                        lastFailure = result.exceptionOrNull()
                    } else if (sections.any { it.items.isNotEmpty() }) {
                        return@coroutineScope sections
                    } else {
                        emptyResponse = sections
                    }
                }
                emptyResponse ?: throw IOException("List 榜单暂时无法加载，请下拉刷新重试。", lastFailure)
            } finally {
                jobs.forEach { it.cancel() }
            }
        }

    private suspend fun readUrl(url: String): String = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.use {
                        if (!it.isSuccessful) throw IOException("List 请求失败 (${it.code})")
                        it.body?.string().orEmpty()
                    }
                    continuation.resume(body)
                } catch (error: IOException) {
                    continuation.resumeWithException(error)
                }
            }
        })
    }

    private fun parseItems(source: ListRankingSource, root: JSONObject): List<RankingSection> = buildList {
        fun section(rows: List<JSONObject>, label: String = "", group: String = "") {
            val items = rows.asSequence()
                .mapNotNull { row ->
                    val item = row.toMediaItem() ?: return@mapNotNull null
                    if (source == ListRankingSource.ANILIST_UPCOMING) {
                        val seasonSource = listOfNotNull(
                            row.firstText("title", "sourceTitle"),
                            row.firstText("description", "subtitle", "overview"),
                        ).joinToString(" ")
                        val scheduled = item.copy(
                            seasonLabel = seasonSource.takeIf(String::isNotBlank)?.let(::chineseSeasonLabel),
                            upcomingSeasonLabel = upcomingSeasonLabel(row),
                        )
                        val entryKey = row.firstInt("anilistId")?.takeIf { it > 0 }?.let { "anilist:$it" }
                            ?: listOf(
                                "upcoming", item.key, scheduled.firstAirDate.orEmpty(),
                                scheduled.upcomingSeasonLabel.orEmpty(), scheduled.seasonLabel.orEmpty(),
                                row.firstText("title", "sourceTitle").orEmpty(),
                            ).joinToString(":")
                        scheduled.copy(rankingEntryKey = entryKey)
                    } else {
                        item
                    }
                }
                .filter { source != ListRankingSource.DOUBAN_UPCOMING || it.kind == MediaKind.SHOW }
                .distinctBy { it.rankingEntryKey ?: it.key }
                .toList()
            if (items.isNotEmpty()) add(RankingSection(items, group, label))
        }

        when (source) {
            ListRankingSource.DOUBAN_HOT -> {
                val labels = mapOf(
                    "tv" to "热门剧集", "tv_domestic" to "国产剧", "tv_american" to "欧美剧",
                    "tv_japanese" to "日剧", "tv_korean" to "韩剧", "tv_animation" to "动漫",
                    "tv_documentary" to "纪录片", "show_domestic" to "国内综艺", "show_foreign" to "国外综艺",
                )
                for ((key, label) in labels) section(root.optJSONArray(key).jsonObjects(), label)
            }
            ListRankingSource.ANIGAMER_HOT -> {
                val lists = root.optJSONObject("lists")
                section(lists?.optJSONObject("monthly").pages(), "月人气", "人气榜")
                section(lists?.optJSONObject("yearly").pages(), "年份榜", "人气榜")
                val filters = root.optJSONObject("filters")?.optJSONObject("monthly")
                for ((key, group) in mapOf("tags" to "题材", "categories" to "类型", "targets" to "观众")) {
                    val choices = filters?.optJSONObject(key) ?: continue
                    for (name in choices.keys()) section(choices.optJSONObject(name).pages(), name, group)
                }
            }
            ListRankingSource.DOUBAN_UPCOMING -> section(root.optJSONArray("items").jsonObjects())
            ListRankingSource.ANILIST_UPCOMING -> {
                val rows = root.optJSONArray("items") ?: return@buildList
                if (rows.length() == 0) add(RankingSection(emptyList()))
                else section(rows.jsonObjects().filter { it.firstInt("tmdbId") != null })
            }
            else -> {
                val platforms = root.optJSONObject("platforms") ?: return@buildList
                for (slug in platforms.keys().asSequence().sortedBy { it != "netflix" }) {
                    val platform = platforms.optJSONObject(slug) ?: continue
                    val group = platform.firstText("name") ?: slug
                    val rankings = platform.optJSONObject("charts") ?: continue
                    for (key in rankings.keys().asSequence().sortedBy { it != "movies" }) {
                        val rows = rankings.optJSONArray(key).jsonObjects().sortedBy { it.optInt("rank", Int.MAX_VALUE) }
                        section(rows, FLIX_CHART_NAMES[key] ?: key, group)
                    }
                }
            }
        }
    }

    // AniGamer stores pages as object properties ("1", "2", ...), not an ordered array.
    private fun JSONObject?.pages(): List<JSONObject> = if (this == null) emptyList() else
        keys().asSequence().mapNotNull { it.toIntOrNull() }.sorted()
            .flatMap { optJSONArray(it.toString()).jsonObjects() }.toList()

    private fun JSONObject.toMediaItem(): MediaItem? {
        val id = firstInt("tmdbId", "id") ?: return null
        if (id <= 0) return null
        val kind = when (optString("mediaType").lowercase(Locale.ROOT)) {
            "movie", "film" -> MediaKind.MOVIE
            "tv", "series", "show" -> MediaKind.SHOW
            else -> return null
        }
        val title = firstText("tmdbTitle", "displayTitle", "title", "sourceTitle") ?: return null
        return MediaItem(
            key = tmdbMediaKey(id, kind),
            id = id,
            kind = kind,
            title = title,
            originalTitle = firstText("originalTitle", "original_title").orEmpty(),
            posterUrl = tmdbImageUrl(firstText("posterPath", "poster_path"), "w500"),
            backdropUrl = tmdbImageUrl(firstText("backdropPath", "backdrop_path"), "w1280"),
            summary = firstText("description", "overview", "teaser").orEmpty(),
            status = firstText("episodeText", "status").orEmpty(),
            firstAirDate = firstText("releaseDate", "firstAirDate", "first_air_date", "year"),
            rating = firstDouble("rating"),
            genres = firstText("genreTitle", "genre", "genres")
                ?.split(Regex("\\s*[/,·]\\s*"))
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                .orEmpty(),
        )
    }

    private fun chineseSeasonLabel(sourceTitle: String): String? {
        val season = sourceTitle.extractSeasonNumber() ?: return null
        return "第" + chineseNumber(season) + "季"
    }

    private fun upcomingSeasonLabel(row: JSONObject): String? {
        val year = row.firstInt("seasonYear")?.takeIf { it in 1..9999 } ?: return null
        val season = row.firstText("season")?.lowercase(Locale.ROOT) ?: return null
        val label = when (season) {
            "spring" -> "春"
            "summer" -> "夏"
            "fall", "autumn" -> "秋"
            "winter" -> "冬"
            else -> return null
        }
        return "$year$label"
    }

    private fun String.extractSeasonNumber(): Int? {
        val match = SEASON_MARKER.find(this) ?: return null
        val arabic = match.groups[1]?.value ?: match.groups[2]?.value
        val ordinal = match.groups[3]?.value ?: match.groups[4]?.value
        return when {
            arabic != null -> arabic.toIntOrNull()
            ordinal != null -> englishSeasonNumber(ordinal)
            else -> match.groups[5]?.value?.let(::parseChineseNumber)
        }?.takeIf { it in 1..99 }
    }

    private fun englishSeasonNumber(value: String): Int? = mapOf(
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5,
        "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9, "tenth" to 10,
    )[value.lowercase(Locale.ROOT)]

    private fun parseChineseNumber(value: String): Int? {
        if (value.all { it.isDigit() }) return value.toIntOrNull()
        val digits = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5,
            '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        val ten = value.indexOf('十')
        if (ten < 0) return value.singleOrNull()?.let(digits::get)
        val tens = if (ten == 0) 1 else digits[value[ten - 1]] ?: return null
        val ones = value.drop(ten + 1).singleOrNull()?.let(digits::get) ?: 0
        return tens * 10 + ones
    }

    private fun chineseNumber(value: Int): String {
        val digits = "零一二三四五六七八九"
        return when {
            value < 10 -> digits[value].toString()
            value == 10 -> "十"
            value < 20 -> "十${digits[value % 10]}"
            value % 10 == 0 -> "${digits[value / 10]}十"
            else -> "${digits[value / 10]}十${digits[value % 10]}"
        }
    }

    private fun JSONObject.firstText(vararg names: String): String? = names
        .asSequence()
        .map { optString(it).trim() }
        .firstOrNull { it.isNotEmpty() && it != "null" }

    private fun JSONObject.firstInt(vararg names: String): Int? = names
        .asSequence()
        .mapNotNull { opt(it)?.toString()?.toIntOrNull() }
        .firstOrNull()

    private fun JSONObject.firstDouble(vararg names: String): Double? = names
        .asSequence()
        .mapNotNull { opt(it)?.toString()?.toDoubleOrNull() }
        .firstOrNull { it.isFinite() && it > 0.0 }

    private fun tmdbImageUrl(path: String?, size: String): String? = path?.let {
        when {
            it.startsWith("https://") || it.startsWith("http://") -> it
            it.startsWith("/") -> "https://image.tmdb.org/t/p/$size$it"
            else -> null
        }
    }

    // Read only the selected JSON's cache. Each file can be refreshed or recovered independently.
    private fun cacheFile(key: String) = File(filesDir, "list-ranking-cache/$key.json")

    private fun reuseCachedMetadata(
        sections: List<RankingSection>,
        cachedSections: List<RankingSection>,
        keepFeedSchedule: Boolean,
    ): List<RankingSection> {
        val cachedItems = cachedSections.asSequence()
            .flatMap { it.items.asSequence() }
            .toList()
            .let { items ->
                items.associateBy { it.rankingEntryKey ?: it.key } to
                    items.groupBy { it.key }.mapValues { (_, values) -> values.singleOrNull() }
            }
        return sections.map { section ->
            section.copy(items = section.items.map { item ->
                val cached = cachedItems.first[item.rankingEntryKey ?: item.key]
                    ?: cachedItems.second[item.key]
                    ?: return@map item
                val hasCachedDetails = !cached.posterUrl.isNullOrBlank()
                item.copy(
                    title = cached.title.takeIf { !keepFeedSchedule && hasCachedDetails && it.isNotBlank() } ?: item.title,
                    originalTitle = item.originalTitle.ifBlank { cached.originalTitle },
                    posterUrl = item.posterUrl ?: cached.posterUrl,
                    backdropUrl = item.backdropUrl ?: cached.backdropUrl,
                    summary = item.summary.ifBlank { cached.summary },
                    status = item.status.ifBlank { cached.status },
                    firstAirDate = if (keepFeedSchedule) item.firstAirDate else item.firstAirDate ?: cached.firstAirDate,
                    rating = item.rating ?: cached.rating,
                    genres = item.genres.ifEmpty { cached.genres },
                    seasonLabel = if (keepFeedSchedule) item.seasonLabel else item.seasonLabel ?: cached.seasonLabel,
                    upcomingSeasonLabel = if (keepFeedSchedule) item.upcomingSeasonLabel else item.upcomingSeasonLabel
                        ?: cached.upcomingSeasonLabel,
                )
            })
        }
    }

    private fun readCache(key: String): RankingListCacheEntry? = runCatching {
        val file = cacheFile(key)
        if (file.isFile) {
            val entry = GSON.fromJson(file.readText(), RankingListCacheEntry::class.java)
            return@runCatching entry.takeIf {
                it.savedAt > 0 && it.sections.isNotEmpty() &&
                    it.sections.all { section -> section.items.isNotEmpty() }
            }
        }
        // The previous beta used one file. Only the upcoming shows list still has the same meaning.
        if (key != "upcoming") return@runCatching null
        val legacy = File(filesDir, "list-ranking-cache.json")
        if (!legacy.isFile) return@runCatching null
        val raw = JSONObject(legacy.readText()).optJSONObject("collections")?.optJSONObject(key)
            ?: return@runCatching null
        val itemListType = object : TypeToken<List<MediaItem>>() {}.type
        val items = GSON.fromJson<List<MediaItem>>(raw.optString("items"), itemListType)
        RankingListCacheEntry(raw.optLong("savedAt"), listOf(RankingSection(items)))
            .takeIf { it.savedAt > 0 && items.isNotEmpty() }
    }.getOrNull()

    private fun saveRankingList(
        key: String,
        entry: RankingListCacheEntry,
        expected: RankingListCacheEntry? = null,
    ): Boolean {
        synchronized(cacheLock) {
            if (expected != null && cache[key] !== expected) return false
            cache[key] = entry
            runCatching {
                val cacheFile = cacheFile(key)
                cacheFile.parentFile?.mkdirs()
                val temporary = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                temporary.writeText(GSON.toJson(entry))
                if (!temporary.renameTo(cacheFile)) {
                    cacheFile.writeText(temporary.readText())
                    temporary.delete()
                }
            }
            return true
        }
    }

    private data class RankingListCacheEntry(
        val savedAt: Long,
        val sections: List<RankingSection>,
        val nextPage: Int? = null,
        val full: Boolean = false,
    )

    private companion object {
        val SEASON_MARKER = Regex(
            "(?:\\b(?:season|s)\\s*(\\d{1,2})\\b|\\b(\\d{1,2})(?:st|nd|rd|th)\\s+season\\b|\\b(first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)\\s+season\\b|\\bseason\\s+(first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)\\b|第\\s*([一二三四五六七八九十百零〇\\d]+)\\s*[季期])",
            RegexOption.IGNORE_CASE,
        )
        const val CACHE_TTL_MILLIS = 24L * 60 * 60 * 1_000
        const val USER_AGENT = "ZhuijuCalendar/0.1 (List ranking reader)"
        val http = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(16, TimeUnit.SECONDS)
            .build()
        val FLIX_CHART_NAMES = mapOf(
            "movies" to "电影", "tv" to "剧集", "overall" to "综合", "kids_movies" to "儿童电影",
            "kids_tv" to "儿童剧集", "amazon_channels" to "Amazon 频道",
        )
        val GSON = Gson()
        val DATA_ENDPOINTS = listOf(
            "https://gh.dpik.top/https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
            "https://gh-proxy.com/https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
            "https://hk.gh-proxy.com/https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
            "https://edgeone.gh-proxy.com/https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
        )
        val ANILIST_ENDPOINTS = listOf(
            "https://raw.githubusercontent.com/ssabv/zhuiju-anilist-rankings/main/data/",
            "https://gh-proxy.com/https://raw.githubusercontent.com/ssabv/zhuiju-anilist-rankings/main/data/",
            "https://hk.gh-proxy.com/https://raw.githubusercontent.com/ssabv/zhuiju-anilist-rankings/main/data/",
        )
    }
}

private fun JSONArray?.jsonObjects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
