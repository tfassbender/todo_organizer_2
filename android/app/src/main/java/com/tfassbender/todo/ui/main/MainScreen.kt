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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tfassbender.todo.AppContainer
import com.tfassbender.todo.R
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.ui.SessionState
import com.tfassbender.todo.ui.SessionViewModel
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import kotlinx.coroutines.launch

private const val PAGE_SEARCH = "search"
private const val PAGE_SETTINGS = "settings"
private const val PAGE_WORKSPACE = "workspace:" // followed by the id
private const val PAGE_TRASH = "trash:" // followed by the id of the workspace
private const val PAGE_HISTORY = "history:" // followed by the key of the file (OpenFile.key)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(container: AppContainer, session: SessionState.Ready, account: SessionViewModel) {
    val vm: TodoViewModel = viewModel(
        key = "${session.connection}|${session.user?.id}",
        factory = TodoViewModel.factory(session.api, session.lineTypes, container.sessionStore, onSessionExpired = { account.sessionExpired(session.api) }),
    )
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onAppPaused() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onAppResumed() }

    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var newFileDialog by remember { mutableStateOf(false) }
    var newFileWorkspace by remember { mutableStateOf<Workspace?>(null) }
    var newWorkspaceDialog by remember { mutableStateOf(false) }
    var fileDialog by remember { mutableStateOf<FileDialogRequest?>(null) }
    var deleteRequest by remember { mutableStateOf<OpenFile?>(null) }
    var leaveUnsaved by remember { mutableStateOf<(() -> Unit)?>(null) }

    /** Saves before an action that ends the session or leaves the server; asks if that doesn't work. */
    fun leaving(action: () -> Unit) {
        scope.launch {
            when {
                vm.flush() -> action()
                vm.conflict -> Unit // its dialog is open and has to be answered first
                else -> leaveUnsaved = action
            }
        }
    }

    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it, duration = if (it.length > 60) SnackbarDuration.Long else SnackbarDuration.Short)
            vm.message = null
        }
    }
    LaunchedEffect(vm.deleted) {
        vm.deleted?.let {
            val result = snackbar.showSnackbar("\"${it.file.filename}\" was deleted.", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) vm.undoDelete(it)
            if (vm.deleted == it) vm.deleted = null
        }
    }
    // the editor's keyboard would cover the lower part of the drawer
    val focusManager = LocalFocusManager.current
    LaunchedEffect(drawerOpen) { if (drawerOpen) focusManager.clearFocus() }

    // nothing to show yet: let the user pick a file
    LaunchedEffect(vm.loading, vm.open) {
        if (!vm.loading && vm.open == null) drawerOpen = true
    }

    val navigation = object : DrawerNavigation {
        override fun openFile(workspace: Workspace, filename: String) {
            vm.openFile(workspace, filename)
            drawerOpen = false
        }
        override fun fileDialog(mode: FileDialogMode, workspace: Workspace, filename: String) {
            fileDialog = FileDialogRequest(mode, workspace, filename)
        }
        override fun deleteFile(workspace: Workspace, filename: String) {
            deleteRequest = OpenFile(workspace, filename)
        }
        override fun newFile(workspace: Workspace?) {
            newFileWorkspace = workspace
            newFileDialog = true
        }
        override fun newWorkspace() { newWorkspaceDialog = true }
        override fun search() { page = PAGE_SEARCH }
        override fun workspace(workspace: Workspace) { page = PAGE_WORKSPACE + workspace.id }
        override fun history(workspace: Workspace, filename: String) { page = PAGE_HISTORY + OpenFile(workspace, filename).key }
        override fun trash(workspace: Workspace) { page = PAGE_TRASH + workspace.id }
        override fun settings() { page = PAGE_SETTINGS }
    }

    Box(Modifier.fillMaxSize()) {
        SideDrawer(
            open = drawerOpen,
            onClose = { drawerOpen = false },
            drawer = { FileDrawer(vm, session.user, navigation) },
        ) {
            Scaffold(
                containerColor = AppColors.bg,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = AppColors.bg),
                        navigationIcon = {
                            IconButton(onClick = { drawerOpen = true }) {
                                Icon(painterResource(R.drawable.ic_menu), contentDescription = "Files")
                            }
                        },
                        title = { TopBarTitle(vm) },
                        actions = {
                            TopBarActions(vm, onSearch = { page = PAGE_SEARCH }, onHistory = { page = PAGE_HISTORY + it.key }, onLogout = { leaving(account::logout) }, loggedIn = session.user != null)
                        },
                    )
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                    StatusBanner(vm)
                    val file = vm.open
                    when {
                        vm.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        file == null -> EmptyState()
                        else -> PullToRefreshBox(isRefreshing = vm.refreshing, onRefresh = vm::refreshAll, modifier = Modifier.weight(1f)) {
                            if (vm.hybrid) HybridView(vm, Modifier.fillMaxSize()) else EditorWithToolbar(vm, Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        page?.let { current ->
            val back = { page = null }
            when {
                current == PAGE_SEARCH -> SearchPage(
                    vm,
                    onOpen = {
                        vm.openFile(it.workspace, it.filename, it.hit.lineIndex)
                        page = null
                        drawerOpen = false
                    },
                    onBack = back,
                )
                current == PAGE_SETTINGS -> SettingsPage(
                    account, session.user, session.api.serverUrl, vm.serverVersion, ::leaving,
                    openMode = vm.openMode, onOpenMode = vm::changeOpenMode,
                    onNameChanged = vm::reload, // the member lists show the name, too
                    onBack = back,
                )
                current.startsWith(PAGE_HISTORY) -> {
                    val (workspaceId, filename) = current.removePrefix(PAGE_HISTORY).split('/', limit = 2)
                    vm.workspaces.firstOrNull { it.workspace.id == workspaceId }?.let { HistoryPage(vm, it.workspace, filename, back) }
                }
                current.startsWith(PAGE_TRASH) -> {
                    val workspaceId = current.removePrefix(PAGE_TRASH)
                    vm.workspaces.firstOrNull { it.workspace.id == workspaceId }?.let { TrashPage(vm, it.workspace, back) }
                }
                session.user == null -> Unit // sharing needs user management
                else -> WorkspacePage(vm, session.user, current.removePrefix(PAGE_WORKSPACE), back)
            }
        }

        // above the drawer and the pages, because their actions show messages, too
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
    }

    if (newFileDialog) NewFileDialog(vm, newFileWorkspace, onDismiss = { newFileDialog = false })
    if (newWorkspaceDialog) {
        NewWorkspaceDialog(vm, onCreated = { page = PAGE_WORKSPACE + it.id }, onDismiss = { newWorkspaceDialog = false })
    }
    fileDialog?.let { FileDialog(vm, session.user, it, onDismiss = { fileDialog = null }) }
    deleteRequest?.let {
        DeleteFileDialog(it.workspace, it.filename, session.user, onDelete = { vm.deleteFile(it.workspace, it.filename) }, onDismiss = { deleteRequest = null })
    }
    leaveUnsaved?.let { action ->
        ConfirmDialog(
            "Unsaved changes", "Your last changes to \"${vm.open?.filename.orEmpty()}\" couldn't be saved. If you continue, they are lost.", "Continue",
            onConfirm = { vm.discardChanges(); action() }, onDismiss = { leaveUnsaved = null },
        )
    }
    // last, so that it is above the other dialogs
    if (vm.conflict) ConflictDialog(vm.open?.filename.orEmpty(), vm::resolveConflict)
}

@Composable
private fun TopBarTitle(vm: TodoViewModel) {
    val file = vm.open
    Column {
        Text(file?.filename ?: "TODO", style = AppType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (file != null) {
            Text(file.workspace.label, style = AppType.subtitle, maxLines = 1)
        }
    }
}

@Composable
private fun TopBarActions(vm: TodoViewModel, onSearch: () -> Unit, onHistory: (OpenFile) -> Unit, onLogout: () -> Unit, loggedIn: Boolean) {
    val file = vm.open
    if (file != null) {
        if (!vm.hybrid && !vm.readOnly) {
            IconButton(onClick = vm::undo, enabled = vm.canUndo) { Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo") }
        }
        IconButton(onClick = vm::toggleView) {
            Icon(painterResource(if (vm.hybrid) R.drawable.ic_pencil else R.drawable.ic_list), contentDescription = if (vm.hybrid) "Text view" else "List view")
        }
    }
    var menu by remember { mutableStateOf(false) }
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
                onClick = { menu = false; vm.openAllInCurrentView() },
            )
            DropdownMenuItem(
                text = { Text("History") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_history), null) },
                onClick = { menu = false; onHistory(file) },
            )
        }
        DropdownMenuItem(
            text = { Text("Search") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            onClick = { menu = false; onSearch() },
        )
        DropdownMenuItem(
            text = { Text("Refresh") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_sync), null) },
            onClick = { menu = false; vm.refreshAll() },
        )
        if (loggedIn) {
            DropdownMenuItem(
                text = { Text("Log out") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_logout), null) },
                onClick = { menu = false; onLogout() },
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
