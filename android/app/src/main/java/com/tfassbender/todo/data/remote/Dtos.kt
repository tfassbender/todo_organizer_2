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
data class ServerVersion(val version: String)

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
    val isOwner get() = role == ROLE_OWNER
    val canEdit get() = role == ROLE_OWNER || role == ROLE_EDITOR

    /** How the workspace is called in the UI. */
    val label get() = if (personal) "Personal workspace" else name

    companion object {
        const val ROLE_OWNER = "owner"
        const val ROLE_EDITOR = "editor"
        const val ROLE_VIEWER = "viewer"
        val ROLES = listOf(ROLE_OWNER, ROLE_EDITOR, ROLE_VIEWER)
    }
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

/** An earlier version of a file. */
@Serializable
data class FileVersion(
    val id: String,
    /** The last change of this version (ISO 8601). */
    val savedAt: String,
    /** Display name; null if unknown. */
    val author: String? = null,
    /** Null in listings. */
    val content: String? = null,
)

/** The deleted files of a workspace, newest first. After [keepDays] they are removed for good. */
@Serializable
data class Trash(val keepDays: Int, val files: List<TrashedFile>)

@Serializable
data class TrashedFile(
    val id: String,
    val filename: String,
    val deletedAt: String,
    /** Display name; null if unknown. */
    val deletedBy: String? = null,
    /** Null in listings. */
    val content: String? = null,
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

@Serializable
internal data class OrderRequest(val workspaceId: String, val filenames: List<String>)

@Serializable
internal data class TargetRequest(val targetWorkspace: String, val targetFilename: String)

@Serializable
internal data class NameRequest(val name: String)

@Serializable
internal data class MemberRequest(val email: String, val role: String)

@Serializable
internal data class RoleRequest(val role: String)

@Serializable
internal data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)

@Serializable
internal data class DisplayNameRequest(val displayName: String)

@Serializable
internal data class PasswordRequest(val password: String)
