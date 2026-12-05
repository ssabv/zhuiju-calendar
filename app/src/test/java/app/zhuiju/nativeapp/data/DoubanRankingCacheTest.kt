package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DoubanRankingCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun listCachePersistsOrderUntilOneHourExpiryThenRefetchesAndRematches() = runBlocking {
        val filesDir = temporaryFolder.newFolder()
        var now = 1_000L
        var fetchCount = 0
        var subjects = listOf(
            DoubanSubject("first", "First", null),
            DoubanSubject("second", "Second", null),
        )
        val subjectLoader: suspend (String) -> List<DoubanSubject> = {
            fetchCount++
            subjects
        }
        val tmdb = FakeTmdbRepository()
        val firstRepository = repository(filesDir, tmdb) { now }

        val first = firstRepository.load("collection", MediaKind.MOVIE, subjectLoader) { _, _ -> DoubanDetail() }
        assertEquals(listOf("tmdb:movie:1", "tmdb:movie:2"), first.items.map { it.key })

        subjects = listOf(
            DoubanSubject("second", "Second", null),
            DoubanSubject("third", "Third", null),
        )
        val reopenedRepository = repository(filesDir, tmdb) { now }
        val cached = reopenedRepository.load("collection", MediaKind.MOVIE, subjectLoader) { _, _ -> DoubanDetail() }
        assertEquals(first, cached)
        assertEquals(1, fetchCount)

        now += 60L * 60 * 1_000
        val refreshed = reopenedRepository.load("collection", MediaKind.MOVIE, subjectLoader) { _, _ -> DoubanDetail() }
        assertEquals(listOf("tmdb:movie:2", "tmdb:movie:3"), refreshed.items.map { it.key })
        assertEquals(2, fetchCount)
    }

    @Test
    fun failedListRefreshDoesNotReplaceOrExtendTheCachedResult() = runBlocking {
        val filesDir = temporaryFolder.newFolder()
        var now = 1_000L
        var fetchCount = 0
        val tmdb = FakeTmdbRepository()
        val repository = repository(filesDir, tmdb) { now }
        val initial = repository.load(
            "collection",
            MediaKind.MOVIE,
            subjectLoader = {
                fetchCount++
                listOf(DoubanSubject("first", "First", null))
            },
            detailLoader = { _, _ -> DoubanDetail() },
        )
        assertEquals(listOf("tmdb:movie:1"), initial.items.map { it.key })

        now += 60L * 60 * 1_000
        try {
            repository.load(
                "collection",
                MediaKind.MOVIE,
                subjectLoader = {
                    fetchCount++
                    throw IOException("temporary list failure")
                },
                detailLoader = { _, _ -> DoubanDetail() },
            )
            fail("Expected a failed list refresh")
        } catch (_: IOException) {
            Unit
        }

        val recovered = repository.load(
            "collection",
            MediaKind.MOVIE,
            subjectLoader = {
                fetchCount++
                listOf(DoubanSubject("second", "Second", null))
            },
            detailLoader = { _, _ -> DoubanDetail() },
        )
        assertEquals(listOf("tmdb:movie:2"), recovered.items.map { it.key })
        assertEquals(3, fetchCount)
    }

    private fun repository(filesDir: File, tmdb: TmdbRepository, nowMillis: () -> Long) =
        DoubanRankingRepository(filesDir, tmdb, nowMillis = nowMillis, retryDelayMillis = {})

    private class FakeTmdbRepository : TmdbRepository(directApiKey = "") {
        override suspend fun searchMovies(query: String, language: String): List<TmdbMatchCandidate> {
            val id = when (query) {
                "First" -> 1
                "Second" -> 2
                else -> 3
            }
            val item = MediaItem("tmdb:movie:$id", id, MediaKind.MOVIE, query)
            return listOf(TmdbMatchCandidate(item))
        }

        override suspend fun searchTv(query: String, language: String): List<TmdbMatchCandidate> = emptyList()
        override suspend fun fetchCredits(candidate: TmdbMatchCandidate): TmdbMatchCandidate = candidate
        override suspend fun fetchAlternativeTitles(candidate: TmdbMatchCandidate): TmdbMatchCandidate = candidate
    }
}
