package com.tfassbender.todo.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.ui.setup.Message
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

/** The dialogs of the file menu. "Share" is "move" with a new workspace preselected. */
enum class FileDialogMode(val title: String, val button: String) {
    Rename("Rename file", "Rename"),
    Copy("Copy file", "Copy"),
    Move("Move file", "Move"),
    Share("Share file", "Share"),
}

data class FileDialogRequest(val mode: FileDialogMode, val workspace: Workspace, val filename: String)

@Composable
fun FileDialog(vm: TodoViewModel, user: User?, request: FileDialogRequest, onDismiss: () -> Unit) {
    val (mode, source, filename) = request
    val editable = vm.workspaces.map { it.workspace }.filter { it.canEdit }

    var name by remember { mutableStateOf(if (mode == FileDialogMode.Copy) "$filename (copy)" else filename) }
    // null: a new workspace
    var targetId by remember {
        mutableStateOf(if (mode == FileDialogMode.Share) null else (editable.firstOrNull { it.id == source.id } ?: editable.firstOrNull())?.id)
    }
    // created by this dialog, before copying or moving into it failed
    var created by remember { mutableStateOf<Workspace?>(null) }
    var workspaceName by remember { mutableStateOf(if (mode == FileDialogMode.Share) filename else "") }
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(Workspace.ROLE_EDITOR) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val targets = (editable + listOfNotNull(created)).distinctBy { it.id }
    val target = targets.firstOrNull { it.id == targetId }
    val isNew = targetId == null
    val losingAccess = source.members.count { it.userId != user?.id }
        .takeIf { mode != FileDialogMode.Copy && targetId != source.id } ?: 0

    fun submit() {
        busy = true
        error = null
        vm.transfer(
            source, filename,
            copy = mode == FileDialogMode.Copy,
            target = if (target != null) TransferTarget.Existing(target) else TransferTarget.New(workspaceName, email, role),
            targetFilename = name,
        ) { result ->
            busy = false
            result.created?.let {
                created = it
                targetId = it.id
            }
            when {
                result.error == null -> onDismiss()
                result.nameTaken -> {
                    error = "${result.error}. Choose another name."
                    name = "${name.trim()} (copy)"
                }
                else -> error = result.error
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(mode.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                // without user management there is only one workspace
                if (mode != FileDialogMode.Rename && user != null) {
                    WorkspacePicker(targets, targetId, onSelect = { targetId = it?.id }, offerNew = true)
                }
                if (isNew) {
                    OutlinedTextField(value = workspaceName, onValueChange = { workspaceName = it }, label = { Text("Name of the new workspace") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    EmailField(email, "Share with (email, optional)") { email = it }
                    RoleRow(role) { role = it }
                }
                if (losingAccess > 0) {
                    Message("${plural(losingAccess, "other member")} of \"${source.name}\" will lose access to this file.", AppColors.important)
                }
                Message(error, AppColors.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && name.isNotBlank() && (target != null || (isNew && workspaceName.isNotBlank())),
                onClick = ::submit,
            ) { Text(if (losingAccess > 0) "${mode.button} anyway" else mode.button) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
fun EmailField(email: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = email, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
    )
}

@Composable
fun RoleRow(role: String, onSelect: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Role", style = AppType.small)
        RolePicker(role, onSelect)
    }
}

@Composable
fun DeleteFileDialog(workspace: Workspace, filename: String, user: User?, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val others = workspace.members.count { it.userId != user?.id }
    ConfirmDialog(
        title = "Delete file?",
        text = "\"$filename\" is moved to the trash." +
            if (others > 0) " It is also deleted for ${plural(others, "other member")} of \"${workspace.name}\"." else "",
        confirm = "Delete", onConfirm = onDelete, onDismiss = onDismiss,
    )
}

/** Asks for a name and - with more than one editable workspace - where to create the file ([preselected]). */
@Composable
fun NewFileDialog(vm: TodoViewModel, preselected: Workspace?, onDismiss: () -> Unit) {
    val editable = vm.workspaces.map { it.workspace }.filter { it.canEdit }
    var name by remember { mutableStateOf("") }
    var workspace by remember {
        mutableStateOf(editable.firstOrNull { it.id == (preselected ?: vm.open?.workspace)?.id } ?: editable.firstOrNull())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New file") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                if (editable.size > 1) WorkspacePicker(editable, workspace?.id, onSelect = { workspace = it })
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && workspace != null,
                onClick = { workspace?.let { vm.createFile(it, name) }; onDismiss() },
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NewWorkspaceDialog(vm: TodoViewModel, onCreated: (Workspace) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("New workspace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Files in a shared workspace are visible to all its members.", style = AppType.small)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                Message(error, AppColors.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    vm.createWorkspace(name) { created, failure ->
                        busy = false
                        error = failure
                        if (created != null) {
                            onDismiss()
                            onCreated(created)
                        }
                    }
                },
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}
