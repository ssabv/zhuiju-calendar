package app.zhuiju.nativeapp.data

import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbMediaKindTest {
    @Test
    fun unsupportedMediaTypesAreExcludedAndKnownTypesArePreserved() {
        assertNull(resolveMediaKind("person", null, hasMovieFields = false))
        assertEquals(MediaKind.MOVIE, resolveMediaKind("movie", null, hasMovieFields = false))
        assertEquals(MediaKind.SHOW, resolveMediaKind("tv", MediaKind.MOVIE, hasMovieFields = true))
        assertEquals(MediaKind.MOVIE, resolveMediaKind("", null, hasMovieFields = true))
        assertEquals(MediaKind.SHOW, resolveMediaKind("", null, hasMovieFields = false))
    }
}