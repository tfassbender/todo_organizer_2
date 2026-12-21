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

/** Which screen the app shows: the server address, the login, or the files. */
sealed interface SessionState {
    data object Starting : SessionState

    data class Setup(val url: String, val error: String? = null, val busy: Boolean = false) : SessionState

    /** The saved server can't be reached at the start. */
    data class Offline(val serverUrl: String, val message: String) : SessionState

    data class Login(
        val serverUrl: String,
        val registrationOpen: Boolean,
        val error: String? = null,
        val info: String? = null,
        val busy: Boolean = false,
    ) : SessionState

    /** [user] is null in auth mode "none". */
    data class Ready(val api: TodoApi, val lineTypes: LineTypes, val user: User?) : SessionState
}

class SessionViewModel(private val container: AppContainer) : ViewModel() {
    var state by mutableStateOf<SessionState>(SessionState.Starting)
        private set

    /** Read by the API for every request; only kept in memory and (encrypted) in the SessionStore. */
    @Volatile
    private var token: String? = null
    private var api: TodoApi? = null
    private var lineTypes: LineTypes? = null

    init {
        viewModelScope.launch {
            val url = container.sessionStore.serverUrl()
            if (url == null) state = SessionState.Setup(BuildConfig.DEFAULT_SERVER_URL) else connect(url, atStart = true)
        }
    }

    fun connect(input: String) {
        val url = TodoApi.normalizeServerUrl(input)
        if (url == null) {
            state = SessionState.Setup(input, "Please enter the address of your TODO server, e.g. https://todo.example.com")
            return
        }
        state = SessionState.Setup(input, busy = true)
        viewModelScope.launch { connect(url, atStart = false) }
    }

    private suspend fun connect(url: String, atStart: Boolean) {
        val api = TodoApi(url, container.httpClient) { token }
        token = container.sessionStore.token()

        val status = when (val result = api.status()) {
            is ApiResult.Success -> result.value
            is ApiResult.Failure -> {
                state = if (atStart && result.error == ApiError.Network) SessionState.Offline(url, result.error.describe())
                else SessionState.Setup(url, result.error.describe())
                return
            }
        }
        val lineTypes = when (val result = api.lineTypes()) {
            is ApiResult.Success -> result.value
            is ApiResult.Failure -> {
                state = SessionState.Setup(url, "The server is too old for this app (no /api/v1/line-types).")
                return
            }
        }

        container.sessionStore.setServerUrl(url)
        this.api = api
        this.lineTypes = lineTypes
        state = when {
            status.authMode != "users" -> SessionState.Ready(api, lineTypes, null)
            status.user != null -> SessionState.Ready(api, lineTypes, status.user)
            else -> {
                forgetToken()
                SessionState.Login(url, status.registrationOpen)
            }
        }
    }

    fun retry() {
        val current = state as? SessionState.Offline ?: return
        state = SessionState.Starting
        viewModelScope.launch { connect(current.serverUrl, atStart = true) }
    }

    fun changeServer() {
        val url = when (val current = state) {
            is SessionState.Offline -> current.serverUrl
            is SessionState.Login -> current.serverUrl
            else -> api?.serverUrl ?: BuildConfig.DEFAULT_SERVER_URL
        }
        state = SessionState.Setup(url)
    }

    fun login(email: String, password: String) {
        val login = state as? SessionState.Login ?: return
        val api = api ?: return
        state = login.copy(busy = true, error = null, info = null)
        viewModelScope.launch {
            when (val result = api.login(email.trim(), password, deviceLabel())) {
                is ApiResult.Success -> {
                    token = result.value.token
                    container.sessionStore.setToken(result.value.token)
                    state = SessionState.Ready(api, lineTypes!!, result.value.user)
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
            forgetToken()
            state = SessionState.Login(ready.api.serverUrl, registrationOpen = false)
            refreshRegistration()
        }
    }

    /** A request answered 401: the session expired or was ended on another device. */
    fun sessionExpired() {
        val ready = state as? SessionState.Ready ?: return
        viewModelScope.launch {
            forgetToken()
            state = SessionState.Login(ready.api.serverUrl, registrationOpen = false, info = "Your session has ended. Please log in again.")
            refreshRegistration()
        }
    }

    private suspend fun refreshRegistration() {
        val status = (api?.status() as? ApiResult.Success)?.value ?: return
        (state as? SessionState.Login)?.let { state = it.copy(registrationOpen = status.registrationOpen) }
    }

    private suspend fun forgetToken() {
        token = null
        container.sessionStore.setToken(null)
    }

    private fun deviceLabel() = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { SessionViewModel(container) }
        }
    }
}
