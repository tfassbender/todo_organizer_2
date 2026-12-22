package com.tfassbender.todo.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.tfassbender.todo.domain.OpenMode
import kotlinx.coroutines.flow.first

/**
 * What the app keeps between starts: the server address, the session token (encrypted), in which view files
 * open, the collapsed workspaces and the last open file.
 */
class SessionStore(private val dataStore: DataStore<Preferences>, private val cipher: TokenCipher) {

    suspend fun serverUrl(): String? = dataStore.data.first()[SERVER_URL]

    suspend fun setServerUrl(url: String) {
        dataStore.edit {
            if (it[SERVER_URL] != url) it.remove(TOKEN) // a token only belongs to its server
            it[SERVER_URL] = url
        }
    }

    suspend fun token(): String? = dataStore.data.first()[TOKEN]?.let(cipher::decrypt)

    suspend fun setToken(token: String?) {
        dataStore.edit {
            if (token == null) it.remove(TOKEN) else it[TOKEN] = cipher.encrypt(token)
        }
    }

    /** In which view files open. */
    suspend fun openMode(): OpenMode = OpenMode.of(dataStore.data.first()[OPEN_MODE])

    suspend fun setOpenMode(mode: OpenMode) {
        dataStore.edit { it[OPEN_MODE] = mode.name }
    }

    /** Whether the last file was shown in the list view. */
    suspend fun listView(): Boolean = dataStore.data.first()[LIST_VIEW] ?: false

    suspend fun setListView(listView: Boolean) {
        dataStore.edit { it[LIST_VIEW] = listView }
    }

    /** Ids of the workspaces whose files are folded away in the drawer. */
    suspend fun collapsedWorkspaces(): Set<String> = dataStore.data.first()[COLLAPSED_WORKSPACES] ?: emptySet()

    suspend fun setCollapsedWorkspaces(ids: Set<String>) {
        dataStore.edit { it[COLLAPSED_WORKSPACES] = ids }
    }

    /** The file ("workspaceId/filename") to open again at the next start. */
    suspend fun lastFile(): String? = dataStore.data.first()[LAST_FILE]

    suspend fun setLastFile(key: String) {
        dataStore.edit { it[LAST_FILE] = key }
    }

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val TOKEN = stringPreferencesKey("session_token")
        val OPEN_MODE = stringPreferencesKey("open_mode")
        val LIST_VIEW = booleanPreferencesKey("list_view")
        val COLLAPSED_WORKSPACES = stringSetPreferencesKey("collapsed_workspaces")
        val LAST_FILE = stringPreferencesKey("last_file")
    }
}
