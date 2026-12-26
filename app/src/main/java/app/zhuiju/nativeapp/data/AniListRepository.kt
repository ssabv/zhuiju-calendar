package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

private val seasonNames = listOf("WINTER", "SPRING", "SUMMER", "FALL")
private val descriptionBreak = Regex("(?i)<br\\s*/?>")

internal data class AniListCursor(
    val seasonStart: YearMonth,
    val onlyUnaired: Boolean = true,
    val page: Int = 1,
) {
    val seasonName: String get() = seasonNames[(seasonStart.monthValue - 1) / 3]

    fun advance(hasNextPage: Boolean): AniListCursor? = when {
        hasNextPage -> copy(page = page + 1)
        onlyUnaired -> AniListCursor(seasonStart.plusMonths(3), onlyUnaired = false)
        else -> null
    }

    companion object {
        fun startingIn(month: YearMonth): AniListCursor {
            val startMonth = (month.monthValue - 1) / 3 * 3 + 1
            return AniListCursor(month.withMonth(startMonth))
        }
    }
}

internal data class AniListPage(val items: List<MediaItem>, val next: AniListCursor?)

internal const val ANILIST_MEDIA_PREFIX = "anilist:anime:"

internal class AniListRepository(
    private val fetch: suspend (JSONObject) -> JSONObject = ::fetchAniList,
) {
    suspend fun load(start: AniListCursor): AniListPage {
        var cursor: AniListCursor? = start
        while (cursor != null) {
            val page = fetch(cursor.request()).optJSONObject("data")?.optJSONObject("Page")
                ?: throw IOException("AniList 暂时无法加载，请重试。")
            val rows = page.getJSONArray("media")
            val items = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.toAnime() }
            cursor = cursor.advance(page.getJSONObject("pageInfo").getBoolean("hasNextPage"))
            if (items.isNotEmpty()) return AniListPage(items, cursor)
        }
        return AniListPage(emptyList(), null)
    }

    private fun AniListCursor.request(): JSONObject = JSONObject()
        .put("query", upcomingAnimeQuery(onlyUnaired))
        .put(
            "variables",
            JSONObject()
                .put("season", seasonName)
                .put("year", seasonStart.year)
                .put("page", page),
        )
}

private fun JSONObject.toAnime(): MediaItem? {
    val id = optInt("id").takeIf { it > 0 } ?: return null
    val title = optJSONObject("title") ?: return null
    val native = title.text("native").orEmpty()
    val displayTitle = title.text("userPreferred") ?: native.takeIf(String::isNotBlank) ?: return null
    val status = when (text("status")) {
        "NOT_YET_RELEASED" -> "待播"
        "RELEASING" -> "连载中"
        "FINISHED" -> "已完结"
        "HIATUS" -> "停播"
        else -> ""
    }
    return MediaItem(
        key = "$ANILIST_MEDIA_PREFIX$id",
        id = id,
        kind = if (text("format") == "MOVIE") MediaKind.MOVIE else MediaKind.SHOW,
        title = displayTitle,
        originalTitle = native,
        posterUrl = optJSONObject("coverImage")?.text("large"),
        summary = text("description")?.replace(descriptionBreak, "\n").orEmpty(),
        status = status,
        firstAirDate = optJSONObject("startDate")?.let { date ->
            runCatching { LocalDate.of(date.optInt("year"), date.optInt("month"), date.optInt("day")) }
                .getOrNull()?.toString()
        },
        genres = optJSONArray("genres")?.let { genres ->
            (0 until genres.length()).mapNotNull { genres.opt(it) as? String }
        }.orEmpty(),
    )
}

private fun JSONObject.text(key: String): String? = (opt(key) as? String)?.trim()?.takeIf(String::isNotBlank)

internal val animeHttpClient = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(16, TimeUnit.SECONDS)
    .callTimeout(24, TimeUnit.SECONDS)
    .build()

internal suspend fun <T> OkHttpClient.readAnimeResponse(
    request: Request,
    source: String,
    read: (Response) -> T,
): T = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(IOException("$source 暂时无法连接，请重试。", e))
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    if (!it.isSuccessful) throw IOException("$source 请求失败（${it.code}），请重试。")
                    read(it)
                }
            }
            continuation.resumeWith(result)
        }
    })
}

private suspend fun fetchAniList(body: JSONObject): JSONObject {
    val request = Request.Builder()
        .url("https://graphql.anilist.co")
        .header("Accept", "application/json")
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()
    return animeHttpClient.readAnimeResponse(request, "AniList") { response ->
        JSONObject(response.body?.string().orEmpty())
    }
}

private fun upcomingAnimeQuery(onlyUnaired: Boolean): String {
    val statusFilter = if (onlyUnaired) "status: NOT_YET_RELEASED," else ""
    return """
        query UpcomingAnime(${'$'}season: MediaSeason!, ${'$'}year: Int!, ${'$'}page: Int!) {
          Page(page: ${'$'}page, perPage: 24) {
            pageInfo { hasNextPage }
            media(type: ANIME, season: ${'$'}season, seasonYear: ${'$'}year, $statusFilter
                  status_not: CANCELLED, isAdult: false, sort: [POPULARITY_DESC, ID]) {
              id
              format
              status
              title { userPreferred native }
              coverImage { large }
              startDate { year month day }
              description(asHtml: false)
              genres
            }
          }
        }
    """.trimIndent()
}
