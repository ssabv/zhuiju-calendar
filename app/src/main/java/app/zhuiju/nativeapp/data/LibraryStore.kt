package app.zhuiju.nativeapp.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.zhuiju.nativeapp.domain.LibrarySnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.libraryDataStore by preferencesDataStore(name = "zhuiju_library")

class LibraryStore(private val context: Context) {
    private val snapshotKey = stringPreferencesKey("snapshot_v1")
    private val lastRefreshAtKey = stringPreferencesKey("last_refresh_at")

    val snapshots: Flow<LibrarySnapshot> = context.libraryDataStore.data
        .map { preferences ->
            preferences[snapshotKey]?.let { json ->
                runCatching { decodeLibrarySnapshot(json) }.getOrNull()
            } ?: LibrarySnapshot()
        }
        .catch { emit(LibrarySnapshot()) }

    val lastRefreshAt: Flow<String?> = context.libraryDataStore.data
        .map { preferences -> preferences[lastRefreshAtKey] }
        .catch { emit(null) }

    suspend fun save(snapshot: LibrarySnapshot) {
        context.libraryDataStore.edit { preferences -> preferences[snapshotKey] = encodeLibrarySnapshot(snapshot) }
    }

    suspend fun saveLastRefreshAt(value: String) {
        context.libraryDataStore.edit { preferences -> preferences[lastRefreshAtKey] = value }
    }
}
