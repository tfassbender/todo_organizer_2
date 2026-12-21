package com.tfassbender.todo.data.remote

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class Failure(val error: ApiError) : ApiResult<Nothing>
}

sealed interface ApiError {
    /** No connection or a timeout. */
    data object Network : ApiError

    /** 401: not logged in, or the session expired. */
    data object Unauthorized : ApiError

    /** 403: e.g. a viewer tried to change something, or the email isn't confirmed yet. */
    data class Forbidden(val message: String?) : ApiError

    /** 404: e.g. the file was moved or deleted in the meantime. */
    data class NotFound(val message: String?) : ApiError

    /** 409: the file was changed in the meantime, or a name is taken. */
    data class Conflict(val message: String?) : ApiError

    /** 429: too many attempts. */
    data object TooManyRequests : ApiError

    /** Any other error status; [message] is the server's errorMessage, if there is one. */
    data class Server(val status: Int, val message: String?) : ApiError

    /** 2xx, but the body didn't have the expected format (e.g. the URL isn't a TODO server). */
    data object Unexpected : ApiError
}

/** A short text for the user. */
fun ApiError.describe(): String = when (this) {
    ApiError.Network -> "The server can't be reached. Check the connection."
    ApiError.Unauthorized -> "You were logged out. Please log in again."
    is ApiError.Forbidden -> message ?: "You aren't allowed to do this."
    is ApiError.NotFound -> message ?: "Not found."
    is ApiError.Conflict -> message ?: "Conflict with a change made elsewhere."
    ApiError.TooManyRequests -> "Too many attempts. Please wait a few minutes."
    is ApiError.Server -> message ?: "Server error ($status)."
    ApiError.Unexpected -> "Unexpected answer - is this the address of a TODO server?"
}

inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value))
    is ApiResult.Failure -> this
}
