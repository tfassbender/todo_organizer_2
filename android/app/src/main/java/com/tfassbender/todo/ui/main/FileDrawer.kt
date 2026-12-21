package com.tfassbender.todo.ui.main

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.R
import com.tfassbender.todo.data.remote.TodoFile
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

/**
 * The file list, like the web sidebar: personal files first, then one group per shared workspace. Hidden files and
 * workspaces only appear in "Show hidden" mode, with a checkbox to show them again. Long press: hide a file.
 */
@Composable
fun FileDrawer(
    vm: TodoViewModel,
    user: User?,
    onOpen: (Workspace, String) -> Unit,
    onNewFile: () -> Unit,
    onLogout: () -> Unit,
    onChangeServer: () -> Unit,
) {
    Column(Modifier.fillMaxHeight().padding(vertical = 12.dp)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text("TODO", style = AppType.title)
            Text(user?.let { "${it.displayName} · ${it.email}" } ?: "No login (single user)", style = AppType.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        HorizontalDivider(color = AppColors.border, modifier = Modifier.padding(vertical = 8.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            for ((workspace, files) in vm.workspaces) {
                if (workspace.hidden && !vm.showHidden) continue
                val shown = files.filter { vm.showHidden || !it.hidden }
                if (!workspace.personal) WorkspaceHeader(workspace)
                if (!workspace.personal && shown.isEmpty()) {
                    Text("No files", style = AppType.small.copy(fontStyle = FontStyle.Italic), modifier = Modifier.padding(start = 28.dp, top = 4.dp, bottom = 4.dp))
                }
                for (file in shown) {
                    FileRow(
                        file = file,
                        selected = vm.open?.workspace?.id == workspace.id && vm.open?.filename == file.filename,
                        showHidden = vm.showHidden,
                        onOpen = { onOpen(workspace, file.filename) },
                        onSetHidden = { hidden -> vm.setHidden(workspace, file.filename, hidden) },
                    )
                }
            }
        }

        HorizontalDivider(color = AppColors.border, modifier = Modifier.padding(vertical = 8.dp))
        DrawerAction(R.drawable.ic_plus, "New file", onNewFile)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_eye_off), null, Modifier.size(20.dp), tint = AppColors.textMuted)
            Text("Show hidden", style = AppType.body, modifier = Modifier.padding(start = 16.dp).weight(1f))
            Switch(checked = vm.showHidden, onCheckedChange = { vm.toggleShowHidden() })
        }
        if (user != null) DrawerAction(R.drawable.ic_logout, "Log out", onLogout)
        else DrawerAction(R.drawable.ic_sync, "Change server", onChangeServer)
    }
}

@Composable
private fun WorkspaceHeader(workspace: Workspace) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(workspace.name, style = AppType.section, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (workspace.role == "viewer") Icon(painterResource(R.drawable.ic_eye), "view only", Modifier.size(14.dp), tint = AppColors.textMuted)
        if (workspace.hidden) Text("(hidden)", style = AppType.subtitle)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(file: TodoFile, selected: Boolean, showHidden: Boolean, onOpen: () -> Unit, onSetHidden: (Boolean) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) AppColors.surfaceHigh else Color.Transparent)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(horizontal = 12.dp, vertical = if (showHidden) 2.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showHidden) Checkbox(checked = !file.hidden, onCheckedChange = { onSetHidden(!it) })
            FileIcon(file)
            Spacer(Modifier.size(12.dp))
            Text(
                file.filename, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = if (file.hidden) AppType.body.copy(color = AppColors.textMuted, fontStyle = FontStyle.Italic) else AppType.body,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(if (file.hidden) "Show" else "Hide") },
                leadingIcon = { Icon(painterResource(if (file.hidden) R.drawable.ic_eye else R.drawable.ic_eye_off), null) },
                onClick = { menu = false; onSetHidden(!file.hidden) },
            )
        }
    }
}

/** The file's state like the web app's icons: important > question > open todos > all done. */
@Composable
fun FileIcon(file: TodoFile) {
    val (icon, tint) = when (file.icon) {
        "icon_important_small.png" -> R.drawable.ic_alert_circle to AppColors.important
        "icon_question_small.png" -> R.drawable.ic_help to AppColors.question
        "icon_done_small.png" -> R.drawable.ic_check_circle to AppColors.done
        "icon_todo_small.png" -> R.drawable.ic_circle to AppColors.text
        else -> R.drawable.ic_circle to AppColors.lineNumber // hidden files come without content
    }
    Icon(painterResource(icon), null, Modifier.size(20.dp), tint = tint)
}

@Composable
private fun DrawerAction(icon: Int, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = AppColors.textMuted)
        Text(label, style = AppType.body, modifier = Modifier.padding(start = 16.dp))
    }
}

/** Asks for a name and - with more than one editable workspace - where to create the file. */
@Composable
fun NewFileDialog(vm: TodoViewModel, onDismiss: () -> Unit) {
    val editable = vm.workspaces.map { it.workspace }.filter { it.canEdit }
    var name by remember { mutableStateOf("") }
    var workspace by remember {
        mutableStateOf(editable.firstOrNull { it.id == vm.open?.workspace?.id } ?: editable.firstOrNull())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New file") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                if (editable.size > 1) {
                    Text("Workspace", style = AppType.small)
                    for (ws in editable) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                .background(if (ws == workspace) AppColors.surfaceHigh else Color.Transparent)
                                .clickable { workspace = ws }.padding(10.dp),
                        ) { Text(if (ws.personal) "Personal" else ws.name, style = AppType.body) }
                    }
                }
                Spacer(Modifier.height(2.dp))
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
