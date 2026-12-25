package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbRepositoryErrorTest {
    @Test
    fun emptyOrMissingHttpErrorBodyUsesReadableFallback() {
        assertEquals("TMDB 请求失败 (503)", tmdbErrorMessage(503, null))
        assertEquals("TMDB 请求失败 (503)", tmdbErrorMessage(503, "  "))
    }

    @Test
    fun structuredAndPlainTextErrorsArePreserved() {
        assertEquals("Invalid API key", tmdbErrorMessage(401, "response", "Invalid API key"))
        assertEquals("Service Unavailable", tmdbErrorMessage(503, "  Service Unavailable  "))
    }

    @Test
    fun defaultConfigurationTriesTmdbDirectly() = runBlocking {
        val connections = mutableListOf<TestConnection>()
        val repository = object : TmdbRepository(baseUrl = "https://relay.test/tmdb", accessToken = "") {
            override fun openConnection(url: URL): HttpURLConnection =
                TestConnection(url, 200, "{\"results\":[]}").also { connections.add(it) }
        }

        repository.searchMovies("Example")

        val direct = connections.single()
        assertEquals("api.tmdb.org", direct.url.host)
        assertTrue(
            direct.url.query.orEmpty().split('&').any { it.startsWith("api_key=") } ||
                direct.getRequestProperty("Authorization")?.startsWith("Bearer ") == true,
        )
    }

    @Test
    fun incompletePosterMetadataPreservesTheChartTitleAndScore() = runBlocking {
        val requests = mutableListOf<String>()
        val repository = object : TmdbRepository(baseUrl = "https://relay.test/tmdb", directApiKey = "") {
            override fun openConnection(url: URL): HttpURLConnection {
                requests += url.path
                return TestConnection(url, 200, """{"id":1,"poster_path":"/new.jpg","vote_average":0}""")
            }
        }
        val missing = MediaItem("tmdb:tv:1", 1, MediaKind.SHOW, "动画", rating = 8.7)
        val complete = MediaItem("tmdb:movie:1", 1, MediaKind.MOVIE, "电影", posterUrl = "https://poster.test/a.jpg")
        val items = repository.enrichMissingPosters(listOf(missing, complete, missing))
        assertEquals(listOf("/tmdb/tv/1"), requests)
        assertEquals(missing.title, items.first().title)
        assertEquals(missing.rating, items.first().rating)
        assertEquals("https://image.tmdb.org/t/p/w500/new.jpg", items.first().posterUrl)
        assertEquals(complete, items[1])
        assertEquals(items.first(), items.last())
    }

    @Test
    fun malformedDirectJsonFallsBackToTheRelay() = runBlocking {
        val hosts = mutableListOf<String>()
        val repository = object : TmdbRepository(
            baseUrl = "https://relay.test/tmdb",
            accessToken = "",
            directBaseUrl = "https://direct.test/3",
            directApiKey = "a1b2".repeat(8),
        ) {
            override fun openConnection(url: URL): HttpURLConnection {
                hosts.add(url.host)
                val body = if (url.host == "direct.test") "<html>temporary error</html>" else "{\"results\":[]}"
                return TestConnection(url, 200, body)
            }
        }

        repository.searchMovies("Example")

        assertEquals(listOf("direct.test", "relay.test"), hosts)
    }

    @Test
    fun withoutDirectCredentialsOnlyTheRelayIsCalled() = runBlocking {
        val connections = mutableListOf<TestConnection>()
        val repository = object : TmdbRepository(
            baseUrl = "https://relay.test/tmdb",
            accessToken = "",
            directApiKey = "",
        ) {
            override fun openConnection(url: URL): HttpURLConnection =
                TestConnection(url, 200, "{\"results\":[]}").also { connections.add(it) }
        }

        repository.searchMovies("Example")

        assertEquals("relay.test", connections.single().url.host)
        assertFalse(connections.single().url.query.orEmpty().contains("api_key="))
    }

    @Test
    fun v3KeyDirectFailureFallsBackOnceAndKeepsRelayAuthentication() = runBlocking {
        val connections = mutableListOf<TestConnection>()
        val repository = object : TmdbRepository(
            baseUrl = "https://proxy.942695.xyz/tmdb",
            accessToken = "relay-read-token",
            directBaseUrl = "https://api.tmdb.org/3",
            directApiKey = "a1b2".repeat(8),
        ) {
            override fun openConnection(url: URL): HttpURLConnection = TestConnection(
                url = url,
                status = if (url.host == "api.tmdb.org") 503 else 200,
                body = if (url.host == "api.tmdb.org") "temporarily unavailable" else "{\"results\":[]}",
            ).also { connections.add(it) }
        }

        repository.searchMovies("Example")

        assertEquals(2, connections.size)
        assertEquals("/3/search/movie", connections[0].url.path)
        assertTrue(connections[0].url.query.orEmpty().split('&').any { it.startsWith("api_key=") })
        assertNull(connections[0].getRequestProperty("Authorization"))
        assertEquals("/tmdb/search/movie", connections[1].url.path)
        assertFalse(connections[1].url.query.orEmpty().contains("api_key="))
        assertEquals("Bearer relay-read-token", connections[1].getRequestProperty("Authorization"))
    }

    @Test
    fun jwtLikeKeyUsesBearerHeaderOnDirectRequest() = runBlocking {
        val token = "${"header".repeat(12)}.${"payload".repeat(12)}.${"signature".repeat(12)}"
        val connections = mutableListOf<TestConnection>()
        val repository = object : TmdbRepository(
            baseUrl = "https://proxy.942695.xyz/tmdb",
            directBaseUrl = "https://api.tmdb.org/3",
            directApiKey = token,
        ) {
            override fun openConnection(url: URL): HttpURLConnection = TestConnection(
                url = url,
                status = 200,
                body = "{\"results\":[]}",
            ).also { connections.add(it) }
        }

        repository.searchMovies("Example")

        assertEquals(1, connections.size)
        assertFalse(connections.single().url.query.orEmpty().contains("api_key="))
        assertEquals("Bearer $token", connections.single().getRequestProperty("Authorization"))
    }

    private class TestConnection(
        url: URL,
        private val status: Int,
        private val body: String,
    ) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode(): Int = status
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray())
        override fun getErrorStream(): InputStream? = if (status !in 200..299) ByteArrayInputStream(body.toByteArray()) else null
    }
}
