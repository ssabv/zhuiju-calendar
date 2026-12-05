package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.BuildConfig
import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.Season
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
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

class TmdbRepository(
    private val baseUrl: String = BuildConfig.TMDB_BASE_URL,
    private val accessToken: String = BuildConfig.TMDB_ACCESS_TOKEN,
) {
    suspend fun trending(): List<MediaItem> = withContext(Dispatchers.IO) {
        getJson("/trending/all/week", mapOf("language" to "zh-CN"))
            .optJSONArray("results").asList().mapNotNull(::toMediaItem)
    }

    suspend fun search(query: String): List<MediaItem> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        getJson(
            "/search/multi",
            mapOf("query" to query.trim(), "language" to "zh-CN", "include_adult" to "false"),
        ).optJSONArray("results").asList().mapNotNull(::toMediaItem)
    }

    internal suspend fun searchMovies(query: String, language: String = "zh-CN"): List<TmdbMatchCandidate> =
        searchTyped(query, MediaKind.MOVIE, "/search/movie", language)

    internal suspend fun searchTv(query: String, language: String = "zh-CN"): List<TmdbMatchCandidate> =
        searchTyped(query, MediaKind.SHOW, "/search/tv", language)

    internal suspend fun fetchCredits(candidate: TmdbMatchCandidate): TmdbMatchCandidate = withContext(Dispatchers.IO) {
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

    internal suspend fun fetchAlternativeTitles(candidate: TmdbMatchCandidate): TmdbMatchCandidate = withContext(Dispatchers.IO) {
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

    suspend fun detail(item: MediaItem): MediaItem = withContext(Dispatchers.IO) {
        val path = if (item.kind == MediaKind.MOVIE) "/movie/${item.id}" else "/tv/${item.id}"
        val raw = getJson(path, mapOf("language" to "zh-CN", "append_to_response" to "external_ids"))
        val detailed = toMediaItem(raw, item.kind) ?: item
        if (item.kind == MediaKind.MOVIE) return@withContext detailed

        val seasons = raw.optJSONArray("seasons").asList().mapNotNull { seasonJson ->
            val seasonNumber = seasonJson.optInt("season_number", -1)
            if (seasonNumber <= 0) return@mapNotNull null
            val episodes = runCatching {
                getJson("/tv/${item.id}/season/$seasonNumber", mapOf("language" to "zh-CN"))
                    .optJSONArray("episodes").asList().mapNotNull { it.toEpisode(seasonNumber) }
            }.getOrDefault(emptyList())
            Season(seasonNumber, seasonJson.optString("name", "第${seasonNumber}季"), episodes)
        }
        detailed.copy(seasons = seasons)
    }

    internal fun loadSeasonOrder(item: MediaItem): MediaItem? {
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

    private fun getJson(path: String, query: Map<String, String> = emptyMap()): JSONObject {
        val queryString = query.entries.joinToString("&") {
            "${encode(it.key)}=${encode(it.value)}"
        }
        val endpoint = baseUrl.trimEnd('/') + path + if (queryString.isEmpty()) "" else "?$queryString"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (accessToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val apiMessage = runCatching { JSONObject(text).optString("status_message") }.getOrDefault("")
                throw IllegalStateException(tmdbErrorMessage(status, text, apiMessage))
            }
            if (text.isBlank()) throw IllegalStateException("TMDB 返回空响应")
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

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
}
