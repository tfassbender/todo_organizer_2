package com.tfassbender.todo.data.remote

import com.tfassbender.todo.domain.LineTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The server's REST API (/auth and /api/v1, see doc/api/openapi.yaml in the repo root).
 * [token] is sent as Bearer token if it is set (auth mode "users").
 */
class TodoApi(baseUrl: String, private val client: OkHttpClient, private val token: () -> String?) {
    private val base = baseUrl.toHttpUrl()
    // coerceInputValues: the server sends null for fields it doesn't fill (e.g. "hidden" in a save response) -
    // they get the default value instead of failing the whole response
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    val serverUrl: String get() = base.toString()

    // --- auth ---

    suspend fun status(): ApiResult<AuthStatus> = get(url("auth", "status")) { json.decodeFromString(it) }

    suspend fun login(email: String, password: String, deviceLabel: String): ApiResult<TokenResponse> =
        send(post(url("auth", "token"), jsonBody(json.encodeToString(LoginRequest(email, password, deviceLabel))))) { json.decodeFromString(it) }

    suspend fun logout(): ApiResult<Unit> = send(post(url("auth", "logout"), ByteArray(0).toRequestBody())) { }

    // --- info ---

    suspend fun lineTypes(): ApiResult<LineTypes> = get(url("api", "v1", "line-types")) { json.decodeFromString(it) }

    // --- workspaces and files ---

    suspend fun workspaces(): ApiResult<List<Workspace>> = get(url("api", "v1", "workspaces")) { json.decodeFromString(it) }

    /** All files of a workspace in the user's order; hidden files come without content. */
    suspend fun files(workspaceId: String): ApiResult<List<TodoFile>> =
        get(url("api", "v1", "workspaces", workspaceId, "todos")) { json.decodeFromString(it) }

    suspend fun file(workspaceId: String, filename: String): ApiResult<TodoFile> =
        get(todoUrl(workspaceId, filename)) { json.decodeFromString(it) }

    suspend fun create(workspaceId: String, filename: String): ApiResult<TodoFile> =
        send(post(todoUrl(workspaceId, filename), ByteArray(0).toRequestBody())) { json.decodeFromString(it) }

    /**
     * Saves the content. With [version] (from the last GET/PUT) the server answers 409 ([ApiError.Conflict]) if
     * the file was changed in the meantime, and 404 ([ApiError.NotFound]) if it was moved or deleted.
     */
    suspend fun save(workspaceId: String, filename: String, content: String, version: String?): ApiResult<TodoFile> {
        val request = Request.Builder().url(todoUrl(workspaceId, filename))
            .put(content.toRequestBody(TEXT))
            .apply { if (version != null) header("If-Match", "\"$version\"") }
        return send(request) { json.decodeFromString(it) }
    }

    // --- settings ---

    suspend fun settings(): ApiResult<ViewSettings> = get(url("api", "v1", "settings")) { json.decodeFromString(it) }

    suspend fun setHidden(workspaceId: String, filename: String?, hidden: Boolean): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "settings", "hidden"))
            .put(jsonBody(json.encodeToString(HiddenRequest(workspaceId, filename, hidden))))) { }

    suspend fun setPreferredView(view: String): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "settings", "view"))
            .put(jsonBody(json.encodeToString(ViewRequest(view))))) { }

    // --- plumbing ---

    private fun todoUrl(workspaceId: String, filename: String) = url("api", "v1", "workspaces", workspaceId, "todos", filename)

    private fun url(vararg segments: String): HttpUrl = base.newBuilder().apply { segments.forEach { addPathSegment(it) } }.build()

    private fun post(url: HttpUrl, body: RequestBody) = Request.Builder().url(url).post(body)

    private fun jsonBody(body: String) = body.toRequestBody(JSON)

    private suspend fun <T> get(url: HttpUrl, parse: (String) -> T) = send(Request.Builder().url(url), parse)

    private suspend fun <T> send(builder: Request.Builder, parse: (String) -> T): ApiResult<T> = try {
        token()?.let { builder.header("Authorization", "Bearer $it") }
        client.newCall(builder.build()).await().use { response ->
            withContext(Dispatchers.IO) {
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) ApiResult.Success(parse(body)) else ApiResult.Failure(error(response, body))
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        ApiResult.Failure(ApiError.Network)
    } catch (_: IllegalArgumentException) { // also covers SerializationException
        ApiResult.Failure(ApiError.Unexpected)
    }

    private fun error(response: Response, body: String): ApiError {
        val message = try {
            json.decodeFromString<ErrorResponse>(body).errorMessage
        } catch (_: IllegalArgumentException) { // e.g. the HTML error page of a proxy
            null
        }
        return when (response.code) {
            401 -> ApiError.Unauthorized
            403 -> ApiError.Forbidden(message)
            404 -> ApiError.NotFound(message)
            409 -> ApiError.Conflict(message)
            429 -> ApiError.TooManyRequests
            else -> ApiError.Server(response.code, message)
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, value, _ -> value.close() }
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) continuation.resumeWithException(e)
            }
        })
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val TEXT = "text/plain; charset=utf-8".toMediaType()

        /** Adds the scheme if missing and makes sure the URL ends with "/"; null if it isn't a valid URL. */
        fun normalizeServerUrl(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
            return try {
                val url = withScheme.toHttpUrl()
                if (url.host.isEmpty()) null else url.newBuilder().build().toString().let { if (it.endsWith("/")) it else "$it/" }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
