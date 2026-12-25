package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaKind
import java.io.IOException
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
    fun domesticSourcesLoadIndependentlyAndKeepTheirSubcharts() = runBlocking {
        val repository = ListRankingRepository(directory.root)
        val requests = mutableListOf<String>()
        suspend fun load(source: ListRankingSource, body: String) = repository.load(source) { url ->
            synchronized(requests) { requests += url.substringAfter("/data/") }
            body
        }.sections

        val guduo = load(ListRankingSource.GUDUO_HOT, """{"categories":{"剧集":[$tv,$tv],"电影":[$film]}}""")
        assertEquals(listOf("guduo-hot.json"), requests.distinct())
        assertEquals(listOf("剧集", "电影"), guduo.map { it.label })
        assertEquals(listOf("tmdb:tv:18", "tmdb:movie:18"), guduo.map { it.items.single().key })
        assertEquals("https://image.tmdb.org/t/p/w500/p.jpg", guduo.first().items.single().posterUrl)
        assertEquals(8.4, guduo.first().items.single().rating!!, 0.001)

        val douban = load(ListRankingSource.DOUBAN_HOT, """{"tv":[$tv],"show_domestic":[$tv]}""")
        assertEquals(listOf("热门剧集", "国内综艺"), douban.map { it.label })
        val mango = load(ListRankingSource.MGTV_HOT, """{"tv":[$tv],"show":[$tv]}""")
        assertEquals(listOf("剧集", "综艺"), mango.map { it.label })
        val theaters = load(
            ListRankingSource.THEATER,
            """{"last_updated":"date","甲":{"aired":[$tv],"upcoming":[$tv]},"乙":{"aired":[$tv],"upcoming":[]}}""",
        )
        assertEquals(setOf("甲已开播", "甲即将开播", "乙已开播"), theaters.map { it.group + it.label }.toSet())
        val teasers = load(
            ListRankingSource.QQ_TEASER,
            """{"channels":{"tv":[$tv],"movie":[{"tmdbId":5,"mediaType":"movie","displayTitle":"影片","teaser":"看点","genre":"冒险"}],"variety":[$tv],"anime":[$tv]}}""",
        )
        assertEquals(listOf("剧集", "电影", "综艺", "动漫"), teasers.map { it.label })
        val teaser = teasers[1].items.single()
        assertEquals("看点", teaser.summary)
        assertEquals(listOf("冒险"), teaser.genres)
        assertEquals(
            listOf("guduo-hot.json", "douban-hot.json", "mgtv-hot.json", "theater-data.json", "qq-teaser.json"),
            requests.distinct(),
        )
    }

    @Test
    fun upcomingShowsStaySeparateFromMoviesAndBangumiSupportsBothKinds() = runBlocking {
        val repository = ListRankingRepository(directory.root)
        val shows = repository.load(ListRankingSource.DOUBAN_UPCOMING) { """{"items":[$film,$tv]}""" }
        assertEquals(MediaKind.SHOW, shows.sections.single().items.single().kind)
        val mixed = repository.load(ListRankingSource.BANGUMI_HOT) { """{"hot_anime":[$film,$tv,$film]}""" }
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
    fun unavailableAniGamerDoesNotAffectBangumiAndCancellationStopsRetries() = runBlocking {
        val repository = ListRankingRepository(directory.root)
        val failure = runCatching { repository.load(ListRankingSource.ANIGAMER_HOT) { throw IOException() } }
        assertTrue(failure.exceptionOrNull() is IOException)
        val result = repository.load(ListRankingSource.BANGUMI_HOT) { """{"hot_anime":[$tv]}""" }
        assertEquals("剧集", result.sections.single().items.single().title)
        val cancelled = withTimeout(5_000) {
            runCatching {
                repository.load(ListRankingSource.BANGUMI_HOT, forceRefresh = true) {
                    throw CancellationException("cancelled fetch")
                }
            }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals("cancelled fetch", cancelled.exceptionOrNull()?.message)
    }
}
