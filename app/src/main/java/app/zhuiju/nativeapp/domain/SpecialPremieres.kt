package app.zhuiju.nativeapp.domain

import java.time.Instant
import java.time.ZoneId

// HBO Max released both episodes simultaneously, outside HBO's Sunday night slot.
// https://www.harrypotter.com/news/the-exact-time-the-hbo-original-harry-potter-television-series-premieres-around-the-world
internal const val HARRY_POTTER_KEY = "tmdb:tv:224377"
private val harryPotterPremiere = Instant.parse("2026-12-25T08:00:00Z")

/** Recompute from the announced instant even when the cache holds a date shifted by an old estimate. */
internal fun normalizeSpecialPremieres(item: MediaItem, deviceZone: ZoneId): MediaItem {
    if (item.key != HARRY_POTTER_KEY || item.kind != MediaKind.SHOW) return item
    val local = harryPotterPremiere.atZone(deviceZone)
    val seasons = item.seasons.map { season ->
        if (season.number != 1) return@map season
        season.copy(episodes = season.episodes.map { episode ->
            if (episode.number in 1..2) {
                episode.copy(
                    airDate = local.toLocalDate().toString(),
                    airTime = local.toLocalTime().toString(),
                    airTimeConfirmed = true,
                    dateConflict = false,
                )
            } else episode
        })
    }
    return item.copy(seasons = seasons)
}
