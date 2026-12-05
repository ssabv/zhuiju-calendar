package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Airing
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.effectiveAirings
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

internal data class CalendarSyncEvent(
    val key: String,
    val title: String,
    val description: String,
    val startMillis: Long,
    val endMillis: Long,
    val timeZoneId: String,
    val allDay: Boolean,
)

internal data class CalendarSyncPlan(
    val events: List<CalendarSyncEvent>,
    val staleKeys: Set<String>,
)

internal fun calendarEventKey(itemKey: String, season: Int, episode: Int): String =
    "$CALENDAR_EVENT_KEY_PREFIX$itemKey:s$season:e$episode"

internal fun calendarSyncPlan(
    snapshot: LibrarySnapshot,
    month: YearMonth,
    existingKeys: Set<String>,
    zoneId: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zoneId),
): CalendarSyncPlan {
    val events = snapshot.entries.asSequence()
        .filter { (_, entry) -> entry.tracked && !entry.dropped && entry.remind }
        .mapNotNull { (key, entry) -> snapshot.items[key]?.let { it to entry } }
        .flatMap { (item, entry) ->
            effectiveAirings(item, entry).asSequence()
                .filter { airing -> !airing.date.isBefore(today) }
                .filter { airing -> item.kind == MediaKind.MOVIE || YearMonth.from(airing.date) == month }
                .map { airing -> eventFor(item, airing, zoneId) }
        }
        .distinctBy { it.key }
        .sortedWith(compareBy<CalendarSyncEvent> { it.startMillis }.thenBy { it.key })
        .toList()
    val desiredKeys = events.mapTo(mutableSetOf()) { it.key }
    val managedKeys = existingKeys.filterTo(mutableSetOf()) { it.startsWith(CALENDAR_EVENT_KEY_PREFIX) }
    return CalendarSyncPlan(events, managedKeys - desiredKeys)
}

private fun eventFor(item: MediaItem, airing: Airing, zoneId: ZoneId): CalendarSyncEvent {
    val key = if (item.kind == MediaKind.MOVIE) {
        "$CALENDAR_EVENT_KEY_PREFIX${item.key}:release"
    } else {
        calendarEventKey(item.key, airing.season, airing.episode)
    }
    val time = airing.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val allDay = time == null
    val eventZone = if (allDay) ZoneId.of("UTC") else zoneId
    val start = airing.date.atTime(time ?: LocalTime.MIDNIGHT).atZone(eventZone).toInstant().toEpochMilli()
    val end = if (allDay) {
        airing.date.plusDays(1).atStartOfDay(eventZone).toInstant().toEpochMilli()
    } else {
        start + (airing.runtimeMinutes ?: 45).coerceAtLeast(1) * 60_000L
    }
    val description = buildString {
        append("追剧日历播出提醒")
        when {
            airing.dateConflict -> append("（播出日期待核对）")
            allDay && item.kind != MediaKind.MOVIE -> append("（播出时刻未定）")
            airing.estimated -> append("（播出时间为估算）")
            else -> Unit
        }
        append("\n追剧日历同步键:").append(key)
    }
    val eventTitle = if (item.kind == MediaKind.MOVIE) {
        item.title
    } else {
        "${item.title} · ${airing.episodeLabel}"
    }
    return CalendarSyncEvent(
        key = key,
        title = eventTitle,
        description = description,
        startMillis = start,
        endMillis = end,
        timeZoneId = eventZone.id,
        allDay = allDay,
    )
}

internal const val CALENDAR_EVENT_KEY_PREFIX = "zhuiju:"
