package com.tfassbender.todo.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.R
import com.tfassbender.todo.data.remote.User
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType

/** Where the drawer leads to. */
interface DrawerNavigation {
    fun openFile(workspace: Workspace, filename: String)
    fun fileDialog(mode: FileDialogMode, workspace: Workspace, filename: String)
    fun deleteFile(workspace: Workspace, filename: String)
    fun newFile()
    fun newWorkspace()
    fun search()
    fun workspace(workspace: Workspace)
    fun account()
    fun changeServer()
}

/**
 * The file list, like the web sidebar: personal files first, then one collapsible group per shared workspace. Hidden
 * files and workspaces only appear in "Show hidden" mode, with a checkbox to show them again.
 */
@Composable
fun FileDrawer(vm: TodoViewModel, user: User?, navigation: DrawerNavigation) {
    val scroll = rememberScrollState()
    val viewport = remember(scroll) { DrawerViewport(scroll) }

    Column(Modifier.fillMaxHeight().padding(vertical = 12.dp)) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text("TODO", style = AppType.title)
                Text(user?.let { "${it.displayName} · ${it.email}" } ?: "No login (single user)", style = AppType.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = navigation::search) { Icon(painterResource(R.drawable.ic_search), contentDescription = "Search") }
        }
        HorizontalDivider(color = AppColors.border, modifier = Modifier.padding(vertical = 8.dp))

        Column(Modifier.weight(1f).onGloballyPositioned { viewport.coordinates = it }.verticalScroll(scroll)) {
            for ((workspace, files) in vm.workspaces) {
                if (workspace.hidden && !vm.showHidden) continue
                val collapsed = !workspace.personal && workspace.id in vm.collapsed
                if (!workspace.personal) {
                    WorkspaceHeader(
                        workspace, collapsed, vm.showHidden,
                        onToggle = { vm.toggleCollapsed(workspace) },
                        onSetHidden = { vm.setWorkspaceHidden(workspace, it) },
                        onSettings = { navigation.workspace(workspace) },
                    )
                }
                if (collapsed) continue

                val shown = files.filter { vm.showHidden || !it.hidden }
                if (!workspace.personal && shown.isEmpty()) {
                    Text("No files", style = AppType.small.copy(fontStyle = FontStyle.Italic), modifier = Modifier.padding(start = 28.dp, top = 4.dp, bottom = 4.dp))
                }
                FileGroup(
                    files = shown,
                    selected = vm.open?.takeIf { it.workspace.id == workspace.id }?.filename,
                    showHidden = vm.showHidden,
                    actions = fileActions(workspace, sharing = user != null),
                    viewport = viewport,
                    onOpen = { navigation.openFile(workspace, it.filename) },
                    onAction = { file, action ->
                        when (action) {
                            FileAction.Rename -> navigation.fileDialog(FileDialogMode.Rename, workspace, file.filename)
                            FileAction.Copy -> navigation.fileDialog(FileDialogMode.Copy, workspace, file.filename)
                            FileAction.Move -> navigation.fileDialog(FileDialogMode.Move, workspace, file.filename)
                            FileAction.Share -> navigation.fileDialog(FileDialogMode.Share, workspace, file.filename)
                            FileAction.ToggleHidden -> vm.setHidden(workspace, file.filename, !file.hidden)
                            FileAction.Delete -> navigation.deleteFile(workspace, file.filename)
                        }
                    },
                    onReorder = { vm.reorder(workspace, it) },
                )
            }
        }

        HorizontalDivider(color = AppColors.border, modifier = Modifier.padding(vertical = 8.dp))
        DrawerAction(R.drawable.ic_plus, "New file", navigation::newFile)
        if (user != null) DrawerAction(R.drawable.ic_users, "New workspace", navigation::newWorkspace)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_eye_off), null, Modifier.size(20.dp), tint = AppColors.textMuted)
            Text("Show hidden", style = AppType.body, modifier = Modifier.padding(start = 16.dp).weight(1f))
            Switch(checked = vm.showHidden, onCheckedChange = { vm.toggleShowHidden() })
        }
        if (user != null) DrawerAction(R.drawable.ic_user, "Account", navigation::account)
        else DrawerAction(R.drawable.ic_sync, "Change server", navigation::changeServer)
    }
}

/** Viewers can copy a file (into a workspace they can edit) and hide it, but not change it. */
private fun fileActions(workspace: Workspace, sharing: Boolean) = FileAction.entries.filter {
    when (it) {
        FileAction.Copy, FileAction.ToggleHidden -> true
        FileAction.Rename, FileAction.Delete -> workspace.canEdit
        FileAction.Move, FileAction.Share -> workspace.canEdit && sharing
    }
}

@Composable
private fun WorkspaceHeader(workspace: Workspace, collapsed: Boolean, showHidden: Boolean, onToggle: () -> Unit, onSetHidden: (Boolean) -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp)
            .clickable(onClickLabel = if (collapsed) "Expand" else "Collapse", onClick = onToggle)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(16.dp).rotate(if (collapsed) -90f else 0f), tint = AppColors.accent)
        if (showHidden) Checkbox(checked = !workspace.hidden, onCheckedChange = { onSetHidden(!it) })
        Text(workspace.name, style = AppType.section, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (workspace.role == Workspace.ROLE_VIEWER) Icon(painterResource(R.drawable.ic_eye), "view only", Modifier.size(14.dp), tint = AppColors.textMuted)
        if (workspace.hidden) Text("(hidden)", style = AppType.subtitle)
        Spacer(Modifier.weight(0.01f))
        IconButton(onClick = onSettings, modifier = Modifier.size(42.dp)) {
            Icon(painterResource(R.drawable.ic_sliders), contentDescription = "Workspace ${workspace.name}", Modifier.size(18.dp), tint = AppColors.textMuted)
        }
    }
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
