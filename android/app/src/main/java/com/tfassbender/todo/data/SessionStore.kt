package com.tfassbender.todo.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.first

/**
 * What the app keeps between starts: the server address, the session token (encrypted), the files the user
 * switched to the other view , the collapsed workspaces and the last open file.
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

    /** Files ("workspaceId/filename") shown in the other view than the user's default. */
    suspend fun switchedFiles(): Set<String> = dataStore.data.first()[SWITCHED_FILES] ?: emptySet()

    suspend fun setSwitched(key: String, switched: Boolean) {
        dataStore.edit {
            val current = it[SWITCHED_FILES] ?: emptySet()
            it[SWITCHED_FILES] = if (switched) current + key else current - key
        }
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
        val SWITCHED_FILES = stringSetPreferencesKey("switched_files")
        val COLLAPSED_WORKSPACES = stringSetPreferencesKey("collapsed_workspaces")
        val LAST_FILE = stringPreferencesKey("last_file")
    }
}
