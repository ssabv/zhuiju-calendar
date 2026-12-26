package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaKind
import java.io.IOException
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ListRankingRepositoryTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val tv = """{"id":"18","mediaType":"tv","title":"剧集","posterPath":"/p.jpg","rating":8.4}"""
    private val film = """{"tmdbId":18,"mediaType":"movie","title":"电影"}"""
    private val anime = """{"sourceTitle":"番剧","tmdbId":1,"mediaType":"tv","year":"2026"}"""
    private val monthly = """{"lists":{"monthly":{"1":[$anime]}}}"""

    @Test
    fun anilistUpcomingReadsPreMatchedTitlesAndEnrichesWithoutOpeningDetails() = runBlocking {
        val source = ListRankingSource.ANILIST_UPCOMING
        val repository = ListRankingRepository(directory.root, enrich = { items ->
            items.map { it.copy(title = "TMDB 标题", posterUrl = "https://poster.test/tv.jpg", firstAirDate = "2022-01-01") }
        })
        val chart = repository.load(source) { url ->
            assertTrue(url.endsWith("/ssabv/zhuiju-anilist-rankings/main/data/anilist-upcoming.json"))
            """{"items":[
                {"rank":1,"anilistId":101,"tmdbId":201,"mediaType":"tv","title":"待播番剧","hasChineseTitle":true,"firstAirDate":"2027-01-01"},
                {"rank":2,"anilistId":102,"tmdbId":202,"mediaType":"movie","title":"番剧电影"},
                {"id":103,"mediaType":"tv","title":"未匹配"}
            ]}"""
        }.sections.single()
        assertEquals(listOf("待播番剧", "番剧电影"), chart.items.map { it.title })
        assertEquals(listOf("tmdb:tv:201", "tmdb:movie:202"), chart.items.map { it.key })

        val enriched = requireNotNull(repository.enrichSection(source, chart, setOf("tmdb:tv:201"))).single().items
        assertEquals("TMDB 标题", enriched.first().title)
        assertEquals("https://poster.test/tv.jpg", enriched.first().posterUrl)
        assertEquals("2027-01-01", enriched.first().firstAirDate)
        assertNull(enriched.last().posterUrl)
    }

    @Test
    fun adultItemsAreRemovedOnlyFromAniListUpcoming() = runBlocking {
        val adult = "tmdb:tv:202"
        val repository = ListRankingRepository(directory.root, adultKeys = { items ->
            items.filter { it.key == adult }.mapTo(mutableSetOf()) { it.key }
        })
        val feed = """{"items":[
            {"tmdbId":201,"mediaType":"tv","title":"保留"},
            {"tmdbId":202,"mediaType":"tv","title":"成人内容"}
        ]}"""

        val upcoming = repository.load(ListRankingSource.ANILIST_UPCOMING) { feed }
        val other = repository.load(ListRankingSource.ANIGAMER_HOT) {
            """{"lists":{"monthly":{"1":[
                {"tmdbId":201,"mediaType":"tv","title":"保留"},
                {"tmdbId":202,"mediaType":"tv","title":"成人内容"}
            ]}}}"""
        }

        assertEquals(listOf("tmdb:tv:201"), upcoming.sections.single().items.map { it.key })
        assertEquals(listOf("tmdb:tv:201", adult), other.sections.single().items.map { it.key })
    }

    @Test
    fun anilistUpcomingAcceptsAnEmptyPublishedFeedInsteadOfKeepingOldEntries() = runBlocking {
        val source = ListRankingSource.ANILIST_UPCOMING
        val repository = ListRankingRepository(directory.root)
        repository.load(source) { """{"items":[$anime]}""" }
        val result = repository.load(source, forceRefresh = true) { """{"items":[]}""" }
        assertTrue(result.sections.single().items.isEmpty())
        assertFalse(result.stale)
        assertEquals(result, ListRankingRepository(directory.root).cachedRankingList(source.cacheKey))
    }

    @Test
    fun anilistUpcomingKeepsTmdbTitleAndStoresChineseSeasonNumber() = runBlocking {
        val source = ListRankingSource.ANILIST_UPCOMING
        val repository = ListRankingRepository(directory.root, enrich = { items ->
            items.map { it.copy(title = "Frieren: Beyond Journey's End", posterUrl = "https://poster.test/frieren.jpg") }
        })
        val chart = repository.load(source) {
            """{"items":[{"tmdbId":209867,"mediaType":"tv","title":"Sousou no Frieren 3rd Season","season":"fall","seasonYear":2027}]}"""
        }.sections.single()

        val enriched = requireNotNull(repository.enrichSection(source, chart)).single().items.single()
        assertEquals("Frieren: Beyond Journey's End", enriched.title)
        assertEquals("第三季", enriched.seasonLabel)
        assertEquals("2027秋", enriched.upcomingSeasonLabel)
    }

    @Test
    fun anilistUpcomingReadsEnglishSeasonNumberFromDescription() = runBlocking {
        val chart = ListRankingRepository(directory.root).load(ListRankingSource.ANILIST_UPCOMING) {
            """{"items":[
                {"tmdbId":95479,"mediaType":"tv","title":"Jujutsu Kaisen: Shimetsu Kaiyuu - Kouhen",
                 "description":"The fourth season of Jujutsu Kaisen."}
            ]}"""
        }.sections.single()

        assertEquals("第四季", chart.items.single().seasonLabel)
    }

    @Test
    fun doubanPreservesSubchartsAndDeduplicatesWithinEachChart() = runBlocking {
        val result = ListRankingRepository(directory.root).load(ListRankingSource.DOUBAN_HOT) { url ->
            assertTrue(url.endsWith("/data/douban-hot.json"))
            """{"tv":[$tv,$tv],"tv_domestic":[$tv],"show_domestic":[$tv]}"""
        }
        assertEquals(listOf("热门剧集", "国产剧", "国内综艺"), result.sections.map { it.label })
        assertTrue(result.sections.all { it.items.single().key == "tmdb:tv:18" })
        val item = result.sections.first().items.single()
        assertEquals("https://image.tmdb.org/t/p/w500/p.jpg", item.posterUrl)
        assertEquals(8.4, item.rating!!, 0.001)
    }

    @Test
    fun upcomingShowsStaySeparateFromMoviesAndAniGamerSupportsBothKinds() = runBlocking {
        val repository = ListRankingRepository(directory.root)
        val shows = repository.load(ListRankingSource.DOUBAN_UPCOMING) { """{"items":[$film,$tv]}""" }
        assertEquals(MediaKind.SHOW, shows.sections.single().items.single().kind)
        val mixed = repository.load(ListRankingSource.ANIGAMER_HOT) { """{"lists":{"monthly":{"1":[$film,$tv,$film]}}}""" }
        assertEquals(listOf(MediaKind.MOVIE, MediaKind.SHOW), mixed.sections.single().items.map { it.kind })
    }

    @Test
    fun flixPatrolKeepsPlatformChartAndRankAndSkipsUnmatchedRows() = runBlocking {
        val repository = ListRankingRepository(directory.root)
        val result = repository.load(ListRankingSource.FLIX_US) { url ->
            assertTrue(url.endsWith("/data/flixpatrol/united-states.json"))
            """{"platforms":{
                "netflix":{"name":"Netflix","charts":{
                    "tv":[{"rank":2,"tmdbId":10,"title":"second","mediaType":"tv"},
                        {"rank":1,"tmdbId":9,"title":"First","tmdbTitle":"第一","mediaType":"tv"},
                        {"rank":3,"title":"no match","mediaType":"tv"}],
                    "movies":[$film],"kids_tv":[]}},
                "other":{"name":"Other","charts":{"overall":[$film,$tv],"amazon_channels":[$film]}}
            }}"""
        }
        val sections = result.sections.associateBy { it.group to it.label }
        assertEquals(4, sections.size)
        assertEquals(listOf("第一", "second"), sections.getValue("Netflix" to "剧集").items.map { it.title })
        assertEquals(2, sections.getValue("Other" to "综合").items.size)
        assertEquals(MediaKind.MOVIE, sections.getValue("Netflix" to "电影").items.single().kind)
        assertEquals(result, repository.load(ListRankingSource.FLIX_US) { error("unexpected network access") })
        assertNull(repository.cachedRankingList(ListRankingSource.FLIX_JP.cacheKey))
    }

    @Test
    fun aniGamerReadsNumberedPagesInOrderAndToleratesMissingMetadata() = runBlocking {
        val result = ListRankingRepository(directory.root).load(ListRankingSource.ANIGAMER_HOT) {
            """{"lists":{"monthly":{"10":[$tv],"1":[{"sn":"20","sourceTitle":"unmatched"},$anime],"2":[$film]},
                "yearly":{"1":[$anime]}},"filters":{"monthly":{"tags":{"冒險":{"1":[$anime]}}}}}"""
        }
        assertEquals(listOf("月人气", "年份榜", "冒險"), result.sections.map { it.label })
        val items = result.sections.first().items
        assertEquals(listOf("番剧", "电影", "剧集"), items.map { it.title })
        assertNull(items.first().posterUrl)
        assertEquals("2026", items.first().firstAirDate)
    }

    @Test
    fun aniGamerKeepsItemsBeyondTwentyAndOnlyEnrichesTheVisiblePosters() = runBlocking {
        val source = ListRankingSource.ANIGAMER_HOT
        val items = (1..30).joinToString(",") { id -> """{"tmdbId":$id,"mediaType":"tv","title":"番剧 $id"}""" }
        val requested = mutableListOf<Int>()
        val repository = ListRankingRepository(directory.root, enrich = { posters ->
            requested.addAll(posters.map { it.id })
            posters.map { it.copy(posterUrl = "https://poster.test/${it.id}.jpg") }
        })
        val chart = repository.load(source) { """{"lists":{"monthly":{"1":[$items]}}}""" }.sections.single()
        assertEquals((1..30).toList(), chart.items.map { it.id })
        val enriched = repository.enrichSection(source, chart, setOf("tmdb:tv:21", "tmdb:tv:22"))
        assertEquals(listOf(21, 22), requested)
        assertEquals(listOf(21, 22), enriched!!.single().items.filter { it.posterUrl != null }.map { it.id })
    }

    @Test
    fun onlySelectedMissingPostersAreFetchedAndCacheKeepsItsOriginalLifetime() = runBlocking {
        var now = 1_000L
        val source = ListRankingSource.ANIGAMER_HOT
        val requested = mutableListOf<String>()
        val repository = ListRankingRepository(directory.root, enrich = { items ->
            items.map { item ->
                requested.add(item.key)
                item.copy(posterUrl = "https://poster.test/${item.id}.jpg")
            }
        }) { now }
        val result = repository.load(source) {
            """{"lists":{"monthly":{"1":[$tv,$anime]},"yearly":{"1":[$anime,$film]}}}"""
        }
        assertTrue(requested.isEmpty())
        now += 24 * 60 * 60 * 1_000L - 1
        val updated = requireNotNull(repository.enrichSection(source, result.sections.first()))
        assertEquals(listOf("tmdb:tv:1"), requested)
        assertEquals(result.sections.first().items.first(), updated.first().items.first())
        assertEquals("https://poster.test/1.jpg", updated.first().items.last().posterUrl)
        assertEquals(updated.first().items.last(), updated.last().items.first())
        assertNull(updated.last().items.last().posterUrl)
        assertNull(repository.enrichSection(source, updated.first()))

        now++
        val reopened = ListRankingRepository(directory.root) { now }
        assertEquals(RankingResult(updated, stale = true), reopened.cachedRankingList(source.cacheKey))
        repository.enrichSection(source, updated.last())
        assertEquals(listOf("tmdb:tv:1", "tmdb:movie:18"), requested)
    }

    @Test
    fun forceRefreshKeepsAniGamerMetadataAlreadyFilledFromTmdb() = runBlocking {
        var enrichCalls = 0
        val source = ListRankingSource.ANIGAMER_HOT
        val repository = ListRankingRepository(directory.root, enrich = { items ->
            enrichCalls++
            items.map {
                it.copy(
                    title = "TMDB 标题",
                    posterUrl = "https://poster.test/${it.id}.jpg",
                    rating = 8.8,
                )
            }
        })
        val initial = repository.load(source) { monthly }
        repository.enrichSection(source, initial.sections.single())

        val refreshed = repository.load(source, forceRefresh = true) { monthly }
        val item = refreshed.sections.single().items.single()
        assertEquals("TMDB 标题", item.title)
        assertEquals("https://poster.test/1.jpg", item.posterUrl)
        assertEquals(8.8, item.rating!!, 0.001)
        assertNull(repository.enrichSection(source, refreshed.sections.single()))
        assertEquals(1, enrichCalls)
    }

    @Test
    fun posterResponseArrivingAfterRefreshCannotOverwriteNewerRanking() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repository = ListRankingRepository(directory.root, enrich = { items ->
            started.complete(Unit)
            release.await()
            items.map { it.copy(posterUrl = "https://poster.test/old.jpg") }
        })
        val source = ListRankingSource.ANIGAMER_HOT
        val initial = repository.load(source) { monthly }
        withTimeout(5_000) {
            val pending = async { repository.enrichSection(source, initial.sections.single()) }
            started.await()
            val refreshed = repository.load(source, forceRefresh = true) { monthly.replace("番剧", "新番") }
            release.complete(Unit)
            assertNull(pending.await())
            assertEquals(refreshed, repository.cachedRankingList(source.cacheKey))
            assertEquals(refreshed, ListRankingRepository(directory.root).cachedRankingList(source.cacheKey))
        }
    }

    @Test
    fun invalidOrEmptyResponsesTryTheNextMirrorOfTheSameFile() = runBlocking {
        val hosts = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val result = ListRankingRepository(directory.root).load(ListRankingSource.ANIGAMER_HOT) { url ->
            assertTrue(url.endsWith("/data/anigamer-hot.json"))
            val host = URL(url).host
            synchronized(hosts) {
                hosts += host
                if (hosts.size == 4) started.complete(Unit)
            }
            withTimeout(5_000) { started.await() }
            when (host) {
                "gh.dpik.top" -> throw IOException("offline")
                "gh-proxy.com" -> "<html>upstream error</html>"
                "hk.gh-proxy.com" -> """{"lists":{"monthly":{"1":[]}}}"""
                else -> monthly
            }
        }
        assertEquals(
            setOf("gh.dpik.top", "gh-proxy.com", "hk.gh-proxy.com", "edgeone.gh-proxy.com"),
            hosts.toSet(),
        )
        assertEquals("番剧", result.sections.single().items.single().title)
    }

    @Test
    fun firstUsableResponseCancelsSlowMirrors() = runBlocking {
        val waiting = AtomicInteger()
        val cancelled = AtomicInteger()
        val othersStarted = CompletableDeferred<Unit>()
        val result = withTimeout(5_000) {
            ListRankingRepository(directory.root).load(ListRankingSource.ANIGAMER_HOT) { url ->
                if (URL(url).host == "gh.dpik.top") {
                    othersStarted.await()
                    monthly
                } else {
                    try {
                        if (waiting.incrementAndGet() == 3) othersStarted.complete(Unit)
                        awaitCancellation()
                    } finally {
                        cancelled.incrementAndGet()
                    }
                }
            }
        }
        assertEquals("番剧", result.sections.single().items.single().title)
        assertEquals(3, cancelled.get())
    }

    @Test
    fun dayOldCacheSurvivesRestartAndOfflineRefreshWithoutExtendingExpiry() = runBlocking {
        var now = 1000L
        val source = ListRankingSource.ANIGAMER_HOT
        val first = ListRankingRepository(directory.root) { now }.load(source) { monthly }
        val reopened = ListRankingRepository(directory.root) { now }
        now += 24 * 60 * 60 * 1000L - 1
        assertEquals(first, reopened.load(source) { throw AssertionError("read before expiry") })
        val manual = reopened.load(source, forceRefresh = true) { throw IOException("offline") }
        assertEquals(first.copy(stale = true), manual)
        now++
        val expired = reopened.load(source) { throw IOException("offline") }
        assertEquals(first.copy(stale = true), expired)
        val retry = reopened.load(source) { monthly.replace("番剧", "更新") }
        assertFalse(retry.stale)
        assertEquals("更新", retry.sections.single().items.single().title)
    }

    @Test
    fun unavailableAniGamerDoesNotAffectDoubanAndCancellationStopsRetries() = runBlocking {
        val repository = ListRankingRepository(directory.root)
        val failure = runCatching { repository.load(ListRankingSource.ANIGAMER_HOT) { throw IOException() } }
        assertTrue(failure.exceptionOrNull() is IOException)
        val result = repository.load(ListRankingSource.DOUBAN_HOT) { """{"tv":[$tv]}""" }
        assertEquals("剧集", result.sections.single().items.single().title)
        val cancelled = withTimeout(5_000) {
            runCatching {
                repository.load(ListRankingSource.DOUBAN_HOT, forceRefresh = true) {
                    throw CancellationException("cancelled fetch")
                }
            }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals("cancelled fetch", cancelled.exceptionOrNull()?.message)
    }
}
