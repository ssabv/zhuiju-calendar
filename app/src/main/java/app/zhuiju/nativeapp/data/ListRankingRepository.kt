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
    GUDUO_HOT("guduo-hot.json"),
    DOUBAN_HOT("douban-hot.json"),
    MGTV_HOT("mgtv-hot.json"),
    THEATER("theater-data.json"),
    QQ_TEASER("qq-teaser.json"),
    BANGUMI_HOT("bangumi-hot.json", "hot-anime"),
    ANIGAMER_HOT("anigamer-hot.json"),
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
)

/**
 * Reads the pre-matched TMDB entries published by MakkaPakka518/List.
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
        val sections = readItems(source, fetch)
        val enriched = enrich(sections.flatMap { it.items }).associateBy { it.key }
        RankingResult(sections.map { section ->
            section.copy(items = section.items.map { enriched[it.key] ?: it })
        })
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
        if (result.sections.none { it.items.isNotEmpty() }) {
            return@withContext cached?.copy(stale = true) ?: throw IOException("榜单暂无可用内容")
        }
        if (!result.complete) return@withContext cached?.copy(stale = true) ?: result
        saveRankingList(cacheKey, result.sections)
        result
    }

    internal suspend fun cachedRankingList(cacheKey: String): RankingResult? = withContext(Dispatchers.IO) {
        val entry = synchronized(cacheLock) {
            cache[cacheKey] ?: readCache(cacheKey)?.also { cache[cacheKey] = it }
        } ?: return@withContext null
        RankingResult(entry.sections, stale = nowMillis() - entry.savedAt !in 0L until CACHE_TTL_MILLIS)
    }

    // Race all mirrors in parallel and take the first usable response (fastest wins).
    private suspend fun readItems(source: ListRankingSource, fetch: suspend (String) -> String): List<RankingSection> =
        coroutineScope {
            val results = Channel<Result<List<RankingSection>>>(Channel.UNLIMITED)
            val jobs = DATA_ENDPOINTS.map { endpoint ->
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
                repeat(DATA_ENDPOINTS.size) {
                    val result = results.receive()
                    result.getOrNull()?.let { return@coroutineScope it }
                    lastFailure = result.exceptionOrNull()
                }
                throw IOException("List 榜单暂时无法加载，请下拉刷新重试。", lastFailure)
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
                .mapNotNull { it.toMediaItem() }
                .filter { source != ListRankingSource.DOUBAN_UPCOMING || it.kind == MediaKind.SHOW }
                .distinctBy { it.key }
                .take(20)
                .toList()
            if (items.isNotEmpty()) add(RankingSection(items, group, label))
        }

        fun charts(parent: JSONObject?, labels: Map<String, String>, group: String = "") {
            if (parent == null) return
            for ((key, label) in labels) section(parent.optJSONArray(key).jsonObjects(), label, group)
        }

        when (source) {
            ListRankingSource.GUDUO_HOT -> charts(
                root.optJSONObject("categories"),
                listOf("剧集", "综艺", "动漫", "电影").associateWith { it },
            )
            ListRankingSource.DOUBAN_HOT -> charts(
                root,
                mapOf(
                    "tv" to "热门剧集", "tv_domestic" to "国产剧", "tv_american" to "欧美剧",
                    "tv_japanese" to "日剧", "tv_korean" to "韩剧", "tv_animation" to "动漫",
                    "tv_documentary" to "纪录片", "show_domestic" to "国内综艺", "show_foreign" to "国外综艺",
                ),
            )
            ListRankingSource.MGTV_HOT -> charts(root, mapOf("tv" to "剧集", "show" to "综艺"))
            ListRankingSource.THEATER -> {
                for (name in root.keys()) {
                    charts(root.optJSONObject(name), mapOf("aired" to "已开播", "upcoming" to "即将开播"), name)
                }
            }
            ListRankingSource.QQ_TEASER -> charts(
                root.optJSONObject("channels"),
                mapOf("tv" to "剧集", "movie" to "电影", "variety" to "综艺", "anime" to "动漫"),
            )
            ListRankingSource.BANGUMI_HOT -> section(root.optJSONArray("hot_anime").jsonObjects())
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

    private fun readCache(key: String): RankingListCacheEntry? = runCatching {
        val file = cacheFile(key)
        if (file.isFile) {
            val entry = GSON.fromJson(file.readText(), RankingListCacheEntry::class.java)
            return@runCatching entry.takeIf {
                it.savedAt > 0 && it.sections.isNotEmpty() && it.sections.all { section -> section.items.isNotEmpty() }
            }
        }
        // The previous beta used one file. Only these two lists still have the same meaning.
        if (key != "upcoming" && key != "hot-anime") return@runCatching null
        val legacy = File(filesDir, "list-ranking-cache.json")
        if (!legacy.isFile) return@runCatching null
        val raw = JSONObject(legacy.readText()).optJSONObject("collections")?.optJSONObject(key)
            ?: return@runCatching null
        val itemListType = object : TypeToken<List<MediaItem>>() {}.type
        val items = GSON.fromJson<List<MediaItem>>(raw.optString("items"), itemListType)
        RankingListCacheEntry(raw.optLong("savedAt"), listOf(RankingSection(items)))
            .takeIf { it.savedAt > 0 && items.isNotEmpty() }
    }.getOrNull()

    private fun saveRankingList(key: String, sections: List<RankingSection>) {
        synchronized(cacheLock) {
            val entry = RankingListCacheEntry(nowMillis(), sections)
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
        }
    }

    private data class RankingListCacheEntry(val savedAt: Long, val sections: List<RankingSection>)

    private companion object {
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
    }
}

private fun JSONArray?.jsonObjects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
