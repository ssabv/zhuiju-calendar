package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DoubanRankingMatcherTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun normalizationAppliesNfkcAndRemovesWhitespaceAndPunctuation() {
        assertEquals("abc剧集", normalizeRankingTitle("ＡＢＣ， 剧集！"))
    }

    @Test
    fun stripsSupportedSeasonMarkerSuffixes() {
        assertEquals("繁花", stripTvSeason("繁花（第三季）"))
        assertEquals("The Bear", stripTvSeason("The Bear Season 3"))
        assertEquals("Arcane", stripTvSeason("Arcane S03"))
        assertEquals("进击的巨人", stripTvSeason("进击的巨人 第2期"))
        assertEquals("Show", stripTvSeason("Show series 02"))
        assertEquals("Show", stripTvSeason("Show シーズン12"))
        assertEquals("Show", stripTvSeason("Show 시즌2"))
        assertEquals("Show", stripTvSeason("Show 第三部"))
        assertEquals("Show", stripTvSeason("Show S2 - "))
        assertTrue(hasTvSeason("Show series 02"))
        assertTrue(hasTvSeason("Show シーズン12"))
        assertTrue(hasTvSeason("Show 시즌2"))
        assertTrue(!hasTvSeason("Show season"))
    }

    @Test
    fun exactAndRootTitlesReceiveTheSpecifiedScores() {
        assertEquals(TitleMatchScore(100), scoreRankingTitles("沙丘：第二部", "沙丘 第二部", MediaKind.MOVIE))
        assertEquals(TitleMatchScore(96, seriesRootMatch = true), scoreRankingTitles("流人", "流人", MediaKind.SHOW))
        assertEquals(
            TitleMatchScore(96, seriesRootMatch = true),
            scoreRankingTitles("The Bear Season 3", "The Bear", MediaKind.SHOW),
        )
        // Both sides carry a season marker and the root key matches exactly -> 99.
        assertEquals(
            TitleMatchScore(99, seriesRootMatch = true),
            scoreRankingTitleSets(listOf("X 第三季"), listOf("X Season 3", "X"), MediaKind.SHOW),
        )
    }

    @Test
    fun substringAndSimilarityUseConfiguredTiers() {
        assertEquals(90, scoreRankingTitles("TheAmazingFilm", "AmazingFilm", MediaKind.MOVIE).score)
        assertEquals(96, scoreRankingTitles("a".repeat(99) + "b", "a".repeat(100), MediaKind.MOVIE).score)
        assertEquals(92, scoreRankingTitles("a".repeat(96) + "b".repeat(4), "a".repeat(96) + "c".repeat(4), MediaKind.MOVIE).score)
        assertEquals(87, scoreRankingTitles("a".repeat(91) + "b".repeat(9), "a".repeat(91) + "c".repeat(9), MediaKind.MOVIE).score)
        assertEquals(0, scoreRankingTitles("a".repeat(90) + "b".repeat(10), "a".repeat(90) + "c".repeat(10), MediaKind.MOVIE).score)
    }

    @Test
    fun yearAdjustmentsAreSoftExceptForNonRootTitlesMoreThanOneYearApart() {
        val exact = TitleMatchScore(100)
        assertEquals(105, applyRankingYear(exact, 2025, 2025))
        assertEquals(93, applyRankingYear(exact, 2025, 2024))
        assertNull(applyRankingYear(exact, 2025, 2022))
        assertEquals(100, applyRankingYear(exact, 2025, 2022, strongMatch = true))
        assertEquals(100, applyRankingYear(exact, 2025, null))
    }

    @Test
    fun strongCrossYearExactMovieMatchIsNotEliminated() {
        val exactMovieMatch = scoreRankingTitles("Same film", "Same film", MediaKind.MOVIE)
        assertEquals(100, exactMovieMatch.score)
        assertEquals(100, applyRankingYear(exactMovieMatch, 2025, 2020, strongMatch = true))
    }

    @Test
    fun seriesRootMatchIsNotEliminatedOrPenalizedForDifferentYear() {
        val score = TitleMatchScore(96, seriesRootMatch = true)
        assertEquals(96, applyRankingYear(score, 2025, 2020))
        assertTrue(score.seriesRootMatch)
    }

    @Test
    fun sourceTitlesAndTvQueryRootsAreDeduplicatedAndCappedAtFive() {
        val source = rankingSourceTitles(
            itemTitle = "List title",
            detailTitle = "Detail title",
            originalTitle = "Original",
            aliases = listOf("detail title", "Alias"),
        )
        assertEquals(listOf("List title", "Detail title", "Original", "Alias"), source)
        assertEquals(
            listOf("Show Season 2", "Show", "Other Season 1", "Other", "Third"),
            rankingQueryTitles(listOf("Show Season 2", "Other Season 1", "Third", "Fourth"), MediaKind.SHOW),
        )
    }

    @Test
    fun closeHighConfidenceCandidatesPickTheTopScore() {
        val first = candidate(1, "同名剧集")
        val second = candidate(2, "同名剧集")
        val result = chooseRankingCandidate(
            listOf(ScoredTmdbCandidate(first, 100), ScoredTmdbCandidate(second, 99)),
        )
        assertSame(first, result)
    }

    @Test
    fun topCandidateIsChosenWithoutCreditEvidenceTieBreaking() {
        val first = candidate(1, "同名剧集", actors = setOf("演员甲"))
        val second = candidate(2, "同名剧集", actors = setOf("演员乙"))
        val result = chooseRankingCandidate(
            listOf(ScoredTmdbCandidate(first, 100), ScoredTmdbCandidate(second, 99)),
        )
        assertSame(first, result)
    }

    @Test
    fun topCandidateIsChosenWithoutAliasEvidenceTieBreaking() {
        val first = candidate(1, "同名剧集", aliases = listOf("特别名称"))
        val second = candidate(2, "同名剧集", aliases = listOf("别名"))
        val result = chooseRankingCandidate(
            listOf(ScoredTmdbCandidate(first, 100), ScoredTmdbCandidate(second, 99)),
        )
        assertSame(first, result)
    }

    @Test
    fun rankingSearchRetriesWithExponentialBackoff() = runBlocking {
        val tmdb = FakeTmdbRepository()
        val delays = mutableListOf<Long>()
        var transientFailures = 0
        tmdb.searchHandler = { query, language, _ ->
            if (query == "Retry" && language == "zh-CN" && transientFailures++ < 3) {
                throw UnknownHostException("temporary DNS failure")
            }
            listOf(mediaCandidate(1, query))
        }
        val repository = DoubanRankingRepository(
            temporaryFolder.newFolder(),
            tmdb,
            retryDelayMillis = { delays += it },
        )

        val result = repository.loadSubjects(
            listOf(DoubanSubject("retry", "Retry", null)),
            MediaKind.MOVIE,
        ) { _, _ -> DoubanDetail() }

        assertEquals(listOf(1_000L, 2_000L, 4_000L), delays)
        assertEquals(4, tmdb.searchCalls.count { it.first == "Retry" && it.second == "zh-CN" })
        assertEquals(1, tmdb.searchCalls.count { it.first == "Retry" && it.second == "en-US" })
        assertEquals(listOf("tmdb:movie:1"), result.map { it.key })
    }

    @Test
    fun rankingSearchHonorsTheRetryAfterDelay() = runBlocking {
        val delays = mutableListOf<Long>()
        var rateLimited = false
        val tmdb = FakeTmdbRepository().apply {
            searchHandler = { query, language, _ ->
                if (language == "zh-CN" && !rateLimited) {
                    rateLimited = true
                    throw TmdbRateLimitException("Too many requests", 21_000L)
                }
                listOf(mediaCandidate(1, query))
            }
        }
        val repository = DoubanRankingRepository(temporaryFolder.newFolder(), tmdb, retryDelayMillis = { delays += it })

        val result = repository.loadSubjects(listOf(DoubanSubject("retry", "Retry", null)), MediaKind.MOVIE) { _, _ ->
            DoubanDetail()
        }

        assertEquals(listOf(21_000L), delays)
        assertEquals(listOf("tmdb:movie:1"), result.map { it.key })
    }

    @Test
    fun failedDetailDoesNotCacheAnUnmatchedSubject() = runBlocking {
        val tmdb = FakeTmdbRepository().apply {
            searchHandler = { query, _, _ ->
                if (query == "Matching alias") listOf(mediaCandidate(1, query)) else emptyList()
            }
        }
        val repository = DoubanRankingRepository(temporaryFolder.newFolder(), tmdb)
        val subjects = listOf(DoubanSubject("retry", "Original title", null))

        assertThrows(IOException::class.java) {
            runBlocking {
                repository.loadSubjects(subjects, MediaKind.MOVIE) { _, _ -> throw IOException("Temporary error") }
            }
        }

        val result = repository.loadSubjects(subjects, MediaKind.MOVIE) { _, _ ->
            DoubanDetail(aliases = listOf("Matching alias"))
        }
        assertEquals(listOf("tmdb:movie:1"), result.map { it.key })
    }

    @Test
    fun failedSubjectIsSkippedAndNotCachedWhileOtherSubjectsLoad() = runBlocking {
        val tmdb = FakeTmdbRepository()
        var failBrokenSubject = true
        tmdb.searchHandler = { query, _, _ ->
            if (query == "Broken" && failBrokenSubject) throw IOException("temporary network failure")
            listOf(mediaCandidate(if (query == "Broken") 1 else 2, query))
        }
        val repository = DoubanRankingRepository(
            temporaryFolder.newFolder(),
            tmdb,
            retryDelayMillis = {},
        )
        val subjects = listOf(
            DoubanSubject("broken", "Broken", null),
            DoubanSubject("good", "Good", null),
        )

        val firstResult = repository.loadSubjects(subjects, MediaKind.MOVIE) { _, _ -> DoubanDetail() }

        assertEquals(listOf("tmdb:movie:2"), firstResult.map { it.key })
        assertEquals(8, tmdb.searchCalls.count { it.first == "Broken" })
        assertEquals(2, tmdb.searchCalls.count { it.first == "Good" })

        failBrokenSubject = false
        val secondResult = repository.loadSubjects(subjects, MediaKind.MOVIE) { _, _ -> DoubanDetail() }

        assertEquals(listOf("tmdb:movie:1", "tmdb:movie:2"), secondResult.map { it.key })
        assertEquals(10, tmdb.searchCalls.count { it.first == "Broken" })
        assertEquals(2, tmdb.searchCalls.count { it.first == "Good" })
    }

    @Test
    fun subjectMatchingIsBoundedAndResultsKeepSourceOrder() = runBlocking {
        val tmdb = FakeTmdbRepository().apply {
            searchHandler = { query, _, _ ->
                val id = query.substringAfterLast(" ").toInt() + 1
                delay(((11 - id).coerceAtLeast(0) * 2).toLong())
                listOf(mediaCandidate(id, query))
            }
        }
        val activeDetails = AtomicInteger()
        val peakDetails = AtomicInteger()
        val subjects = (0 until 12).map { DoubanSubject(it.toString(), "Subject $it", null) }
        val repository = DoubanRankingRepository(temporaryFolder.newFolder(), tmdb, retryDelayMillis = {})

        val result = repository.loadSubjects(subjects, MediaKind.MOVIE) { id, _ ->
            val active = activeDetails.incrementAndGet()
            peakDetails.updateAndGet { maxOf(it, active) }
            try {
                delay(((11 - id.toInt()).coerceAtLeast(0) * 2).toLong())
                DoubanDetail()
            } finally {
                activeDetails.decrementAndGet()
            }
        }

        assertEquals((1..12).map { "tmdb:movie:$it" }, result.map { it.key })
        assertTrue("Subjects should be processed concurrently", peakDetails.get() > 1)
        assertTrue("Douban detail concurrency must not exceed six", peakDetails.get() <= 6)
    }

    @Test
    fun titleLanguageSearchesRunConcurrentlyAndPreserveQueryOrder() = runBlocking {
        val tmdb = FakeTmdbRepository()
        val activeSearches = AtomicInteger()
        val peakSearches = AtomicInteger()
        val queryOrder = listOf("First", "Second", "Third", "Fourth")
        tmdb.searchHandler = { query, language, _ ->
            val active = activeSearches.incrementAndGet()
            peakSearches.updateAndGet { maxOf(it, active) }
            try {
                delay(if (query == "First" && language == "zh-CN") 60L else 1L)
                val id = 1 + queryOrder.indexOf(query) * 2 + if (language == "en-US") 1 else 0
                listOf(mediaCandidate(id, "First"))
            } finally {
                activeSearches.decrementAndGet()
            }
        }
        val repository = DoubanRankingRepository(temporaryFolder.newFolder(), tmdb, retryDelayMillis = {})

        val result = repository.loadSubjects(
            listOf(DoubanSubject("first", "First", null)),
            MediaKind.MOVIE,
        ) { _, _ -> DoubanDetail(title = "Second", originalTitle = "Third", aliases = listOf("Fourth")) }

        assertTrue("Title/language searches should overlap", peakSearches.get() > 1)
        assertEquals(8, tmdb.searchCalls.size)
        assertEquals(listOf("tmdb:movie:1"), result.map { it.key })
    }

    @Test
    fun loadThrowsWhenEverySubjectFails() {
        val tmdb = FakeTmdbRepository().apply {
            searchHandler = { _, _, _ -> throw IOException("network unavailable") }
        }
        val repository = DoubanRankingRepository(
            temporaryFolder.newFolder(),
            tmdb,
            retryDelayMillis = {},
        )

        val error = assertThrows(IOException::class.java) {
            runBlocking {
                repository.loadSubjects(
                    listOf(DoubanSubject("broken", "Broken", null)),
                    MediaKind.MOVIE,
                ) { _, _ -> DoubanDetail() }
            }
        }

        assertTrue(error.message.orEmpty().contains("network unavailable"))
        assertEquals(8, tmdb.searchCalls.size)
    }

    @Test
    fun cancellationIsNotSwallowedByRankingSearch() {
        val cancellation = CancellationException("cancel ranking load")
        val tmdb = FakeTmdbRepository().apply {
            searchHandler = { _, _, _ -> throw cancellation }
        }
        val repository = DoubanRankingRepository(
            temporaryFolder.newFolder(),
            tmdb,
            retryDelayMillis = {},
        )

        assertThrows(CancellationException::class.java) {
            runBlocking {
                repository.loadSubjects(
                    listOf(DoubanSubject("cancelled", "Cancelled", null)),
                    MediaKind.MOVIE,
                ) { _, _ -> DoubanDetail() }
            }
        }
        assertTrue(tmdb.searchCalls.size in 1..2)
    }

    private fun candidate(
        id: Int,
        title: String,
        aliases: List<String> = emptyList(),
        actors: Set<String> = emptySet(),
    ) = TmdbMatchCandidate(
        item = MediaItem("tmdb:tv:$id", id, MediaKind.SHOW, title),
        aliases = aliases,
        actors = actors,
    )

    private fun mediaCandidate(id: Int, title: String) = TmdbMatchCandidate(
        item = MediaItem("tmdb:movie:$id", id, MediaKind.MOVIE, title),
    )

    private class FakeTmdbRepository : TmdbRepository() {
        val searchCalls = CopyOnWriteArrayList<Triple<String, String, MediaKind>>()
        var searchHandler: suspend (String, String, MediaKind) -> List<TmdbMatchCandidate> = { _, _, _ -> emptyList() }

        override suspend fun searchMovies(query: String, language: String): List<TmdbMatchCandidate> =
            search(query, language, MediaKind.MOVIE)

        override suspend fun searchTv(query: String, language: String): List<TmdbMatchCandidate> =
            search(query, language, MediaKind.SHOW)

        override suspend fun fetchCredits(candidate: TmdbMatchCandidate): TmdbMatchCandidate = candidate

        override suspend fun fetchAlternativeTitles(candidate: TmdbMatchCandidate): TmdbMatchCandidate = candidate

        private suspend fun search(query: String, language: String, kind: MediaKind): List<TmdbMatchCandidate> {
            searchCalls += Triple(query, language, kind)
            return searchHandler(query, language, kind)
        }
    }
}
