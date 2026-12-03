package app.zhuiju.nativeapp.data

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import java.time.YearMonth

internal class SystemCalendarSync(private val context: Context) {
    private val resolver = context.contentResolver
    private val calendarName = "追剧日历"
    private val accountName = "${context.packageName}.zhuiju"

    fun sync(snapshot: LibrarySnapshot, month: YearMonth = YearMonth.now()) {
        check(hasCalendarPermissions(context)) { "Calendar permissions are required" }
        val calendarId = ensureCalendar()
        val eventUri = syncAdapterUri(CalendarContract.Events.CONTENT_URI)
        val reminderUri = syncAdapterUri(CalendarContract.Reminders.CONTENT_URI)
        val existing = queryEvents(eventUri, calendarId)
        val groupedEvents = existing.groupBy { it.key }
        val plan = calendarSyncPlan(snapshot, month, groupedEvents.keys)
        val reminders = queryReminders(reminderUri).groupBy { it.eventId }
        val operations = ArrayList<ContentProviderOperation>()

        groupedEvents.forEach { (key, events) ->
            if (key !in plan.staleKeys) {
                events.drop(1).forEach { operations += deleteEvent(eventUri, it.id) }
            }
        }
        plan.staleKeys.forEach { key ->
            groupedEvents[key].orEmpty().forEach { operations += deleteEvent(eventUri, it.id) }
        }
        plan.events.forEach { desired ->
            val existingEvent = groupedEvents[desired.key]?.firstOrNull()
            if (existingEvent == null) {
                val insertIndex = operations.size
                operations += ContentProviderOperation.newInsert(eventUri)
                    .withValues(eventValues(calendarId, desired))
                    .build()
                if (!desired.allDay) {
                    operations += ContentProviderOperation.newInsert(reminderUri)
                        .withValue(CalendarContract.Reminders.MINUTES, REMINDER_MINUTES)
                        .withValue(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                        .withValueBackReference(CalendarContract.Reminders.EVENT_ID, insertIndex)
                        .build()
                }
            } else {
                val update = needsUpdate(existingEvent, desired)
                if (update) {
                    operations += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(eventUri, existingEvent.id))
                        .withValues(eventValues(calendarId, desired))
                        .build()
                }
                val eventReminders = reminders[existingEvent.id].orEmpty()
                val hasReminder = eventReminders.any {
                    it.minutes == REMINDER_MINUTES && it.method == CalendarContract.Reminders.METHOD_ALERT
                }
                if (desired.allDay || !hasReminder) {
                    eventReminders.forEach { reminder ->
                        operations += ContentProviderOperation.newDelete(ContentUris.withAppendedId(reminderUri, reminder.id)).build()
                    }
                }
                if (!desired.allDay && !hasReminder) {
                    if (!update) {
                        operations += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(eventUri, existingEvent.id))
                            .withValue(CalendarContract.Events.HAS_ALARM, 1)
                            .build()
                    }
                    operations += ContentProviderOperation.newInsert(reminderUri)
                        .withValue(CalendarContract.Reminders.EVENT_ID, existingEvent.id)
                        .withValue(CalendarContract.Reminders.MINUTES, REMINDER_MINUTES)
                        .withValue(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                        .build()
                }
            }
        }
        if (operations.isNotEmpty()) resolver.applyBatch(CalendarContract.AUTHORITY, operations)
    }

    private fun ensureCalendar(): Long {
        val uri = syncAdapterUri(CalendarContract.Calendars.CONTENT_URI)
        resolver.query(
            uri,
            arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND " +
                "${CalendarContract.Calendars.ACCOUNT_TYPE} = ? AND " +
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} = ?",
            arrayOf(accountName, CalendarContract.ACCOUNT_TYPE_LOCAL, calendarName),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, calendarName)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, calendarName)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, accountName)
            put(CalendarContract.Calendars.CALENDAR_COLOR, CALENDAR_COLOR)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        }
        val created = resolver.insert(uri, values) ?: error("System calendar could not be created")
        return ContentUris.parseId(created)
    }

    private fun queryEvents(uri: android.net.Uri, calendarId: Long): List<ExistingEvent> {
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.SYNC_DATA1,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_TIMEZONE,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.HAS_ALARM,
        )
        return resolver.query(
            uri,
            projection,
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.SYNC_DATA1} LIKE ?",
            arrayOf(calendarId.toString(), "$CALENDAR_EVENT_KEY_PREFIX%"),
            null,
        )?.use { cursor ->
            val rows = ArrayList<ExistingEvent>(cursor.count)
            while (cursor.moveToNext()) rows += cursor.toExistingEvent()
            rows
        }.orEmpty()
    }

    private fun queryReminders(uri: android.net.Uri): List<ExistingReminder> {
        val projection = arrayOf(
            CalendarContract.Reminders._ID,
            CalendarContract.Reminders.EVENT_ID,
            CalendarContract.Reminders.MINUTES,
            CalendarContract.Reminders.METHOD,
        )
        return resolver.query(uri, projection, null, null, null)?.use { cursor ->
            val rows = ArrayList<ExistingReminder>(cursor.count)
            while (cursor.moveToNext()) {
                rows += ExistingReminder(
                    id = cursor.getLong(0),
                    eventId = cursor.getLong(1),
                    minutes = cursor.getInt(2),
                    method = cursor.getInt(3),
                )
            }
            rows
        }.orEmpty()
    }

    private fun deleteEvent(uri: android.net.Uri, id: Long) =
        ContentProviderOperation.newDelete(ContentUris.withAppendedId(uri, id)).build()

    private fun eventValues(calendarId: Long, event: CalendarSyncEvent) = ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.TITLE, event.title)
        put(CalendarContract.Events.DESCRIPTION, event.description)
        put(CalendarContract.Events.DTSTART, event.startMillis)
        put(CalendarContract.Events.DTEND, event.endMillis)
        put(CalendarContract.Events.EVENT_TIMEZONE, event.timeZoneId)
        put(CalendarContract.Events.ALL_DAY, if (event.allDay) 1 else 0)
        put(CalendarContract.Events.HAS_ALARM, if (event.allDay) 0 else 1)
        put(CalendarContract.Events.SYNC_DATA1, event.key)
    }

    private fun needsUpdate(existing: ExistingEvent, desired: CalendarSyncEvent): Boolean =
        existing.title != desired.title ||
            existing.description != desired.description ||
            existing.startMillis != desired.startMillis ||
            existing.endMillis != desired.endMillis ||
            existing.timeZoneId != desired.timeZoneId ||
            existing.allDay != (if (desired.allDay) 1 else 0) ||
            existing.hasAlarm != (if (desired.allDay) 0 else 1)

    private fun syncAdapterUri(uri: android.net.Uri) = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun Cursor.toExistingEvent() = ExistingEvent(
        id = getLong(0),
        key = getString(1),
        title = getString(2),
        description = getString(3),
        startMillis = getLong(4),
        endMillis = getLong(5),
        timeZoneId = getString(6),
        allDay = getInt(7),
        hasAlarm = getInt(8),
    )

    private data class ExistingEvent(
        val id: Long,
        val key: String,
        val title: String?,
        val description: String?,
        val startMillis: Long,
        val endMillis: Long,
        val timeZoneId: String?,
        val allDay: Int,
        val hasAlarm: Int,
    )

    private data class ExistingReminder(val id: Long, val eventId: Long, val minutes: Int, val method: Int)

    private companion object {
        const val REMINDER_MINUTES = 15
        const val CALENDAR_COLOR = 0xFF9277E3.toInt()
    }
}

internal fun hasCalendarPermissions(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
