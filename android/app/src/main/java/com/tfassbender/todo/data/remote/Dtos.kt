package com.tfassbender.todo.data.remote

import kotlinx.serialization.Serializable

// The JSON of the server's REST API (doc/api/openapi.yaml in the repo root).

@Serializable
data class AuthStatus(
    /** "none" (no login, one workspace) or "users". */
    val authMode: String,
    val registrationOpen: Boolean = false,
    val user: User? = null,
)

@Serializable
data class User(val id: String, val email: String, val displayName: String, val role: String)

@Serializable
data class TokenResponse(val token: String, val user: User)

@Serializable
data class Workspace(
    val id: String,
    val name: String,
    val personal: Boolean,
    /** owner, editor or viewer */
    val role: String,
    val hidden: Boolean = false,
    val members: List<Member> = emptyList(),
) {
    val canEdit get() = role == "owner" || role == "editor"
}

@Serializable
data class Member(val userId: String, val displayName: String, val role: String)

@Serializable
data class TodoFile(
    val filename: String,
    /** Null for hidden files in a listing. */
    val content: String? = null,
    /** icon_important_small.png, icon_question_small.png, icon_todo_small.png or icon_done_small.png */
    val icon: String? = null,
    val version: String? = null,
    val hidden: Boolean = false,
)

@Serializable
data class ViewSettings(
    val hiddenWorkspaces: List<String> = emptyList(),
    /** "editor" or "hybrid" */
    val preferredView: String = "editor",
)

@Serializable
internal data class ErrorResponse(val errorMessage: String? = null)

@Serializable
internal data class LoginRequest(val email: String, val password: String, val deviceLabel: String)

@Serializable
internal data class HiddenRequest(val workspaceId: String, val filename: String?, val hidden: Boolean)

@Serializable
internal data class ViewRequest(val view: String)
