package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaKind
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AniListRepositoryTest {
    @Test
    fun currentSeasonPagesAreFollowedByTheNextSeasonInTheNewYear() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val repository = AniListRepository { request ->
            requests += request
            when (requests.size) {
                1 -> response("101", hasNext = true)
                2 -> response("102", hasNext = false)
                else -> response("103", hasNext = false)
            }
        }

        val first = repository.load(AniListCursor.startingIn(YearMonth.of(2026, 12)))
        val second = repository.load(requireNotNull(first.next))
        val third = repository.load(requireNotNull(second.next))

        assertEquals(listOf("FALL", "FALL", "WINTER"), requests.map { it.getJSONObject("variables").getString("season") })
        assertEquals(listOf(2026, 2026, 2027), requests.map { it.getJSONObject("variables").getInt("year") })
        assertEquals(listOf(1, 2, 1), requests.map { it.getJSONObject("variables").getInt("page") })
        assertTrue(requests.take(2).all { it.getString("query").contains("status: NOT_YET_RELEASED") })
        assertFalse(requests.last().getString("query").contains("status:"))
        assertEquals(listOf(101, 102, 103), listOf(first, second, third).map { it.items.single().id })
        assertNull(third.next)
    }

    @Test
    fun skipsAnEmptyCurrentSeasonAndKeepsAnAnimeWithoutATmdbMapping() = runBlocking {
        var calls = 0
        val repository = AniListRepository {
            if (++calls == 1) response(null, hasNext = false) else response("321", hasNext = true)
        }
        val page = repository.load(AniListCursor.startingIn(YearMonth.of(2026, 3)))
        assertEquals(2, calls)
        assertEquals(AniListCursor(YearMonth.of(2026, 4), onlyUnaired = false, page = 2), page.next)
        val item = page.items.single()
        assertEquals("anilist:anime:321", item.key)
        assertEquals(MediaKind.MOVIE, item.kind)
        assertEquals("2027-01-09", item.firstAirDate)
        assertEquals("https://example.test/cover.jpg", item.posterUrl)
    }

    @Test
    fun fribbIndexKeepsMovieAndTvIdentifiersInDistinctNamespaces() {
        val index = readAnimeTmdbMappings(
            """
            [
              {"anilist_id":101,"themoviedb_id":{"tv":45}},
              {"anilist_id":102,"themoviedb_id":{"movie":[45,46]}},
              {"anilist_id":103,"themoviedb_id":{"tv":null}},
              {"themoviedb_id":{"tv":47}},
              {"anilist_id":104}
            ]
            """.trimIndent().reader(),
        )
        assertEquals(setOf(101, 102), index.keys)
        assertEquals(setOf(AnimeTmdbTarget(45, MediaKind.SHOW)), index[101])
        assertEquals(setOf(AnimeTmdbTarget(45, MediaKind.MOVIE), AnimeTmdbTarget(46, MediaKind.MOVIE)), index[102])
    }

    private fun response(id: String?, hasNext: Boolean): JSONObject {
        val media = if (id == null) "" else """
            {"id":$id,"format":"MOVIE","status":"NOT_YET_RELEASED","title":{"userPreferred":"Example","native":null},
             "coverImage":{"large":"https://example.test/cover.jpg"},"startDate":{"year":2027,"month":1,"day":9}}
        """
        return JSONObject("""{"data":{"Page":{"media":[$media],"pageInfo":{"hasNextPage":$hasNext}}}}""")
    }
}
