package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The small set of List feeds exposed in the Discover screen. */
enum class ListRankingSource(
    val cacheKey: String,
    val files: List<ListDataFile>,
    val limit: Int = 20,
) {
    UPCOMING("upcoming", listOf(ListDataFile.DOUBAN_UPCOMING)),
    HOT_SHOWS("hot-shows", listOf(ListDataFile.GUDUO_HOT, ListDataFile.DOUBAN_HOT)),
    HOT_ANIME("hot-anime", listOf(ListDataFile.BANGUMI_HOT)),
}

enum class ListDataFile(val path: String) {
    GUDUO_HOT("guduo-hot.json"),
    DOUBAN_HOT("douban-hot.json"),
    DOUBAN_UPCOMING("douban-upcoming.json"),
    BANGUMI_HOT("bangumi-hot.json"),
}

/**
 * Reads the pre-matched TMDB entries published by MakkaPakka518/List.
 *
 * The feed is deliberately fetched from several independent public endpoints.
 * A successful response from any endpoint is enough, and a previously saved
 * response remains available when all endpoints are temporarily unreachable.
 */
class ListRankingRepository(
    private val filesDir: File,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val cacheFile = File(filesDir, "list-ranking-cache.json")
    private val cacheLock = Any()
    private val cache = readCache()

    internal suspend fun load(source: ListRankingSource, forceRefresh: Boolean = false): DoubanRankingResult =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) cachedRankingList(source)?.let {
                return@withContext DoubanRankingResult(it, complete = true)
            }

            val items = source.files
                .mapNotNull { file ->
                    try {
                        readItems(file)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                        null
                    }
                }
                .flatten()
                .distinctBy { it.key }
                .take(source.limit)

            if (items.isNotEmpty()) {
                saveRankingList(source, items)
                return@withContext DoubanRankingResult(items, complete = true)
            }

            cachedRankingList(source, allowExpired = true)?.let {
                return@withContext DoubanRankingResult(it, complete = true)
            }
            throw IOException("List 榜单暂时无法加载")
        }

    internal suspend fun cachedRankingList(source: ListRankingSource): List<MediaItem>? =
        withContext(Dispatchers.IO) { cachedRankingList(source, allowExpired = false) }

    private fun cachedRankingList(source: ListRankingSource, allowExpired: Boolean): List<MediaItem>? =
        synchronized(cacheLock) {
            val entry = cache[source.cacheKey] ?: return@synchronized null
            if (allowExpired || nowMillis() - entry.savedAt < CACHE_TTL_MILLIS) entry.items else null
        }

    private fun readItems(file: ListDataFile): List<MediaItem> {
        var lastFailure: Exception? = null
        for (endpoint in DATA_ENDPOINTS) {
            try {
                val body = readUrl("$endpoint${file.path}")
                return parseItems(file, JSONObject(body))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        throw lastFailure ?: IOException("List 数据源不可用")
    }

    private fun readUrl(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 16_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IOException("List 请求失败 ($status)")
            if (body.isBlank()) throw IOException("List 返回空数据")
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun parseItems(file: ListDataFile, root: JSONObject): List<MediaItem> {
        val rows = when (file) {
            ListDataFile.GUDUO_HOT -> root.optJSONObject("categories")?.optJSONArray("剧集")
            ListDataFile.DOUBAN_HOT -> root.optJSONArray("tv")
            ListDataFile.DOUBAN_UPCOMING -> root.optJSONArray("items")
            ListDataFile.BANGUMI_HOT -> root.optJSONArray("hot_anime")
        } ?: throw IOException("List 返回了无法识别的榜单格式")

        return rows.jsonObjects().mapNotNull { it.toMediaItem() }
    }

    private fun JSONObject.toMediaItem(): MediaItem? {
        val id = firstInt("tmdbId", "id") ?: return null
        if (id <= 0) return null
        val kind = when (optString("mediaType").lowercase(Locale.ROOT)) {
            "movie", "film" -> MediaKind.MOVIE
            "tv", "series", "show" -> MediaKind.SHOW
            else -> return null
        }
        val title = firstText("title", "displayTitle") ?: return null
        return MediaItem(
            key = tmdbMediaKey(id, kind),
            id = id,
            kind = kind,
            title = title,
            originalTitle = firstText("originalTitle", "original_title").orEmpty(),
            posterUrl = tmdbImageUrl(firstText("posterPath", "poster_path"), "w500"),
            backdropUrl = tmdbImageUrl(firstText("backdropPath", "backdrop_path"), "w1280"),
            summary = firstText("description", "overview").orEmpty(),
            status = firstText("episodeText", "status").orEmpty(),
            firstAirDate = firstText("releaseDate", "firstAirDate", "first_air_date"),
            rating = firstDouble("rating"),
            genres = firstText("genreTitle", "genres")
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

    private fun readCache(): MutableMap<String, RankingListCacheEntry> = runCatching {
        if (!cacheFile.isFile) return@runCatching mutableMapOf<String, RankingListCacheEntry>()
        val collections = JSONObject(cacheFile.readText()).optJSONObject("collections")
            ?: return@runCatching mutableMapOf<String, RankingListCacheEntry>()
        val itemListType = object : TypeToken<List<MediaItem>>() {}.type
        buildMap<String, RankingListCacheEntry> {
            val keys = collections.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = collections.optJSONObject(key) ?: continue
                val savedAt = raw.optLong("savedAt", 0L)
                val items = GSON.fromJson<List<MediaItem>>(raw.optString("items"), itemListType) ?: continue
                if (savedAt > 0L && items.isNotEmpty()) put(key, RankingListCacheEntry(savedAt, items))
            }
        }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun saveRankingList(source: ListRankingSource, items: List<MediaItem>) {
        synchronized(cacheLock) {
            cache[source.cacheKey] = RankingListCacheEntry(nowMillis(), items)
            runCatching {
                cacheFile.parentFile?.mkdirs()
                val collections = JSONObject()
                cache.forEach { (key, entry) ->
                    collections.put(
                        key,
                        JSONObject()
                            .put("savedAt", entry.savedAt)
                            .put("items", GSON.toJson(entry.items)),
                    )
                }
                val temporary = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                temporary.writeText(JSONObject().put("collections", collections).toString())
                if (!temporary.renameTo(cacheFile)) {
                    cacheFile.writeText(temporary.readText())
                    temporary.delete()
                }
            }
        }
    }

    private data class RankingListCacheEntry(val savedAt: Long, val items: List<MediaItem>)

    private companion object {
        const val CACHE_TTL_MILLIS = 6L * 60 * 60 * 1_000
        const val USER_AGENT = "ZhuijuCalendar/0.1 (List ranking reader)"
        val GSON = Gson()
        val DATA_ENDPOINTS = listOf(
            "https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
            "https://cdn.jsdelivr.net/gh/MakkaPakka518/List@main/data/",
            "https://fastly.jsdelivr.net/gh/MakkaPakka518/List@main/data/",
            "https://ghproxy.net/https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
            "https://gh-proxy.com/https://raw.githubusercontent.com/MakkaPakka518/List/main/data/",
        )
    }
}

private fun JSONArray?.jsonObjects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
