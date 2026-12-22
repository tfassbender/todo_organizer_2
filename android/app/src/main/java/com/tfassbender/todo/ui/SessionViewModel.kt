package com.tfassbender.todo.ui

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tfassbender.todo.AppContainer
import com.tfassbender.todo.BuildConfig
import com.tfassbender.todo.data.remote.ApiError
import com.tfassbender.todo.data.remote.ApiResult
import com.tfassbender.todo.data.remote.TodoApi
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.data.remote.describe
import com.tfassbender.todo.domain.LineTypes
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Which screen the app shows: the server address, the login, or the files. */
sealed interface SessionState {
    data object Starting : SessionState

    /** [canCancel]: the user came from another screen and can go back to it. */
    data class Setup(val url: String, val error: String? = null, val busy: Boolean = false, val canCancel: Boolean = false) : SessionState

    /** The saved server can't be reached at the start. */
    data class Offline(val serverUrl: String, val message: String) : SessionState

    data class Login(
        val serverUrl: String,
        val registrationOpen: Boolean,
        val error: String? = null,
        val info: String? = null,
        val busy: Boolean = false,
    ) : SessionState

    /** [user] is null in auth mode "none". [connection] is a new number for every connection to a server. */
    data class Ready(val api: TodoApi, val lineTypes: LineTypes, val user: User?, val connection: Int) : SessionState
}

/**
 * A server the app is connected to. Every connection has its own token, so that a token is never sent to another
 * server than its own. It is only kept in memory and (encrypted) in the SessionStore.
 */
private class Connection(val id: Int, url: String, client: OkHttpClient, @Volatile var token: String?) {
    val api = TodoApi(url, client) { token }
    lateinit var lineTypes: LineTypes
}

class SessionViewModel(private val container: AppContainer) : ViewModel() {
    var state by mutableStateOf<SessionState>(SessionState.Starting)
        private set

    private var connection: Connection? = null
    private var connections = 0

    /** The screen before "Change server", to go back to. */
    private var beforeSetup: SessionState? = null

    init {
        viewModelScope.launch {
            val url = container.sessionStore.serverUrl()
            if (url == null) state = SessionState.Setup(BuildConfig.DEFAULT_SERVER_URL) else connect(url, atStart = true)
        }
    }

    fun connect(input: String) {
        val url = TodoApi.normalizeServerUrl(input)
        if (url == null) {
            state = setup(input, "Please enter the address of your TODO server, e.g. https://todo.example.com")
            return
        }
        val before = beforeSetup
        if (before is SessionState.Ready && before.api.serverUrl == url) {
            cancelSetup() // still the same server
            return
        }
        state = setup(input, busy = true)
        viewModelScope.launch { connect(url, atStart = false) }
    }

    private fun setup(url: String, error: String? = null, busy: Boolean = false) =
        SessionState.Setup(url, error, busy, canCancel = beforeSetup != null)

    private suspend fun connect(url: String, atStart: Boolean) {
        val store = container.sessionStore
        val token = if (store.serverUrl() == url) store.token() else null
        val connection = Connection(++connections, url, container.httpClient, token)
        val api = connection.api

        val status = when (val result = api.status()) {
            is ApiResult.Success -> result.value
            is ApiResult.Failure -> {
                state = if (atStart && result.error == ApiError.Network) SessionState.Offline(url, result.error.describe())
                else setup(url, result.error.describe())
                return
            }
        }
        connection.lineTypes = when (val result = api.lineTypes()) {
            is ApiResult.Success -> result.value
            is ApiResult.Failure -> {
                state = setup(url, "The server is too old for this app (no /api/v1/line-types).")
                return
            }
        }

        // the token of the previous server is forgotten now, so end that session there, too
        this.connection?.takeIf { it.token != null && it.api.serverUrl != url }?.let { old ->
            viewModelScope.launch { old.api.logout() }
        }
        beforeSetup = null
        store.setServerUrl(url)
        this.connection = connection
        state = when {
            status.authMode != "users" -> ready(connection, null)
            status.user != null -> ready(connection, status.user)
            else -> {
                forgetToken()
                SessionState.Login(url, status.registrationOpen)
            }
        }
    }

    private fun ready(connection: Connection, user: User?) =
        SessionState.Ready(connection.api, connection.lineTypes, user, connection.id)

    fun retry() {
        val current = state as? SessionState.Offline ?: return
        state = SessionState.Starting
        viewModelScope.launch { connect(current.serverUrl, atStart = true) }
    }

    fun changeServer() {
        val url = when (val current = state) {
            is SessionState.Offline -> current.serverUrl
            is SessionState.Login -> current.serverUrl
            else -> connection?.api?.serverUrl ?: BuildConfig.DEFAULT_SERVER_URL
        }
        beforeSetup = state
        state = setup(url)
    }

    /** Back from "Change server" without changing it. */
    fun cancelSetup() {
        if ((state as? SessionState.Setup)?.busy == true) return
        state = beforeSetup ?: return
        beforeSetup = null
    }

    fun login(email: String, password: String) {
        val login = state as? SessionState.Login ?: return
        val connection = connection ?: return
        state = login.copy(busy = true, error = null, info = null)
        viewModelScope.launch {
            when (val result = connection.api.login(email.trim(), password, deviceLabel())) {
                is ApiResult.Success -> {
                    connection.token = result.value.token
                    container.sessionStore.setToken(result.value.token)
                    state = ready(connection, result.value.user)
                }
                is ApiResult.Failure -> state = login.copy(busy = false, error = when (result.error) {
                    ApiError.Unauthorized -> "Wrong email or password."
                    else -> result.error.describe()
                })
            }
        }
    }

    fun logout() {
        val ready = state as? SessionState.Ready ?: return
        viewModelScope.launch {
            ready.api.logout()
            showLogin(ready, null)
        }
    }

    fun logoutAll(onError: (String) -> Unit) =
        endSession("You were logged out on all devices.", onError) { it.logoutAll() }

    fun changePassword(currentPassword: String, newPassword: String, onError: (String) -> Unit) =
        endSession("Your password was changed. Please log in again on all devices.", onError) { it.changePassword(currentPassword, newPassword) }

    fun deleteAccount(password: String, onError: (String) -> Unit) =
        endSession("Your account was deleted.", onError) { it.deleteAccount(password) }

    fun changeName(name: String, onDone: (error: String?) -> Unit) {
        val ready = state as? SessionState.Ready ?: return
        viewModelScope.launch {
            when (val result = ready.api.changeName(name.trim())) {
                is ApiResult.Success -> {
                    (state as? SessionState.Ready)?.takeIf { it.api === ready.api }?.let { state = it.copy(user = result.value) }
                    onDone(null)
                }
                is ApiResult.Failure -> {
                    if (result.error == ApiError.Unauthorized) sessionExpired(ready.api)
                    onDone(result.error.describe())
                }
            }
        }
    }

    /** Account requests that end all sessions of the user, also this one, if they succeed. */
    private fun endSession(info: String, onError: (String) -> Unit, request: suspend (TodoApi) -> ApiResult<Unit>) {
        val ready = state as? SessionState.Ready ?: return
        viewModelScope.launch {
            when (val result = request(ready.api)) {
                is ApiResult.Success -> showLogin(ready, info)
                is ApiResult.Failure ->
                    if (result.error == ApiError.Unauthorized) sessionExpired(ready.api) else onError(result.error.describe())
            }
        }
    }

    /** A request of [api] answered 401: the session expired or was ended on another device. */
    fun sessionExpired(api: TodoApi) {
        val ready = state as? SessionState.Ready ?: return
        if (ready.api !== api) return // a late answer of the previous server
        viewModelScope.launch { showLogin(ready, "Your session has ended. Please log in again.") }
    }

    private suspend fun showLogin(ready: SessionState.Ready, info: String?) {
        forgetToken()
        state = SessionState.Login(ready.api.serverUrl, registrationOpen = false, info = info)
        refreshRegistration()
    }

    private suspend fun refreshRegistration() {
        val status = (connection?.api?.status() as? ApiResult.Success)?.value ?: return
        (state as? SessionState.Login)?.let { state = it.copy(registrationOpen = status.registrationOpen) }
    }

    private suspend fun forgetToken() {
        connection?.token = null
        container.sessionStore.setToken(null)
    }

    private fun deviceLabel() = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { SessionViewModel(container) }
        }
    }
}
