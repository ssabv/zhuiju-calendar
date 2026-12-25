package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.normalizeSpecialPremieres
import app.zhuiju.nativeapp.domain.toLocalAiringTime
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

class TvdbScheduleRepository(
    private val relayBase: String = "https://proxy.942695.xyz/tvdb",
    private val tmdb: TmdbRepository = TmdbRepository(),
) {
    suspend fun enrich(item: MediaItem, previous: MediaItem? = null): MediaItem = withContext(Dispatchers.IO) {
        if (item.kind != MediaKind.SHOW) return@withContext item
        val normalized = normalizeLuoEpisodes(item)
        val pinnedOrder = if (item.key == RE_ZERO_KEY) attempt { tmdb.loadSeasonOrder(normalized) } else null
        val base = pinnedOrder ?: normalized
        val deviceZone = ZoneId.systemDefault()
        val fallback = normalizeSpecialPremieres(retainCachedSchedule(base, previous), deviceZone)
        val seriesId = LUO_XIAOHEI_TVDB_ID.takeIf { item.key == LUO_XIAOHEI_KEY } ?: item.externalTvdbId
        if (seriesId == null || base.seasons.all { it.episodes.isEmpty() }) return@withContext fallback

        val series = attempt { request("/series/$seriesId/extended").optJSONObject("data") }
            ?: return@withContext fallback
        val episodes = attempt { loadEpisodes(seriesId) } ?: return@withContext fallback
        if (episodes.isEmpty()) return@withContext fallback

        val differsFromFlatOrder = base.seasons.singleOrNull()?.number == 1 && episodes.keys.any { it.first > 1 }
        val grouped = pinnedOrder ?: if (differsFromFlatOrder && item.key != LUO_XIAOHEI_KEY && item.key != RE_ZERO_KEY) {
            attempt { tmdb.loadSeasonOrder(base) }?.takeIf { matchesTvdbEpisodeOrder(it, episodes) }
        } else {
            null
        }
        val ordered = grouped ?: base
        if (grouped == null && fallback.seasons.any { season -> season.episodes.any { it.absoluteNumber != null } }) {
            return@withContext fallback
        }

        val airTime = series.optString("airsTime").take(5).takeIf { it.matches(Regex("\\d{2}:\\d{2}")) }
        val zone = resolveTvdbTimeZone(
            timeZone = series.optString("timeZone"),
            tvdbNetworkCountry = series.optJSONObject("originalNetwork")?.optString("country").orEmpty(),
            tmdbNetworkCountry = item.networkCountry ?: "CN".takeIf { item.key == LUO_XIAOHEI_KEY },
        )
        val days = series.optJSONObject("airsDays")
        val regularDays = DayOfWeek.entries.filterTo(mutableSetOf()) { day ->
            days?.optBoolean(day.name.lowercase(Locale.ROOT)) == true
        }
        applyTvdbSchedule(
            ordered, episodes, airTime, zone, retainCachedSchedule(ordered, previous), deviceZone, regularDays,
        )
    }

    private suspend fun loadEpisodes(seriesId: Int): Map<Pair<Int, Int>, Episode> {
        val episodesByKey = mutableMapOf<Pair<Int, Int>, Episode>()
        var page = 0
        while (page < 20) {
            val response = request("/series/$seriesId/episodes/default?page=$page")
            val episodes = response.optJSONObject("data")?.optJSONArray("episodes") ?: break
            if (episodes.length() == 0) break
            for (index in 0 until episodes.length()) {
                val episode = episodes.optJSONObject(index) ?: continue
                val season = episode.optInt("seasonNumber", -1)
                val number = episode.optInt("number", -1)
                if (season > 0 && number > 0) {
                    episodesByKey[season to number] = Episode(
                        season,
                        number,
                        airDate = episode.optString("aired").takeIf { parseEpisodeDate(it) != null },
                        runtimeMinutes = episode.optInt("runtime", 0).takeIf { it > 0 },
                    )
                }
            }
            val hasNext = response.optJSONObject("links")?.optString("next")?.let { it.isNotBlank() && it != "null" } ?: false
            if (!hasNext) break
            page++
        }

        return episodesByKey
    }

    private suspend fun request(path: String): JSONObject = requestSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            val connection = (URL(relayBase.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/json")
            }
            try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status !in 200..299) throw IllegalStateException("TVDB 请求失败 ($status)")
                JSONObject(text)
            } finally {
                connection.disconnect()
            }
        }
    }

    private companion object {
        const val MAX_CONCURRENT_REQUESTS = 6
        val requestSemaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
    }
}

private suspend fun <T> attempt(block: suspend () -> T): T? = try {
    block()
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (_: Exception) {
    null
}

internal fun applyTvdbSchedule(
    item: MediaItem,
    episodes: Map<Pair<Int, Int>, Episode>,
    airTime: String?,
    zone: String?,
    fallback: MediaItem = item,
    deviceZone: ZoneId = ZoneId.systemDefault(),
    regularDays: Set<DayOfWeek> = emptySet(),
): MediaItem {
    val isLuo = item.key == LUO_XIAOHEI_KEY
    val verifiedGroup = item.seasons.any { season -> season.episodes.any { it.absoluteNumber != null } } &&
        matchesTvdbEpisodeOrder(item, episodes)
    val tvdbNumbersBySeason = episodes.values.groupBy({ it.season }, { it.number })
    val cachedEpisodes = fallback.seasons.flatMap { it.episodes }.associateBy { it.season to it.number }
    var usedCurrentEstimate = false
    val mergedSeasons = normalizeSpecialPremieres(item, deviceZone).seasons.map { season ->
        val sameNumbers = season.episodes.map { it.number }.toSet() == tvdbNumbersBySeason[season.number].orEmpty().toSet()
        season.copy(episodes = season.episodes.map episodeMap@ { episode ->
            val key = episode.season to episode.number
            val tvdbKey = if (isLuo) luoTvdbEpisodeKey(episode) else key
            val tvdb = tvdbKey?.let(episodes::get)?.takeIf { match ->
                isLuo || sameNumbers || (episode.airDate != null && episode.airDate == match.airDate)
            }
            if (episode.airTimeConfirmed) {
                return@episodeMap episode.copy(runtimeMinutes = episode.runtimeMinutes ?: tvdb?.runtimeMinutes)
            }
            if (tvdb?.airDate == null) {
                val retained = cachedEpisodes[key] ?: episode
                return@episodeMap retained.copy(runtimeMinutes = retained.runtimeMinutes ?: tvdb?.runtimeMinutes)
            }
            val merge = mergeTvdbEpisodeSchedule(
                episode, tvdb.airDate, airTime, zone, deviceZone,
                regularDays = regularDays,
                preferTvdbDate = verifiedGroup || (isLuo && episode.season == 1 && episode.number in 41..46),
            )
            usedCurrentEstimate = usedCurrentEstimate || merge.airTime != null
            merge.copy(runtimeMinutes = episode.runtimeMinutes ?: tvdb.runtimeMinutes)
        })
    }
    val hasEstimate = mergedSeasons.any { season -> season.episodes.any { it.airTime != null && !it.airTimeConfirmed } }
    return item.copy(
        seasons = mergedSeasons,
        sourceAirTime = (if (usedCurrentEstimate) airTime else fallback.sourceAirTime).takeIf { hasEstimate },
        sourceTimeZone = (if (usedCurrentEstimate) zone else fallback.sourceTimeZone).takeIf { hasEstimate },
        timeSource = if (hasEstimate) "tvdb-estimated" else "tmdb-estimated",
    )
}

internal fun retainCachedSchedule(item: MediaItem, previous: MediaItem?): MediaItem {
    val cached = previous?.takeIf { it.key == item.key }?.let(::normalizeLuoEpisodes) ?: return item
    val hadGroupedOrder = cached.seasons.any { season -> season.episodes.any { it.absoluteNumber != null } }
    val hasGroupedOrder = item.seasons.any { season -> season.episodes.any { it.absoluteNumber != null } }
    if ((hadGroupedOrder && !hasGroupedOrder) || item.seasons.all { it.episodes.isEmpty() }) {
        return item.copy(
            seasons = cached.seasons,
            sourceAirTime = cached.sourceAirTime,
            sourceTimeZone = cached.sourceTimeZone,
            timeSource = cached.timeSource,
        )
    }
    if (hadGroupedOrder != hasGroupedOrder) return item

    val cachedEpisodes = cached.seasons.flatMap { it.episodes }.associateBy { it.season to it.number }
    val trustedTime = cached.timeSource == "tvdb-estimated"
    val seasons = item.seasons.map { season ->
        season.copy(episodes = season.episodes.map episodeMap@ { episode ->
            val old = cachedEpisodes[season.number to episode.number] ?: return@episodeMap episode
            if (old.airTimeConfirmed) return@episodeMap episode
            if (old.tmdbId != null && episode.tmdbId != null && old.tmdbId != episode.tmdbId) return@episodeMap episode
            val correctedOrder = episode.absoluteNumber != null ||
                (item.key == LUO_XIAOHEI_KEY && season.number == 1 && episode.number in 41..46)
            if (old.airDate == null || (!correctedOrder && episode.airDate != null && episode.airDate != old.airDate)) {
                return@episodeMap episode
            }
            episode.copy(
                airDate = old.airDate,
                airTime = old.airTime.takeIf { trustedTime && !old.dateConflict },
                dateConflict = old.dateConflict,
            )
        })
    }
    val hasEstimate = seasons.any { season -> season.episodes.any { it.airTime != null } }
    return item.copy(
        seasons = seasons,
        sourceAirTime = cached.sourceAirTime.takeIf { hasEstimate },
        sourceTimeZone = cached.sourceTimeZone.takeIf { hasEstimate },
        timeSource = if (hasEstimate) "tvdb-estimated" else item.timeSource,
    )
}

internal fun mergeTvdbEpisodeSchedule(
    episode: Episode,
    tvdbAirDate: String?,
    regularAirTime: String?,
    sourceZone: String?,
    deviceZone: ZoneId = ZoneId.systemDefault(),
    preferTvdbDate: Boolean = false,
    regularDays: Set<DayOfWeek> = emptySet(),
): Episode {
    val tmdbDate = episode.airDate?.let(::parseEpisodeDate)
    val tvdbDate = tvdbAirDate?.let(::parseEpisodeDate)
    val dateConflict = !preferTvdbDate && tmdbDate != null && tvdbDate != null && !tmdbDate.isEqual(tvdbDate)
    val selectedDate = if (preferTvdbDate) tvdbDate ?: tmdbDate else tmdbDate ?: tvdbDate
    // The weekday belongs to the source network, before conversion to the device zone.
    val regularSlot = regularDays.isEmpty() || tvdbDate?.dayOfWeek in regularDays
    val local = if (regularSlot && !dateConflict && tvdbDate != null && regularAirTime != null && sourceZone != null) {
        toLocalAiringTime(tvdbDate.toString(), regularAirTime, sourceZone, deviceZone)
    } else {
        null
    }
    return episode.copy(
        airDate = (local?.toLocalDate() ?: selectedDate)?.toString(),
        airTime = local?.toLocalTime()?.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)),
        dateConflict = dateConflict,
    )
}

internal fun resolveTvdbTimeZone(timeZone: String, tvdbNetworkCountry: String, tmdbNetworkCountry: String?): String? {
    val explicitZone = runCatching { ZoneId.of(timeZone.trim()).id }.getOrNull()
    if (explicitZone != null) return explicitZone
    val tmdbZone = tmdbNetworkCountry?.trim()?.uppercase(Locale.ROOT)?.let(countryZones::get) ?: return null
    val tvdbZone = countryZones[tvdbNetworkCountry.trim().uppercase(Locale.ROOT)]
    return tmdbZone.takeIf { it == tvdbZone }
}

private val countryZones = mapOf(
    "US" to "America/New_York", "CA" to "America/Toronto", "GB" to "Europe/London",
    "JP" to "Asia/Tokyo", "KR" to "Asia/Seoul", "CN" to "Asia/Shanghai",
    "AU" to "Australia/Sydney", "DE" to "Europe/Berlin", "FR" to "Europe/Paris",
    "IN" to "Asia/Kolkata", "NZ" to "Pacific/Auckland",
).flatMap { (country, zone) ->
    val alpha3 = Locale.Builder().setRegion(country).build().isO3Country
    listOf(country to zone, alpha3 to zone)
}.toMap()
