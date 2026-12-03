package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Episode
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.Season
import java.time.LocalDate

internal const val LUO_XIAOHEI_KEY = "tmdb:tv:88319"
internal const val LUO_XIAOHEI_TVDB_ID = 368265
internal const val RE_ZERO_KEY = "tmdb:tv:65942"

// TMDB duplicate entries for the six episodes that follow the original 40.
private val luoDuplicateIds = listOf(5965834, 7976425, 7976432, 7976438, 7976439, 7976440)

private fun Episode.luoCanonicalNumber(): Int? {
    val duplicateId = luoDuplicateIds.getOrNull(number - 1)
    return (40 + number).takeIf { season == 2 && duplicateId != null && (tmdbId == null || tmdbId == duplicateId) }
}

internal fun normalizeLuoEpisodes(item: MediaItem): MediaItem {
    if (item.key != LUO_XIAOHEI_KEY) return item
    val aliases = item.seasons.flatMap { it.episodes }.mapNotNull { episode ->
        episode.luoCanonicalNumber()?.let { it to episode }
    }.toMap()
    if (aliases.isEmpty()) return item

    val first = item.seasons.firstOrNull { it.number == 1 } ?: Season(1, "第 1 季")
    val canonical = first.episodes.associateBy { it.number }.toMutableMap()
    for ((number, alias) in aliases) {
        val episode = canonical[number]
        canonical[number] = if (episode == null) {
            alias.copy(season = 1, number = number, airTime = null, dateConflict = false)
        } else if (episode.airDate == null) {
            episode.copy(airDate = alias.airDate, airTime = null, dateConflict = false)
        } else {
            episode
        }
    }
    val otherSeasons = item.seasons.filter { it.number != 1 }.mapNotNull { season ->
        if (season.number != 2) return@mapNotNull season
        val remaining = season.episodes.filter { it.luoCanonicalNumber() == null }
        season.copy(episodes = remaining).takeIf { remaining.isNotEmpty() }
    }
    return item.copy(seasons = listOf(first.copy(episodes = canonical.values.sortedBy { it.number })) + otherSeasons)
}

internal fun luoTvdbEpisodeKey(episode: Episode): Pair<Int, Int>? = when {
    episode.season != 1 -> null
    episode.number in 1..28 -> 1 to episode.number
    episode.number in 29..40 -> 2 to (episode.number - 28)
    episode.number in 41..46 -> 3 to (episode.number - 40)
    else -> null
}

internal fun regroupTmdbEpisodes(item: MediaItem, groups: Map<Int, List<Int>>): MediaItem? {
    val flatSeason = item.seasons.singleOrNull()?.takeIf { it.number == 1 } ?: return null
    val originalEpisodes = flatSeason.episodes
    val byId = originalEpisodes.mapNotNull { episode -> episode.tmdbId?.let { it to episode } }.toMap()
    val groupedIds = groups.values.flatten()
    if (groups.size < 2 || groups.keys.sorted() != (1..groups.size).toList() ||
        groups.values.any { it.isEmpty() } || byId.size != originalEpisodes.size ||
        originalEpisodes.map { it.number }.sorted() != (1..originalEpisodes.size).toList() ||
        groupedIds.size != byId.size || groupedIds.toSet() != byId.keys
    ) return null

    val seasons = groups.toSortedMap().map { (season, ids) ->
        Season(season, "第 $season 季", ids.mapIndexed { index, id ->
            val episode = byId.getValue(id)
            episode.copy(season = season, number = index + 1, absoluteNumber = episode.number)
        })
    }
    return item.copy(seasons = seasons)
}

internal fun matchesTvdbEpisodeOrder(item: MediaItem, episodes: Map<Pair<Int, Int>, Episode>): Boolean {
    val local = item.seasons.flatMap { it.episodes }
    if (local.map { it.season to it.number }.toSet() != episodes.keys) return false
    // Each season needs corroborating dates. An episode with conflicting dates makes the proposed order ambiguous.
    return item.seasons.all { season ->
        val pairs = season.episodes.mapNotNull { episode ->
            val tmdbDate = episode.airDate?.let(::parseEpisodeDate) ?: return@mapNotNull null
            val tvdbDate = episodes[episode.season to episode.number]?.airDate?.let(::parseEpisodeDate)
                ?: return@mapNotNull null
            tmdbDate to tvdbDate
        }
        pairs.isNotEmpty() && pairs.all { (tmdbDate, tvdbDate) -> tmdbDate.isEqual(tvdbDate) }
    }
}

internal fun parseEpisodeDate(date: String): LocalDate? = runCatching { LocalDate.parse(date) }.getOrNull()

internal fun LibrarySnapshot.withRefreshedItem(item: MediaItem): LibrarySnapshot {
    val updated = copy(items = items + (item.key to item))
    val oldItem = items[item.key] ?: return updated
    val oldProgress = progress[item.key] ?: return updated
    val episodes = item.seasons.flatMap { it.episodes }
    val byAbsolute = episodes.mapNotNull { episode -> episode.absoluteNumber?.let { it to episode } }.toMap()
    val previous = oldItem.seasons.flatMap { it.episodes }
    if (item.key != LUO_XIAOHEI_KEY && byAbsolute.isEmpty()) return updated

    val renumbered = previous.any { it.absoluteNumber != null }
    val byTmdbId = episodes.mapNotNull { episode -> episode.tmdbId?.let { it to episode } }.toMap()
    val oldByKey = previous.associateBy { it.season to it.number }
    val newByKey = episodes.associateBy { it.season to it.number }
    val watchedBySeason = mutableMapOf<Int, MutableSet<Int>>()
    for ((season, numbers) in oldProgress.watchedBySeason) {
        for (number in numbers) {
            val oldEpisode = oldByKey[season to number]
            val target = if (item.key == LUO_XIAOHEI_KEY) {
                oldEpisode?.luoCanonicalNumber()?.let { newByKey[1 to it] }
            } else {
                oldEpisode?.tmdbId?.let(byTmdbId::get)
                    ?: if (!renumbered && season == 1) byAbsolute[number] else null
            }
            watchedBySeason.getOrPut(target?.season ?: season) { mutableSetOf() }.add(target?.number ?: number)
        }
    }
    return updated.copy(progress = progress + (item.key to oldProgress.copy(watchedBySeason = watchedBySeason)))
}
