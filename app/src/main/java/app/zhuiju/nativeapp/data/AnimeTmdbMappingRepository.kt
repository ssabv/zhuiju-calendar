package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import app.zhuiju.nativeapp.domain.tmdbMediaKey
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.IOException
import java.io.Reader
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Request

internal class AnimeTmdbMappingRepository(cacheDir: File) {
    private val http = animeHttpClient.newBuilder()
        .cache(Cache(File(cacheDir, "anime-tmdb-http"), 12L * 1024 * 1024))
        .build()
    private val lock = Mutex()
    private var index: Map<Int, Set<AnimeTmdbTarget>>? = null
    private var refreshAfter = 0L

    suspend fun resolve(anime: MediaItem): MediaItem? {
        return resolveAll(listOf(anime)).firstOrNull()?.takeIf { it.key != anime.key }
    }

    suspend fun resolveAll(items: List<MediaItem>): List<MediaItem> {
        if (items.isEmpty()) return emptyList()
        val mappings = loadMappings()
        return items.map { item -> mapAnimeItem(item, mappings) ?: item }
    }

    private suspend fun loadMappings(): Map<Int, Set<AnimeTmdbTarget>> = lock.withLock {
        val previous = index
        if (previous != null && System.currentTimeMillis() < refreshAfter) return@withLock previous
        try {
            loadIndex(Request.Builder().url(MAPPING_URL).build()).also {
                index = it
                refreshAfter = System.currentTimeMillis() + INDEX_TTL
            }
        } catch (error: IOException) {
            refreshAfter = System.currentTimeMillis() + FALLBACK_TTL
            if (previous != null) return@withLock previous
            val cached = CacheControl.Builder().onlyIfCached().maxStale(7, TimeUnit.DAYS).build()
            try {
                loadIndex(Request.Builder().url(MAPPING_URL).cacheControl(cached).build()).also { index = it }
            } catch (_: IOException) {
                throw error
            }
        }
    }

    private suspend fun loadIndex(request: Request): Map<Int, Set<AnimeTmdbTarget>> =
        http.readAnimeResponse(request, "Fribb/anime-lists") { response ->
            val body = response.body ?: throw IOException("TMDB 映射数据为空。")
            readAnimeTmdbMappings(body.charStream()).also {
                if (it.isEmpty()) throw IOException("TMDB 映射数据为空。")
            }
        }

    private companion object {
        const val MAPPING_URL = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"
        const val INDEX_TTL = 24L * 60 * 60 * 1_000
        const val FALLBACK_TTL = 5L * 60 * 1_000
    }
}

internal data class AnimeTmdbTarget(val id: Int, val kind: MediaKind)

internal fun mapAnimeItem(
    anime: MediaItem,
    mappings: Map<Int, Set<AnimeTmdbTarget>>,
): MediaItem? {
    val targets = mappings[anime.id].orEmpty()
    val target = targets.filter { it.kind == anime.kind }.minByOrNull { it.id }
        ?: targets.minByOrNull { it.id }
        ?: return null
    return anime.copy(key = tmdbMediaKey(target.id, target.kind), id = target.id, kind = target.kind)
}

// Source: Fribb/anime-lists (ODbL). Read only the IDs needed for lookups.
internal fun readAnimeTmdbMappings(source: Reader): Map<Int, Set<AnimeTmdbTarget>> =
    JsonReader(source).use { reader ->
        val result = mutableMapOf<Int, MutableSet<AnimeTmdbTarget>>()
        reader.beginArray()
        while (reader.hasNext()) {
            var anilistId: Int? = null
            val targets = mutableSetOf<AnimeTmdbTarget>()
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "anilist_id" -> anilistId = reader.readPositiveId()
                    "themoviedb_id" -> reader.readTmdbTargets(targets)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (anilistId != null && targets.isNotEmpty()) {
                result.getOrPut(anilistId) { mutableSetOf() }.addAll(targets)
            }
        }
        reader.endArray()
        result
    }

private fun JsonReader.readTmdbTargets(targets: MutableSet<AnimeTmdbTarget>) {
    if (peek() != JsonToken.BEGIN_OBJECT) {
        skipValue()
        return
    }
    beginObject()
    while (hasNext()) {
        when (nextName()) {
            "tv" -> readPositiveId()?.let { targets.add(AnimeTmdbTarget(it, MediaKind.SHOW)) }
            "movie" -> {
                if (peek() == JsonToken.BEGIN_ARRAY) {
                    beginArray()
                    while (hasNext()) readPositiveId()?.let { targets.add(AnimeTmdbTarget(it, MediaKind.MOVIE)) }
                    endArray()
                } else {
                    skipValue()
                }
            }
            else -> skipValue()
        }
    }
    endObject()
}

private fun JsonReader.readPositiveId(): Int? {
    return when (peek()) {
        JsonToken.NUMBER, JsonToken.STRING -> nextString().toIntOrNull()?.takeIf { it > 0 }
        else -> {
            skipValue()
            null
        }
    }
}
