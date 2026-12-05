package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubanRankingMatcherTest {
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
}