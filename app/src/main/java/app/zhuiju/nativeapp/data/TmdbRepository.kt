package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.BuildConfig
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal fun resolveMediaKind(mediaType: String, fallbackKind: MediaKind?, hasMovieFields: Boolean): MediaKind? = when (mediaType) {
    "movie" -> MediaKind.MOVIE
    "tv" -> MediaKind.SHOW
    "" -> fallbackKind ?: if (hasMovieFields) MediaKind.MOVIE else MediaKind.SHOW
    else -> null
}

internal fun tmdbErrorMessage(status: Int, body: String?, apiMessage: String? = null): String {
    val text = body?.trim().orEmpty()
    return apiMessage?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        ?: text.takeIf(String::isNotBlank)
        ?: "TMDB 请求失败 ($status)"
}

private const val TMDB_DIRECT_BASE_URL = "https://api.tmdb.org/3"
private const val TMDB_API_KEY = "93513c7928441ee2a23b6ed943aa1023"
private val TMDB_V3_API_KEY_PATTERN = Regex("[0-9a-fA-F]{32}")
private val TMDB_READ_ACCESS_TOKEN_PATTERN = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")

internal class TmdbRateLimitException(message: String, val retryAfterMillis: Long?) : IOException(message)

open class TmdbRepository(
    private val baseUrl: String = BuildConfig.TMDB_BASE_URL,
    private val accessToken: String = BuildConfig.TMDB_ACCESS_TOKEN,
    private val directBaseUrl: String = TMDB_DIRECT_BASE_URL,
    private val directApiKey: String = BuildConfig.TMDB_DIRECT_API_KEY.ifBlank { TMDB_API_KEY },
) {
    suspend fun trending(): List<MediaItem> = trendingPage().sections.flatMap { it.items }

    internal suspend fun trendingPage(page: Int = 1): RankingResult = withContext(Dispatchers.IO) {
        val response = getJson("/trending/all/week", mapOf("language" to "zh-CN", "page" to page.toString()))
        val items = response.optJSONArray("results").asList().mapNotNull(::toMediaItem).distinctBy { it.key }
        RankingResult(
            sections = listOf(RankingSection(items)),
            nextPage = (page + 1).takeIf { page < response.optInt("total_pages") },
        )
    }

    suspend fun search(query: String): List<MediaItem> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        getJson(
            "/search/multi",
            mapOf("query" to query.trim(), "language" to "zh-CN", "include_adult" to "false"),
        ).optJSONArray("results").asList().mapNotNull(::toMediaItem)
    }

    internal open suspend fun searchMovies(query: String, language: String = "zh-CN"): List<TmdbMatchCandidate> =
        searchTyped(query, MediaKind.MOVIE, "/search/movie", language)

    internal open suspend fun searchTv(query: String, language: String = "zh-CN"): List<TmdbMatchCandidate> =
        searchTyped(query, MediaKind.SHOW, "/search/tv", language)

    internal open suspend fun fetchCredits(candidate: TmdbMatchCandidate): TmdbMatchCandidate = withContext(Dispatchers.IO) {
        val type = if (candidate.item.kind == MediaKind.MOVIE) "movie" else "tv"
        val credits = getJson("/$type/${candidate.item.id}/credits", mapOf("language" to "en-US"))
        candidate.copy(
            directors = credits.optJSONArray("crew").asList()
                .filter { it.optString("job").equals("Director", ignoreCase = true) || it.optString("job").equals("Creator", ignoreCase = true) }
                .mapNotNull { it.optString("name").takeIf(String::isNotBlank) }.toSet(),
            actors = credits.optJSONArray("cast").asList()
                .take(10).mapNotNull { it.optString("name").takeIf(String::isNotBlank) }.toSet(),
        )
    }

    internal open suspend fun fetchAlternativeTitles(candidate: TmdbMatchCandidate): TmdbMatchCandidate = withContext(Dispatchers.IO) {
        val type = if (candidate.item.kind == MediaKind.MOVIE) "movie" else "tv"
        val alternatives = getJson("/$type/${candidate.item.id}/alternative_titles", mapOf("language" to "en-US"))
        val aliasRows = alternatives.optJSONArray(if (type == "movie") "titles" else "results").asList()
        candidate.copy(
            aliases = candidate.aliases + aliasRows.mapNotNull {
                it.optString("title").ifBlank { it.optString("name") }.takeIf(String::isNotBlank)
            },
        )
    }

    private suspend fun searchTyped(query: String, kind: MediaKind, path: String, language: String): List<TmdbMatchCandidate> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        getJson(path, mapOf("query" to query.trim(), "language" to language, "include_adult" to "false"))
            .optJSONArray("results").asList().mapNotNull { raw ->
                toMediaItem(raw, kind)?.takeIf { it.kind == kind }?.let { item ->
                    TmdbMatchCandidate(item, listOf(item.originalTitle).filter(String::isNotBlank))
                }
            }
    }

    /** Fill poster/rating for ranking entries that only carry a TMDB id (AniGamer, FlixPatrol). */
    suspend fun enrichMissingPosters(items: List<MediaItem>): List<MediaItem> {
        val missing = items.filter { it.posterUrl.isNullOrBlank() }.distinctBy { it.key }
        if (missing.isEmpty()) return items
        val enriched = coroutineScope {
            missing.map { item ->
                async {
                    try {
                        val path = if (item.kind == MediaKind.MOVIE) "/movie/${item.id}" else "/tv/${item.id}"
                        val detailed = toMediaItem(getJson(path, mapOf("language" to "zh-CN")), item.kind)
                        if (detailed == null) item else item.copy(
                            title = detailed.title.takeUnless { it == "未命名" } ?: item.title,
                            originalTitle = detailed.originalTitle.ifBlank { item.originalTitle },
                            posterUrl = detailed.posterUrl ?: item.posterUrl,
                            backdropUrl = detailed.backdropUrl ?: item.backdropUrl,
                            summary = detailed.summary.ifBlank { item.summary },
                            firstAirDate = detailed.firstAirDate ?: item.firstAirDate,
                            rating = detailed.rating?.takeIf { it.isFinite() && it > 0 } ?: item.rating,
                            genres = detailed.genres.ifEmpty { item.genres },
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        item
                    }
                }
            }.awaitAll()
        }.associateBy { it.key }
        return items.map { enriched[it.key] ?: it }
    }

    internal suspend fun adultMediaKeys(items: List<MediaItem>): Set<String> = coroutineScope {
        items.distinctBy { it.key }.map { item ->
            async {
                try {
                    val path = if (item.kind == MediaKind.MOVIE) "/movie/${item.id}" else "/tv/${item.id}"
                    val raw = getJson(path, mapOf("language" to "zh-CN"))
                    item.key.takeIf { raw.optBoolean("adult", false) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }.awaitAll().filterNotNull().toSet()
    }

    suspend fun detail(item: MediaItem): MediaItem = withContext(Dispatchers.IO) {
        val path = if (item.kind == MediaKind.MOVIE) "/movie/${item.id}" else "/tv/${item.id}"
        val raw = getJson(path, mapOf("language" to "zh-CN", "append_to_response" to "external_ids"))
        val detailed = toMediaItem(raw, item.kind) ?: item
        if (item.kind == MediaKind.MOVIE) return@withContext detailed

        val seasonDetails = raw.optJSONArray("seasons").asList().mapNotNull { seasonJson ->
            val seasonNumber = seasonJson.optInt("season_number", -1)
            if (seasonNumber <= 0) return@mapNotNull null
            seasonNumber to seasonJson.optString("name", "第${seasonNumber}季")
        }
        val seasons = coroutineScope {
            seasonDetails.map { (seasonNumber, name) ->
                async {
                    val episodes = runCatching {
                        getJson("/tv/${item.id}/season/$seasonNumber", mapOf("language" to "zh-CN"))
                            .optJSONArray("episodes").asList().mapNotNull { it.toEpisode(seasonNumber) }
                    }.getOrDefault(emptyList())
                    Season(seasonNumber, name, episodes)
                }
            }.awaitAll()
        }
        detailed.copy(seasons = seasons)
    }

    internal suspend fun loadSeasonOrder(item: MediaItem): MediaItem? {
        if (item.seasons.singleOrNull()?.let { it.number == 1 && it.episodes.isNotEmpty() } != true) return null
        val knownGroup = when (item.key) {
            RE_ZERO_KEY -> "641eb9d6b234b9007ac67063"
            else -> null
        }
        val groupId = knownGroup ?: getJson("/tv/${item.id}/episode_groups", mapOf("language" to "en-US"))
            .optJSONArray("results").asList()
            .singleOrNull { it.optString("name").trim().equals("Seasons", ignoreCase = true) }
            ?.optString("id")?.takeIf { it.matches(Regex("[0-9a-f]{24}")) }
            ?: return null

        val groups = mutableMapOf<Int, List<Int>>()
        val seasons = getJson("/tv/episode_group/$groupId", mapOf("language" to "en-US"))
            .optJSONArray("groups").asList()
        for (group in seasons) {
            val episodes = group.optJSONArray("episodes").asList().filter { it.optInt("season_number") > 0 }
            if (episodes.isEmpty()) continue
            val season = Regex("Season (\\d+)", RegexOption.IGNORE_CASE)
                .matchEntire(group.optString("name").trim())?.groupValues?.get(1)?.toIntOrNull() ?: return null
            if (season < 1 || season in groups) return null
            val sorted = episodes.sortedBy { it.optInt("order", -1) }
            val orders = sorted.map { it.optInt("order", -1) }
            if (orders.any { it < 0 } || orders.toSet().size != sorted.size) return null
            groups[season] = sorted.map { it.optInt("id") }
        }
        return regroupTmdbEpisodes(item, groups)
    }

    private suspend fun getJson(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        requestSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                if (directAuth != null) {
                    val directQuery = directAuth.apiKey?.let { query + ("api_key" to it) } ?: query
                    try {
                        return@withContext requestJson(directBaseUrl, path, directQuery, directAuth.bearerToken)
                    } catch (_: IOException) {
                        // Fall back to the configured relay.
                    }
                }
                requestJson(baseUrl, path, query, accessToken)
            }
        }

    private val directAuth = when {
        TMDB_V3_API_KEY_PATTERN.matches(directApiKey) -> DirectAuthentication(apiKey = directApiKey)
        directApiKey.length >= 80 && TMDB_READ_ACCESS_TOKEN_PATTERN.matches(directApiKey) ->
            DirectAuthentication(bearerToken = directApiKey)
        else -> null
    }

    private fun requestJson(
        baseUrl: String,
        path: String,
        query: Map<String, String>,
        bearerToken: String?,
    ): JSONObject {
        val queryString = query.entries.joinToString("&") {
            "${encode(it.key)}=${encode(it.value)}"
        }
        val endpoint = baseUrl.trimEnd('/') + path + if (queryString.isEmpty()) "" else "?$queryString"
        val connection = openConnection(URL(endpoint)).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            bearerToken?.takeIf(String::isNotBlank)?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val apiMessage = runCatching { JSONObject(text).optString("status_message") }.getOrDefault("")
                val message = redactApiKey(tmdbErrorMessage(status, text, apiMessage))
                if (status == 429) {
                    val retrySeconds = connection.getHeaderField("Retry-After")?.toIntOrNull()
                        ?.takeIf { it > 0 }
                    throw TmdbRateLimitException(message, retrySeconds?.times(1_000L))
                }
                throw IOException(message)
            }
            if (text.isBlank()) throw IOException("TMDB 返回空响应")
            return try {
                JSONObject(text)
            } catch (_: JSONException) {
                throw IOException("TMDB 返回无效的 JSON 响应")
            }
        } finally {
            connection.disconnect()
        }
    }

    internal open fun openConnection(url: URL): HttpURLConnection = url.openConnection() as HttpURLConnection

    private fun redactApiKey(message: String): String = if (directApiKey.isBlank()) message else {
        message.replace(directApiKey, "[REDACTED]").replace(encode(directApiKey), "[REDACTED]")
    }

    private data class DirectAuthentication(val apiKey: String? = null, val bearerToken: String? = null)

    private fun toMediaItem(raw: JSONObject, fallbackKind: MediaKind? = null): MediaItem? {
        val id = raw.optInt("id", 0)
        if (id <= 0) return null
        val kind = resolveMediaKind(
            mediaType = raw.optString("media_type"),
            fallbackKind = fallbackKind,
            hasMovieFields = raw.has("title") || raw.has("release_date"),
        ) ?: return null
        val genres = raw.optJSONArray("genres").asList().map { it.optString("name") }.filter(String::isNotBlank)
        val externalIds = raw.optJSONObject("external_ids")
        val network = raw.optJSONArray("networks")?.optJSONObject(0)
        val releaseDate = raw.optString(if (kind == MediaKind.MOVIE) "release_date" else "first_air_date")
            .takeIf { it.isNotBlank() && it != "null" }
        val runtimeMinutes = raw.optInt("episode_run_time", 0).takeIf { it > 0 }
            ?: raw.optInt("runtime", 0).takeIf { it > 0 }
        return MediaItem(
            key = tmdbMediaKey(id, kind),
            id = id,
            kind = kind,
            title = raw.optString(if (kind == MediaKind.MOVIE) "title" else "name").ifBlank { "未命名" },
            originalTitle = raw.optString(if (kind == MediaKind.MOVIE) "original_title" else "original_name"),
            posterUrl = imageUrl(raw.optString("poster_path")),
            backdropUrl = imageUrl(raw.optString("backdrop_path"), "w1280"),
            summary = raw.optString("overview"),
            status = raw.optString("status"),
            firstAirDate = releaseDate,
            rating = raw.optDouble("vote_average").takeIf { raw.has("vote_average") },
            genres = genres,
            network = network?.optString("name"),
            networkCountry = network?.optString("origin_country")?.takeIf { it.isNotBlank() && it != "null" },
            runtimeMinutes = runtimeMinutes,
            seasons = raw.optJSONArray("seasons").asList().mapNotNull {
                val number = it.optInt("season_number", -1)
                if (number > 0) Season(number, it.optString("name", "第${number}季")) else null
            },
            externalTvdbId = externalIds?.optInt("tvdb_id", 0)?.takeIf { it > 0 },
        )
    }

    private fun JSONObject.toEpisode(season: Int): Episode? {
        val number = optInt("episode_number", 0)
        if (number <= 0) return null
        return Episode(
            season = season,
            number = number,
            name = optString("name"),
            airDate = optString("air_date").takeIf { it.isNotBlank() && it != "null" },
            runtimeMinutes = optInt("runtime", 0).takeIf { it > 0 },
            overview = optString("overview"),
            tmdbId = optInt("id", 0).takeIf { it > 0 },
        )
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun imageUrl(path: String, size: String = "w500"): String? =
        path.takeIf { it.isNotBlank() && it != "null" }?.let { "https://image.tmdb.org/t/p/$size$it" }

    private fun JSONArray?.asList(): List<JSONObject> = if (this == null) emptyList() else
        (0 until length()).mapNotNull { optJSONObject(it) }

    private companion object {
        const val MAX_CONCURRENT_REQUESTS = 6
        val requestSemaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
    }
}
