package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.Entry
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer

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

internal fun decodeLibrarySnapshot(json: String): LibrarySnapshot? {
    val snapshot = libraryReader.fromJson(json, LibrarySnapshot::class.java) ?: return null
    val legacyItems = snapshot.items.filter { (key, item) -> key == "tmdb:${item.id}" }
    val migrated = if (legacyItems.isEmpty()) snapshot else migrateMediaKeys(snapshot, legacyItems)
    val luo = migrated.items[LUO_XIAOHEI_KEY] ?: return migrated
    val normalized = normalizeLuoEpisodes(luo)
    return if (luo == normalized) migrated else migrated.withRefreshedItem(normalized)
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
