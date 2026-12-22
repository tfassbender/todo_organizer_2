package com.tfassbender.todo.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.R
import com.tfassbender.todo.data.remote.Member
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.ui.setup.Message
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

/** A shared workspace: name, members with roles, hide, leave, delete. Only owners can change more than their own view. */
@Composable
fun WorkspacePage(vm: TodoViewModel, user: User, workspaceId: String, onBack: () -> Unit) {
    val current = vm.workspaces.firstOrNull { it.workspace.id == workspaceId }
    if (current == null) {
        // left, deleted, or removed by an owner
        if (!vm.loading) LaunchedEffect(Unit) { onBack() }
        return
    }
    val workspace = current.workspace
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }

    /** One request at a time; the page shows the result, because a successful one reloads the workspaces. */
    fun run(onSuccess: () -> Unit = {}, request: ((String?) -> Unit) -> Unit) {
        busy = true
        error = null
        request { failure ->
            busy = false
            error = failure
            if (failure == null) onSuccess()
        }
    }

    Page(workspace.name, onBack) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Message(error, AppColors.error)

            if (workspace.isOwner) {
                var name by remember(workspace.name) { mutableStateOf(workspace.name) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(
                        enabled = !busy && name.isNotBlank() && name.trim() != workspace.name,
                        onClick = { run { done -> vm.renameWorkspace(workspace, name, done) } },
                    ) { Text("Rename") }
                }
            }

            Text("Members", style = AppType.section)
            for (member in workspace.members) {
                MemberRow(
                    member, isUser = member.userId == user.id, owner = workspace.isOwner, enabled = !busy,
                    onRole = { role -> run { done -> vm.changeRole(workspace, member.userId, role, done) } },
                    onRemove = {
                        confirm = Confirmation("Remove member?", "${member.displayName} loses access to the files of \"${workspace.name}\".", "Remove") {
                            run { done -> vm.removeMember(workspace, member.userId, done) }
                        }
                    },
                )
            }

            if (workspace.isOwner) {
                var email by remember { mutableStateOf("") }
                var role by remember { mutableStateOf(Workspace.ROLE_EDITOR) }
                HorizontalDivider(color = AppColors.border)
                Text("Add a member", style = AppType.section)
                Text("The person needs an account on this server. The workspace then appears in their file list.", style = AppType.small)
                EmailField(email, "Email") { email = it }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    RoleRow(role) { role = it }
                    Button(
                        enabled = !busy && email.isNotBlank(),
                        onClick = { run(onSuccess = { email = "" }) { done -> vm.addMember(workspace, email, role, done) } },
                    ) { Text("Add") }
                }
            }

            HorizontalDivider(color = AppColors.border)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Show in the file list", style = AppType.body, modifier = Modifier.weight(1f))
                Switch(
                    checked = !workspace.hidden, enabled = !busy,
                    onCheckedChange = { shown -> run { done -> vm.setWorkspaceHidden(workspace, !shown, done) } },
                )
            }
            TextButton(enabled = !busy, onClick = {
                confirm = Confirmation("Leave workspace?", "You lose access to the files of \"${workspace.name}\".", "Leave") {
                    run { done -> vm.leaveWorkspace(workspace, user.id, done) }
                }
            }) { Text("Leave workspace") }
            if (workspace.isOwner) {
                TextButton(enabled = !busy, onClick = {
                    confirm = Confirmation(
                        "Delete workspace?",
                        "\"${workspace.name}\" is deleted with its ${plural(current.files.size, "file")}. All members lose access. This can't be undone.",
                        "Delete",
                    ) { run { done -> vm.deleteWorkspace(workspace, done) } }
                }) { Text("Delete workspace", color = AppColors.error) }
            }
        }
    }

    confirm?.let { ConfirmDialog(it.title, it.text, it.button, onConfirm = it.action, onDismiss = { confirm = null }) }
}

private class Confirmation(val title: String, val text: String, val button: String, val action: () -> Unit)

@Composable
private fun MemberRow(member: Member, isUser: Boolean, owner: Boolean, enabled: Boolean, onRole: (String) -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            member.displayName + if (isUser) " (you)" else "",
            style = AppType.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (owner) RolePicker(member.role, onRole, enabled) else Text(member.role, style = AppType.small)
        if (owner && !isUser) {
            IconButton(onClick = onRemove, enabled = enabled) {
                Icon(painterResource(R.drawable.ic_x), contentDescription = "Remove ${member.displayName}", Modifier.size(20.dp), tint = AppColors.textMuted)
            }
        }
    }
}
