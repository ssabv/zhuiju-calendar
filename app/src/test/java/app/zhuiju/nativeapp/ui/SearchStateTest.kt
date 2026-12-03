package app.zhuiju.nativeapp.ui

import app.zhuiju.nativeapp.domain.MediaItem
import app.zhuiju.nativeapp.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchStateTest {
    @Test
    fun newQueryClearsStaleResultsAndStartsLoadingImmediately() {
        val staleItem = MediaItem("tmdb:1", 1, MediaKind.SHOW, "旧结果")
        val previous = ZhuijuUiState(searchResults = listOf(staleItem), error = "旧错误")

        val updated = previous.withSearchQuery("新搜索")

        assertEquals("新搜索", updated.query)
        assertTrue(updated.searchResults.isEmpty())
        assertTrue(updated.loadingSearch)
        assertNull(updated.error)
    }

    @Test
    fun clearingQueryClearsResultsWithoutShowingLoading() {
        val staleItem = MediaItem("tmdb:1", 1, MediaKind.SHOW, "旧结果")
        val previous = ZhuijuUiState(searchResults = listOf(staleItem), loadingSearch = true)

        val updated = previous.withSearchQuery("")

        assertTrue(updated.searchResults.isEmpty())
        assertFalse(updated.loadingSearch)
    }
}