package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.HARRY_POTTER_KEY
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.normalizeSpecialPremieres
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import java.time.ZoneId

private val gson = Gson()
private val libraryReader = GsonBuilder()
    .registerTypeAdapter(Entry::class.java, JsonDeserializer<Entry> { json, _, _ ->
        val entry = gson.fromJson(json, Entry::class.java)
        val legacy = json.asJsonObject
        val wasSaved = legacy.getAsJsonPrimitive("want")?.asBoolean == true ||
            legacy.getAsJsonPrimitive("liked")?.asBoolean == true
        if (wasSaved && !entry.dropped) entry.copy(tracked = true) else entry
    })
    .create()

internal fun encodeLibrarySnapshot(snapshot: LibrarySnapshot): String = gson.toJson(snapshot)

internal fun decodeLibrarySnapshot(json: String, deviceZone: ZoneId = ZoneId.systemDefault()): LibrarySnapshot? {
    val snapshot = libraryReader.fromJson(json, LibrarySnapshot::class.java) ?: return null
    val legacyItems = snapshot.items.filter { (key, item) -> key == "tmdb:${item.id}" }
    val migrated = if (legacyItems.isEmpty()) snapshot else migrateMediaKeys(snapshot, legacyItems)
    val luo = migrated.items[LUO_XIAOHEI_KEY]
    val normalized = luo?.let(::normalizeLuoEpisodes)
    val library = if (normalized != null && luo != normalized) migrated.withRefreshedItem(normalized) else migrated
    val harryPotter = library.items[HARRY_POTTER_KEY] ?: return library
    val corrected = normalizeSpecialPremieres(harryPotter, deviceZone)
    return if (harryPotter == corrected) library else library.withRefreshedItem(corrected)
}

private fun migrateMediaKeys(snapshot: LibrarySnapshot, legacyItems: Map<String, MediaItem>): LibrarySnapshot {

    val items = snapshot.items.toMutableMap()
    val entries = snapshot.entries.toMutableMap()
    val progress = snapshot.progress.toMutableMap()
    for ((oldKey, item) in legacyItems) {
        val newKey = tmdbMediaKey(item.id, item.kind)
        items.remove(oldKey)
        items.putIfAbsent(newKey, item.copy(key = newKey))
        entries.remove(oldKey)?.let { entries.putIfAbsent(newKey, it) }
        progress.remove(oldKey)?.let { progress.putIfAbsent(newKey, it) }
    }
    return LibrarySnapshot(items, entries, progress)
}
