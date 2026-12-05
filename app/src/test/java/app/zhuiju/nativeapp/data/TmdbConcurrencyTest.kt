package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbConcurrencyTest {
    @Test
    fun seasonRequestsAreBoundedAndReturnedInSeasonOrder() = runBlocking {
        val activeRequests = AtomicInteger()
        val peakRequests = AtomicInteger()
        val repository = object : TmdbRepository(
            baseUrl = "https://relay.test/tmdb",
            accessToken = "",
            directBaseUrl = "https://tmdb.test/3",
            directApiKey = "",
        ) {
            override fun openConnection(url: URL): HttpURLConnection = object : HttpURLConnection(url) {
                private val counted = AtomicBoolean(false)

                override fun connect() = Unit
                override fun disconnect() {
                    if (counted.compareAndSet(true, false)) activeRequests.decrementAndGet()
                }
                override fun usingProxy() = false
                override fun getResponseCode(): Int {
                    counted.set(true)
                    val active = activeRequests.incrementAndGet()
                    peakRequests.updateAndGet { maxOf(it, active) }
                    Thread.sleep(15)
                    return 200
                }
                override fun getInputStream(): InputStream {
                    val body = if (url.path == "/tmdb/tv/7") {
                        val seasons = (1..10).joinToString(",") { "{\"season_number\":$it,\"name\":\"Season $it\"}" }
                        "{\"id\":7,\"name\":\"Example\",\"seasons\":[$seasons]}"
                    } else {
                        val number = url.path.substringAfterLast('/').toInt()
                        "{\"episodes\":[{\"episode_number\":1,\"name\":\"Episode $number\"}]}"
                    }
                    return ByteArrayInputStream(body.toByteArray())
                }
            }
        }

        val item = MediaItem("tmdb:tv:7", 7, MediaKind.SHOW, "Example")
        val detailed = repository.detail(item)

        assertEquals((1..10).toList(), detailed.seasons.map { it.number })
        assertTrue("Season requests should overlap", peakRequests.get() > 1)
        assertTrue("TMDB requests must not exceed six concurrent calls", peakRequests.get() <= 6)
    }
}
