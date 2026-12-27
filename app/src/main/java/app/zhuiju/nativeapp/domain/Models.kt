package app.zhuiju.nativeapp.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

enum class MediaKind { SHOW, MOVIE }

internal fun tmdbMediaKey(id: Int, kind: MediaKind): String = when (kind) {
    MediaKind.SHOW -> "tmdb:tv:$id"
    MediaKind.MOVIE -> "tmdb:movie:$id"
}

data class Episode(
    val season: Int,
    val number: Int,
    val name: String = "",
    val airDate: String? = null,
    val airTime: String? = null,
    val runtimeMinutes: Int? = null,
    val overview: String = "",
    val dateConflict: Boolean = false,
    val tmdbId: Int? = null,
    val absoluteNumber: Int? = null,
    val airTimeConfirmed: Boolean = false,
) {
    val label: String get() = episodeLabel(season, number, absoluteNumber)
}

data class Season(val number: Int, val name: String, val episodes: List<Episode> = emptyList())

data class MediaItem(
    val key: String,
    val id: Int,
    val kind: MediaKind,
    val title: String,
    val originalTitle: String = "",
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val summary: String = "",
    val status: String = "",
    val firstAirDate: String? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
    val network: String? = null,
    val runtimeMinutes: Int? = null,
    val seasons: List<Season> = emptyList(),
    val externalTvdbId: Int? = null,
    val sourceAirTime: String? = null,
    val sourceTimeZone: String? = null,
    val timeSource: String = "tmdb-estimated",
    val networkCountry: String? = null,
    val seasonLabel: String? = null,
    val upcomingSeasonLabel: String? = null,
    /** Feed row identity when several chart entries open the same media item. */
    val rankingEntryKey: String? = null,
)

data class CustomSchedule(
    val premiereDate: String,
    val repeatUnit: String = "week",
    val repeatInterval: Int = 1,
    /** Same convention as the reference: 0=Sunday … 6=Saturday. */
    val weekdays: List<Int> = emptyList(),
    val totalEpisodes: Int = 12,
    val airTime: String = "20:00",
)

data class Entry(
    val tracked: Boolean = false,
    val dropped: Boolean = false,
    val remind: Boolean = true,
    val customSchedule: CustomSchedule? = null,
    val notifyNewSeason: Boolean = false,
    val notifyUnscheduled: Boolean = false,
)

data class ShowProgress(
    val watchedBySeason: Map<Int, Set<Int>> = emptyMap(),
    val movieWatchedAt: String? = null,
)

data class LibrarySnapshot(
    val items: Map<String, MediaItem> = emptyMap(),
    val entries: Map<String, Entry> = emptyMap(),
    val progress: Map<String, ShowProgress> = emptyMap(),
)

data class Airing(
    val itemKey: String,
    val season: Int,
    val episode: Int,
    val date: LocalDate,
    val time: String?,
    val name: String,
    val runtimeMinutes: Int?,
    val estimated: Boolean,
    val dateConflict: Boolean = false,
    val absoluteNumber: Int? = null,
) {
    val episodeLabel: String get() = episodeLabel(season, episode, absoluteNumber)
}

private fun episodeLabel(season: Int, number: Int, absoluteNumber: Int?): String = buildString {
    append("S${season} E${number}")
    if (absoluteNumber != null) append("（总第 $absoluteNumber 集）")
}

fun effectiveAirings(item: MediaItem, entry: Entry? = null): List<Airing> {
    entry?.customSchedule?.let { return customAirings(item.key, it) }
    if (item.kind == MediaKind.MOVIE) {
        val date = runCatching { LocalDate.parse(item.firstAirDate) }.getOrNull() ?: return emptyList()
        return listOf(
            Airing(
                itemKey = item.key,
                season = 1,
                episode = 1,
                date = date,
                time = null,
                name = "",
                runtimeMinutes = item.runtimeMinutes,
                estimated = false,
            ),
        )
    }
    return item.seasons.flatMap { season ->
        season.episodes.mapNotNull { episode ->
            val date = runCatching { LocalDate.parse(episode.airDate) }.getOrNull() ?: return@mapNotNull null
            Airing(
                itemKey = item.key,
                season = season.number,
                episode = episode.number,
                date = date,
                // Legacy TVDB entries combined dates and times before checking either source.
                time = episode.airTime.takeUnless {
                    episode.dateConflict || (item.timeSource == "tvdb" && !episode.airTimeConfirmed)
                },
                name = episode.name,
                runtimeMinutes = episode.runtimeMinutes ?: item.runtimeMinutes,
                estimated = !episode.airTimeConfirmed,
                dateConflict = episode.dateConflict,
                absoluteNumber = episode.absoluteNumber,
            )
        }
    }.sortedWith(compareBy<Airing> { it.date }.thenBy { it.time ?: "" }.thenBy { it.season }.thenBy { it.episode })
}

fun customAirings(itemKey: String, schedule: CustomSchedule): List<Airing> {
    val start = runCatching { LocalDate.parse(schedule.premiereDate) }.getOrNull() ?: return emptyList()
    val total = schedule.totalEpisodes.coerceIn(0, 2_000)
    if (total == 0) return emptyList()
    val interval = schedule.repeatInterval.coerceIn(1, 99)
    val weekdays = schedule.weekdays.filter { it in 0..6 }.distinct()
    fun airing(date: LocalDate, episode: Int) = Airing(itemKey, 1, episode, date, schedule.airTime, "", null, true)

    if (schedule.repeatUnit == "day") {
        return (0 until total).map { index -> airing(start.plusDays(index.toLong() * interval), index + 1) }
    }
    if (weekdays.isEmpty()) {
        return (0 until total).map { index -> airing(start.plusDays(index.toLong() * 7 * interval), index + 1) }
    }

    val startWeekday = start.dayOfWeek.value % 7
    val weekdayOffsets = weekdays.map { (it - startWeekday + 7) % 7 }.sorted()
    val output = ArrayList<Airing>(total)
    var weekIndex = 0L
    while (output.size < total) {
        val weekStart = start.plusDays(weekIndex * 7 * interval)
        for (offset in weekdayOffsets) {
            if (output.size == total) break
            output += airing(weekStart.plusDays(offset.toLong()), output.size + 1)
        }
        weekIndex++
    }
    return output
}

fun nextAiring(item: MediaItem, entry: Entry? = null, today: LocalDate = LocalDate.now()): Airing? =
    effectiveAirings(item, entry).firstOrNull { !it.date.isBefore(today) }

fun activeTrackingCount(snapshot: LibrarySnapshot): Int =
    snapshot.entries.values.count { it.tracked && !it.dropped }

sealed interface SubscribeResult {
    data class Added(val snapshot: LibrarySnapshot) : SubscribeResult
    data object AtLimit : SubscribeResult
    data object AlreadyTracking : SubscribeResult
}

fun subscribe(
    snapshot: LibrarySnapshot,
    item: MediaItem,
    limit: Int = 20,
): SubscribeResult {
    val existing = snapshot.entries[item.key] ?: Entry()
    if (existing.tracked && !existing.dropped) return SubscribeResult.AlreadyTracking
    if (activeTrackingCount(snapshot) >= limit) return SubscribeResult.AtLimit
    return SubscribeResult.Added(
        snapshot.copy(
            items = snapshot.items + (item.key to item),
            entries = snapshot.entries + (item.key to existing.copy(tracked = true, dropped = false, remind = true)),
        ),
    )
}

fun markDropped(snapshot: LibrarySnapshot, key: String): LibrarySnapshot {
    val entry = snapshot.entries[key] ?: return snapshot
    return snapshot.copy(entries = snapshot.entries + (key to entry.copy(tracked = false, dropped = true, remind = false)))
}

fun restoreDropped(snapshot: LibrarySnapshot, key: String, limit: Int = 20): LibrarySnapshot {
    val entry = snapshot.entries[key] ?: return snapshot
    if (!entry.dropped || activeTrackingCount(snapshot) >= limit) return snapshot
    return snapshot.copy(entries = snapshot.entries + (key to entry.copy(tracked = true, dropped = false, remind = true)))
}

fun setWatched(snapshot: LibrarySnapshot, key: String, season: Int, episode: Int, watched: Boolean): LibrarySnapshot {
    val progress = snapshot.progress[key] ?: ShowProgress()
    val episodes = progress.watchedBySeason[season].orEmpty().toMutableSet()
    if (watched) episodes += episode else episodes -= episode
    val bySeason = progress.watchedBySeason.toMutableMap()
    if (episodes.isEmpty()) bySeason.remove(season) else bySeason[season] = episodes
    return snapshot.copy(progress = snapshot.progress + (key to progress.copy(watchedBySeason = bySeason)))
}

fun watchedMinutes(item: MediaItem, progress: ShowProgress?): Int {
    if (item.kind == MediaKind.MOVIE) return if (progress?.movieWatchedAt != null) item.runtimeMinutes ?: 0 else 0
    val runtimeByEpisode = item.seasons.flatMap { it.episodes }.associateBy({ it.season to it.number }, { it.runtimeMinutes })
    return progress?.watchedBySeason.orEmpty().entries.sumOf { (season, episodes) ->
        episodes.sumOf { runtimeByEpisode[season to it] ?: item.runtimeMinutes ?: 45 }
    }
}

/** Resolve the station's wall-clock time in its zone, convert to an instant, then to the device zone. */
fun toLocalAiringTime(
    date: String,
    time: String,
    sourceZone: String,
    deviceZone: ZoneId = ZoneId.systemDefault(),
): LocalDateTime? = runCatching {
    val stationLocal = LocalDateTime.parse("${date}T$time")
    val utcInstant = stationLocal.atZone(ZoneId.of(sourceZone)).toInstant()
    LocalDateTime.ofInstant(utcInstant, deviceZone)
}.getOrNull()

fun dayOfWeekReference(date: LocalDate): Int = if (date.dayOfWeek == DayOfWeek.SUNDAY) 0 else date.dayOfWeek.value
