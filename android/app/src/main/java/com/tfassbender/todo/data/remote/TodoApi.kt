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

    /** Ends all sessions of the user, including this one. */
    suspend fun logoutAll(): ApiResult<Unit> = send(post(url("auth", "logout-all"), ByteArray(0).toRequestBody())) { }

    /** The name the other members of shared workspaces see. */
    suspend fun changeName(displayName: String): ApiResult<User> =
        send(post(url("auth", "change-name"), jsonBody(json.encodeToString(DisplayNameRequest(displayName))))) { json.decodeFromString(it) }

    /** Ends all sessions, including this one. 403 ([ApiError.Forbidden]): the current password is wrong. */
    suspend fun changePassword(currentPassword: String, newPassword: String): ApiResult<Unit> =
        send(post(url("auth", "change-password"), jsonBody(json.encodeToString(ChangePasswordRequest(currentPassword, newPassword))))) { }

    /** Deletes the account and the workspaces it is the only owner of. */
    suspend fun deleteAccount(password: String): ApiResult<Unit> =
        send(post(url("auth", "delete-account"), jsonBody(json.encodeToString(PasswordRequest(password))))) { }

    // --- info ---

    suspend fun version(): ApiResult<ServerVersion> = get(url("api", "v1", "version")) { json.decodeFromString(it) }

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

    /** Moves the file to the trash of its workspace; returns its entry there. */
    suspend fun delete(workspaceId: String, filename: String): ApiResult<TrashedFile> =
        send(Request.Builder().url(todoUrl(workspaceId, filename)).delete()) { json.decodeFromString(it) }

    /** 409 ([ApiError.Conflict]): the target name is taken. */
    suspend fun copy(workspaceId: String, filename: String, targetWorkspaceId: String, targetFilename: String): ApiResult<TodoFile> =
        transfer("copy", workspaceId, filename, targetWorkspaceId, targetFilename)

    /** Renames (same workspace) or moves a file. 409 ([ApiError.Conflict]): the target name is taken. */
    suspend fun move(workspaceId: String, filename: String, targetWorkspaceId: String, targetFilename: String): ApiResult<TodoFile> =
        transfer("move", workspaceId, filename, targetWorkspaceId, targetFilename)

    private suspend fun transfer(action: String, workspaceId: String, filename: String, targetWorkspaceId: String, targetFilename: String): ApiResult<TodoFile> =
        send(post(url("api", "v1", "workspaces", workspaceId, "todos", filename, action),
            jsonBody(json.encodeToString(TargetRequest(targetWorkspaceId, targetFilename))))) { json.decodeFromString(it) }

    // --- history and trash ---

    /** The earlier versions, newest first, without content. */
    suspend fun history(workspaceId: String, filename: String): ApiResult<List<FileVersion>> =
        get(url("api", "v1", "workspaces", workspaceId, "todos", filename, "history")) { json.decodeFromString(it) }

    suspend fun fileVersion(workspaceId: String, filename: String, versionId: String): ApiResult<FileVersion> =
        get(url("api", "v1", "workspaces", workspaceId, "todos", filename, "history", versionId)) { json.decodeFromString(it) }

    /** Makes an earlier version the current content; what was there before becomes a version. */
    suspend fun restoreVersion(workspaceId: String, filename: String, versionId: String): ApiResult<TodoFile> =
        send(post(url("api", "v1", "workspaces", workspaceId, "todos", filename, "history", versionId, "restore"), ByteArray(0).toRequestBody())) { json.decodeFromString(it) }

    suspend fun trash(workspaceId: String): ApiResult<Trash> =
        get(url("api", "v1", "workspaces", workspaceId, "trash")) { json.decodeFromString(it) }

    suspend fun trashedFile(workspaceId: String, id: String): ApiResult<TrashedFile> =
        get(url("api", "v1", "workspaces", workspaceId, "trash", id)) { json.decodeFromString(it) }

    /** Restores a deleted file. It gets another name if its own is taken by now. */
    suspend fun restoreTrashed(workspaceId: String, id: String): ApiResult<TodoFile> =
        send(post(url("api", "v1", "workspaces", workspaceId, "trash", id, "restore"), ByteArray(0).toRequestBody())) { json.decodeFromString(it) }

    // --- workspace management (auth mode "users") ---

    suspend fun createWorkspace(name: String): ApiResult<Workspace> =
        send(post(url("api", "v1", "workspaces"), jsonBody(json.encodeToString(NameRequest(name))))) { json.decodeFromString(it) }

    suspend fun renameWorkspace(workspaceId: String, name: String): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "workspaces", workspaceId)).put(jsonBody(json.encodeToString(NameRequest(name))))) { }

    /** Deletes the workspace with all its files. */
    suspend fun deleteWorkspace(workspaceId: String): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "workspaces", workspaceId)).delete()) { }

    /** Adds an existing account by its exact email address. */
    suspend fun addMember(workspaceId: String, email: String, role: String): ApiResult<Unit> =
        send(post(url("api", "v1", "workspaces", workspaceId, "members"), jsonBody(json.encodeToString(MemberRequest(email, role))))) { }

    suspend fun changeRole(workspaceId: String, userId: String, role: String): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "workspaces", workspaceId, "members", userId))
            .put(jsonBody(json.encodeToString(RoleRequest(role))))) { }

    /** Removes a member; with the user's own id: leaves the workspace. */
    suspend fun removeMember(workspaceId: String, userId: String): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "workspaces", workspaceId, "members", userId)).delete()) { }

    // --- settings ---

    suspend fun settings(): ApiResult<ViewSettings> = get(url("api", "v1", "settings")) { json.decodeFromString(it) }

    suspend fun setHidden(workspaceId: String, filename: String?, hidden: Boolean): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "settings", "hidden"))
            .put(jsonBody(json.encodeToString(HiddenRequest(workspaceId, filename, hidden))))) { }

    suspend fun setOrder(workspaceId: String, filenames: List<String>): ApiResult<Unit> =
        send(Request.Builder().url(url("api", "v1", "settings", "order"))
            .put(jsonBody(json.encodeToString(OrderRequest(workspaceId, filenames))))) { }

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
