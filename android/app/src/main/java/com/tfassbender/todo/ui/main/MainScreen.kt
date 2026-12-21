package com.tfassbender.todo.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tfassbender.todo.AppContainer
import com.tfassbender.todo.R
import com.tfassbender.todo.ui.SessionState
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    container: AppContainer,
    session: SessionState.Ready,
    onLogout: () -> Unit,
    onChangeServer: () -> Unit,
    onSessionExpired: () -> Unit,
) {
    val vm: TodoViewModel = viewModel(
        key = "${session.api.serverUrl}|${session.user?.id}",
        factory = TodoViewModel.factory(session.api, session.lineTypes, container.sessionStore, onSessionExpired),
    )
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onAppPaused() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onAppResumed() }

    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    var newFileDialog by remember { mutableStateOf(false) }

    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it)
            vm.message = null
        }
    }
    // nothing to show yet: let the user pick a file
    LaunchedEffect(vm.loading, vm.open) {
        if (!vm.loading && vm.open == null) drawerOpen = true
    }

    SideDrawer(
        open = drawerOpen,
        onClose = { drawerOpen = false },
        drawer = {
            FileDrawer(
                vm = vm,
                user = session.user,
                onOpen = { ws, filename ->
                    vm.openFile(ws, filename)
                    drawerOpen = false
                },
                onNewFile = { newFileDialog = true },
                onLogout = onLogout,
                onChangeServer = onChangeServer,
            )
        },
    ) {
        Scaffold(
            containerColor = AppColors.bg,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = AppColors.bg),
                    navigationIcon = {
                        IconButton(onClick = { drawerOpen = true }) {
                            Icon(painterResource(R.drawable.ic_menu), contentDescription = "Files")
                        }
                    },
                    title = { TopBarTitle(vm) },
                    actions = { TopBarActions(vm, onLogout = onLogout, loggedIn = session.user != null) },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                StatusBanner(vm)
                val file = vm.open
                when {
                    vm.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    file == null -> EmptyState()
                    vm.hybrid -> HybridView(vm, Modifier.weight(1f))
                    else -> EditorWithToolbar(vm, Modifier.weight(1f))
                }
            }
        }
    }

    if (vm.conflict) ConflictDialog(vm.open?.filename.orEmpty(), vm::resolveConflict)
    if (newFileDialog) NewFileDialog(vm, onDismiss = { newFileDialog = false })
}

@Composable
private fun TopBarTitle(vm: TodoViewModel) {
    val file = vm.open
    Column {
        Text(file?.filename ?: "TODO", style = AppType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (file != null) {
            Text(if (file.workspace.personal) "Personal" else file.workspace.name, style = AppType.subtitle, maxLines = 1)
        }
    }
}

@Composable
private fun TopBarActions(vm: TodoViewModel, onLogout: () -> Unit, loggedIn: Boolean) {
    val file = vm.open
    if (file != null && !vm.readOnly) {
        if (vm.hybrid) {
            IconButton(onClick = vm::toggleView) { Icon(painterResource(R.drawable.ic_pencil), contentDescription = "Text view") }
        } else {
            IconButton(onClick = vm::undo, enabled = vm.canUndo) { Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo") }
        }
    }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), contentDescription = "More") }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        if (file != null) {
            DropdownMenuItem(
                text = { Text(if (vm.hybrid) "Text view" else "List view") },
                leadingIcon = { Icon(painterResource(if (vm.hybrid) R.drawable.ic_pencil else R.drawable.ic_list), null) },
                onClick = { menu = false; vm.toggleView() },
            )
            DropdownMenuItem(
                text = { Text("Open all files in this view") },
                onClick = { menu = false; vm.makeCurrentViewDefault() },
            )
        }
        DropdownMenuItem(
            text = { Text("Reload") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_sync), null) },
            onClick = { menu = false; scope.launch { vm.flush(); vm.onAppResumed() } },
        )
        if (loggedIn) {
            DropdownMenuItem(
                text = { Text("Log out") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_logout), null) },
                onClick = { menu = false; scope.launch { vm.flush(); onLogout() } },
            )
        }
    }
}

@Composable
private fun StatusBanner(vm: TodoViewModel) {
    val text = when {
        vm.open == null -> null
        vm.saveState == SaveState.Gone -> "This file was moved or deleted - changes aren't saved. Copy your text before you leave."
        vm.saveState == SaveState.Offline -> "Offline - your changes are saved as soon as the server is reachable."
        vm.readOnly -> "You can only view this file"
        else -> null
    } ?: return
    Row(
        Modifier.fillMaxWidth().background(AppColors.surfaceHigh).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(if (vm.readOnly) R.drawable.ic_eye else R.drawable.ic_alert_circle), null, Modifier.size(18.dp), tint = AppColors.textMuted)
        Text(text, style = AppType.small.copy(color = AppColors.text))
    }
}

@Composable
private fun EmptyState() {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text("Open a file from the menu, or create a new one.", style = AppType.small)
    }
}

@Composable
private fun ConflictDialog(filename: String, onResolve: (keepMine: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Changed elsewhere") },
        text = { Text("\"$filename\" was changed on another device since you opened it. Keep your version (overwrites the other change) or load the other version (discards your recent edits)?") },
        confirmButton = { TextButton(onClick = { onResolve(true) }) { Text("Keep mine") } },
        dismissButton = { TextButton(onClick = { onResolve(false) }) { Text("Load theirs") } },
    )
}
