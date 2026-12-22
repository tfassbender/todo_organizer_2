package com.tfassbender.todo.ui.main

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tfassbender.todo.data.SessionStore
import com.tfassbender.todo.data.remote.ApiError
import com.tfassbender.todo.data.remote.ApiResult
import com.tfassbender.todo.data.remote.TodoApi
import com.tfassbender.todo.data.remote.FileVersion
import com.tfassbender.todo.data.remote.TodoFile
import com.tfassbender.todo.data.remote.Trash
import com.tfassbender.todo.data.remote.TrashedFile
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.data.remote.describe
import com.tfassbender.todo.domain.FileOrder
import com.tfassbender.todo.domain.LineTypes
import com.tfassbender.todo.domain.PrefixToggle
import com.tfassbender.todo.domain.TodoLine
import com.tfassbender.todo.domain.SearchHit
import com.tfassbender.todo.domain.TodoLines
import com.tfassbender.todo.domain.TodoSearch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class WorkspaceFiles(val workspace: Workspace, val files: List<TodoFile>)

data class OpenFile(val workspace: Workspace, val filename: String) {
    val key get() = "${workspace.id}/$filename"
}

/** Where a file is copied or moved to. */
sealed interface TransferTarget {
    data class Existing(val workspace: Workspace) : TransferTarget

    /** Creates the workspace first and adds a member, if [email] isn't blank. */
    data class New(val name: String, val email: String, val role: String) : TransferTarget
}

/** [created]: the new workspace - it stays when copying or moving into it failed, so a retry must use it. */
data class TransferResult(val error: String?, val nameTaken: Boolean = false, val created: Workspace? = null)

data class DeletedFile(val workspace: Workspace, val file: TrashedFile)

data class SearchResult(val workspace: Workspace, val filename: String, val hit: SearchHit)

enum class SaveState { Saved, Pending, Saving, Offline, Gone }

/**
 * The files of all workspaces and the open file. Saving works like in the web app: every change is saved after a
 * short pause, with the version of the last load/save, so a change made elsewhere in the meantime ends in a conflict
 * (keep mine / load theirs) instead of being overwritten.
 */
class TodoViewModel(
    private val api: TodoApi,
    val lineTypes: LineTypes,
    private val store: SessionStore,
    private val onSessionExpired: () -> Unit,
) : ViewModel() {

    val todoLines = TodoLines(lineTypes)

    var workspaces by mutableStateOf<List<WorkspaceFiles>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    /** While a refresh the user asked for is running. */
    var refreshing by mutableStateOf(false)
        private set
    /** "Edit visibility" mode: the drawer lists everything, with checkboxes. */
    var showHidden by mutableStateOf(false)
        private set

    var serverVersion by mutableStateOf<String?>(null)
        private set

    /** Ids of the workspaces whose files are folded away. */
    var collapsed by mutableStateOf<Set<String>>(emptySet())
        private set

    var open by mutableStateOf<OpenFile?>(null)
        private set
    var editor by mutableStateOf(TextFieldValue(""))
        private set
    var saveState by mutableStateOf(SaveState.Saved)
        private set
    var conflict by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set

    /** Grows whenever the content is replaced from the server, so line-based UI state (an open edit card) resets. */
    var contentGeneration by mutableStateOf(0)
        private set

    /** The line (index) the view should scroll to, after opening a search result. */
    var jumpLine by mutableStateOf<Int?>(null)
        private set

    /** A short message for the snackbar. */
    var message by mutableStateOf<String?>(null)

    /** The file that was just deleted, for "Undo" in the snackbar. */
    var deleted by mutableStateOf<DeletedFile?>(null)

    var preferredView by mutableStateOf(VIEW_EDITOR)
        private set
    private var switched by mutableStateOf<Set<String>>(emptySet())

    private var version: String? = null
    private var dirty = false
    private val saveMutex = Mutex()
    private var saveJob: Job? = null

    private val undoStack = ArrayDeque<TextFieldValue>()
    private var lastUndoPush = 0L

    val readOnly: Boolean get() = open?.workspace?.canEdit == false

    /** The list view, if it is the user's default (server) xor the file was switched (this device). */
    val hybrid: Boolean get() = open?.let { (preferredView == VIEW_HYBRID) != (it.key in switched) } ?: false

    init {
        viewModelScope.launch {
            switched = store.switchedFiles()
            collapsed = store.collapsedWorkspaces()
            refresh(openFirst = true)
            serverVersion = (api.version() as? ApiResult.Success)?.value?.version
        }
    }

    // --- files ---

    suspend fun refresh(openFirst: Boolean = false) {
        when (val result = api.workspaces()) {
            is ApiResult.Failure -> handle(result.error)
            is ApiResult.Success -> {
                val loaded = mutableListOf<WorkspaceFiles>()
                for (ws in result.value) {
                    when (val files = api.files(ws.id)) {
                        is ApiResult.Success -> loaded += WorkspaceFiles(ws, files.value)
                        is ApiResult.Failure -> return handle(files.error).also { loading = false }
                    }
                }
                workspaces = loaded
                (api.settings() as? ApiResult.Success)?.let { preferredView = it.value.preferredView }

                // the open file may have been moved, deleted, or its workspace left
                open?.let { file ->
                    val ws = loaded.firstOrNull { it.workspace.id == file.workspace.id }
                    if (ws == null || ws.files.none { it.filename == file.filename }) {
                        if (!dirty) closeFile("\"${file.filename}\" was moved or deleted in the meantime.")
                    } else {
                        open = file.copy(workspace = ws.workspace) // the role may have changed
                    }
                }
                // load it before the loading state ends, otherwise the drawer opens for a moment
                if (openFirst && open == null) {
                    val last = store.lastFile()
                    val files = loaded.flatMap { ws -> ws.files.map { ws.workspace to it } }
                    val file = files.firstOrNull { (ws, file) -> "${ws.id}/${file.filename}" == last } ?: visibleFiles().firstOrNull()
                    file?.let { (ws, file) -> load(ws, file.filename) }
                }
            }
        }
        loading = false
    }

    fun visibleFiles(): List<Pair<Workspace, TodoFile>> = workspaces
        .filter { !it.workspace.hidden }
        .flatMap { ws -> ws.files.filter { !it.hidden }.map { ws.workspace to it } }

    /** Opens a file, and with [line] (index) scrolls to that line. */
    fun openFile(workspace: Workspace, filename: String, line: Int? = null) {
        if (conflict) return
        viewModelScope.launch { switchTo(workspace, filename, line) }
    }

    private suspend fun switchTo(workspace: Workspace, filename: String, line: Int? = null) {
        flush()
        // loading another file now would throw the unsaved text away
        if (conflict) return
        if (saveState == SaveState.Offline) {
            message = UNSAVED
            return
        }
        load(workspace, filename, line)
    }

    private suspend fun load(workspace: Workspace, filename: String, line: Int? = null) {
        when (val result = api.file(workspace.id, filename)) {
            is ApiResult.Failure -> handle(result.error)
            is ApiResult.Success -> {
                val file = OpenFile(workspace, filename)
                open = file.also { store.setLastFile(it.key) }
                contentGeneration++
                val content = result.value.content.orEmpty()
                updateCachedFile(file, content, result.value.icon)
                editor = TextFieldValue(content, TextRange(lineEnd(content, line ?: 0)))
                jumpLine = line
                version = result.value.version
                dirty = false
                saveState = SaveState.Saved
                undoStack.clear()
                canUndo = false
            }
        }
    }

    fun createFile(workspace: Workspace, filename: String) {
        viewModelScope.launch {
            when (val result = api.create(workspace.id, filename.trim())) {
                is ApiResult.Failure -> handle(result.error)
                is ApiResult.Success -> {
                    refresh()
                    openFile(workspace, result.value.filename)
                }
            }
        }
    }

    fun setHidden(workspace: Workspace, filename: String, hidden: Boolean) {
        viewModelScope.launch {
            when (val result = api.setHidden(workspace.id, filename, hidden)) {
                is ApiResult.Failure -> handle(result.error)
                is ApiResult.Success -> refresh()
            }
        }
    }

    /** Hides or shows every file of a workspace. */
    fun setAllHidden(workspace: Workspace, hidden: Boolean) {
        val files = workspaces.firstOrNull { it.workspace.id == workspace.id }?.files.orEmpty().filter { it.hidden != hidden }
        viewModelScope.launch {
            for (file in files) {
                val result = api.setHidden(workspace.id, file.filename, hidden)
                if (result is ApiResult.Failure) {
                    handle(result.error)
                    break
                }
            }
            refresh()
        }
    }

    /** Hides or shows a whole workspace. */
    fun setWorkspaceHidden(workspace: Workspace, hidden: Boolean, onDone: (error: String?) -> Unit = { message = it }) =
        change(onDone) { api.setHidden(workspace.id, null, hidden) }

    /** Stores the order of the files as shown in the drawer. */
    fun reorder(workspace: Workspace, shown: List<String>) {
        val files = workspaces.firstOrNull { it.workspace.id == workspace.id }?.files ?: return
        val order = FileOrder.complete(shown, files.map { it.filename })
        if (order == files.map { it.filename }) return
        workspaces = workspaces.map { ws ->
            if (ws.workspace.id == workspace.id) ws.copy(files = ws.files.sortedBy { order.indexOf(it.filename) }) else ws
        }
        viewModelScope.launch {
            val result = api.setOrder(workspace.id, order)
            if (result is ApiResult.Failure) {
                handle(result.error)
                refresh()
            }
        }
    }

    fun toggleCollapsed(workspace: Workspace) {
        collapsed = if (workspace.id in collapsed) collapsed - workspace.id else collapsed + workspace.id
        viewModelScope.launch { store.setCollapsedWorkspaces(collapsed) }
    }

    fun deleteFile(workspace: Workspace, filename: String) {
        viewModelScope.launch {
            // the file can be restored from the trash, so save its last state first
            if (isOpen(workspace, filename)) flush()
            if (conflict) return@launch
            val result = saveMutex.withLock {
                api.delete(workspace.id, filename).also {
                    if (it is ApiResult.Success && isOpen(workspace, filename)) closeFile()
                }
            }
            when (result) {
                is ApiResult.Failure -> handle(result.error)
                is ApiResult.Success -> {
                    setSwitched("${workspace.id}/$filename", false)
                    deleted = DeletedFile(workspace, result.value)
                }
            }
            refresh()
        }
    }

    // --- history and trash ---

    /** The versions of a file and its current text. Null: there was an error (shown as a message). */
    suspend fun loadHistory(workspace: Workspace, filename: String): Pair<List<FileVersion>, String>? {
        if (isOpen(workspace, filename) && !flush()) {
            if (!conflict) message = UNSAVED
            return null
        }
        val versions = value(api.history(workspace.id, filename)) ?: return null
        val current = value(api.file(workspace.id, filename)) ?: return null
        return versions to current.content.orEmpty()
    }

    suspend fun loadVersion(workspace: Workspace, filename: String, versionId: String): String? =
        value(api.fileVersion(workspace.id, filename, versionId))?.content

    /** Makes an earlier version the current content. Returns whether it worked. */
    suspend fun restoreVersion(workspace: Workspace, filename: String, versionId: String): Boolean {
        if (isOpen(workspace, filename) && !flush()) {
            if (!conflict) message = UNSAVED
            return false
        }
        // no save may run in between, it would write the text from before
        val restored = saveMutex.withLock {
            value(api.restoreVersion(workspace.id, filename, versionId))?.also {
                if (isOpen(workspace, filename)) replaceWithServerVersion(it)
            }
        } ?: return false
        message = "The version was restored. The previous text is in the history."
        refresh()
        return restored.filename == filename
    }

    suspend fun loadTrash(workspace: Workspace): Trash? = value(api.trash(workspace.id))

    suspend fun loadTrashedFile(workspace: Workspace, id: String): String? = value(api.trashedFile(workspace.id, id))?.content

    /** Returns whether it worked. */
    suspend fun restoreTrashed(workspace: Workspace, file: TrashedFile): Boolean {
        val restored = value(api.restoreTrashed(workspace.id, file.id)) ?: return false
        message = if (restored.filename == file.filename) "\"${file.filename}\" was restored."
        else "Restored as \"${restored.filename}\", because the name is taken."
        refresh()
        return true
    }

    fun undoDelete(deleted: DeletedFile) {
        viewModelScope.launch {
            val restored = value(api.restoreTrashed(deleted.workspace.id, deleted.file.id)) ?: return@launch
            refresh()
            // don't take the user away from another file
            if (open == null) switchTo(deleted.workspace, restored.filename)
        }
    }

    /** The value of a result; shows the error otherwise. */
    private fun <T> value(result: ApiResult<T>): T? = when (result) {
        is ApiResult.Success -> result.value
        is ApiResult.Failure -> null.also { handle(result.error) }
    }

    /**
     * Copies, renames (same workspace) or moves a file. An open file stays open under its new name or in its new
     * workspace; a copy, or a file that went to another workspace, is opened.
     */
    fun transfer(source: Workspace, filename: String, copy: Boolean, target: TransferTarget, targetFilename: String, onDone: (TransferResult) -> Unit) {
        viewModelScope.launch {
            if (isOpen(source, filename) && !flush()) {
                onDone(TransferResult(UNSAVED))
                return@launch
            }

            var created: Workspace? = null
            var memberError: String? = null
            val workspace = when (target) {
                is TransferTarget.Existing -> target.workspace
                is TransferTarget.New -> when (val result = api.createWorkspace(target.name.trim())) {
                    is ApiResult.Failure -> {
                        onDone(TransferResult(describe(result.error)))
                        return@launch
                    }
                    is ApiResult.Success -> {
                        val email = target.email.trim()
                        if (email.isNotEmpty()) {
                            // the file goes there anyway, the member can be added on the workspace page
                            (api.addMember(result.value.id, email, target.role) as? ApiResult.Failure)?.let {
                                memberError = "\"${result.value.name}\" was created, but $email couldn't be added: ${it.error.describe()}"
                            }
                        }
                        result.value.also { created = it }
                    }
                }
            }

            // no save may run while the file changes its place
            val result = saveMutex.withLock {
                if (copy) api.copy(source.id, filename, workspace.id, targetFilename.trim())
                else api.move(source.id, filename, workspace.id, targetFilename.trim()).also {
                    if (it is ApiResult.Success && isOpen(source, filename)) {
                        open = OpenFile(workspace, it.value.filename).also { file -> store.setLastFile(file.key) }
                        version = it.value.version ?: version
                    }
                }
            }
            if (memberError != null) message = memberError
            when (result) {
                is ApiResult.Failure -> {
                    val error = describe(result.error)
                    refresh()
                    onDone(TransferResult(error, nameTaken = result.error is ApiError.Conflict, created = created))
                }
                is ApiResult.Success -> {
                    val oldKey = "${source.id}/$filename"
                    if (!copy && oldKey in switched) {
                        setSwitched(oldKey, false)
                        setSwitched("${workspace.id}/${result.value.filename}", true)
                    }
                    refresh()
                    onDone(TransferResult(null, created = created))
                    if ((copy || workspace.id != source.id) && !isOpen(workspace, result.value.filename)) {
                        switchTo(workspace, result.value.filename)
                    }
                }
            }
        }
    }

    // --- workspaces ---

    fun createWorkspace(name: String, onDone: (created: Workspace?, error: String?) -> Unit) {
        viewModelScope.launch {
            when (val result = api.createWorkspace(name.trim())) {
                is ApiResult.Failure -> onDone(null, describe(result.error))
                is ApiResult.Success -> {
                    refresh()
                    onDone(result.value, null)
                }
            }
        }
    }

    fun renameWorkspace(workspace: Workspace, name: String, onDone: (error: String?) -> Unit) =
        change(onDone) { api.renameWorkspace(workspace.id, name.trim()) }

    fun addMember(workspace: Workspace, email: String, role: String, onDone: (error: String?) -> Unit) =
        change(onDone) { api.addMember(workspace.id, email.trim(), role) }

    fun changeRole(workspace: Workspace, userId: String, role: String, onDone: (error: String?) -> Unit) =
        change(onDone) { api.changeRole(workspace.id, userId, role) }

    fun removeMember(workspace: Workspace, userId: String, onDone: (error: String?) -> Unit) =
        change(onDone) { api.removeMember(workspace.id, userId) }

    /** Leaves a workspace: the user removes themselves. */
    fun leaveWorkspace(workspace: Workspace, userId: String, onDone: (error: String?) -> Unit) = change(onDone) {
        if (open?.workspace?.id == workspace.id && !flush()) {
            onDone(UNSAVED)
            return@change null
        }
        api.removeMember(workspace.id, userId).also { if (it is ApiResult.Success) closeFileOf(workspace) }
    }

    fun deleteWorkspace(workspace: Workspace, onDone: (error: String?) -> Unit) = change(onDone) {
        api.deleteWorkspace(workspace.id).also { if (it is ApiResult.Success) closeFileOf(workspace) }
    }

    /** Runs a request that changes the workspace list, then reloads it. Null: nothing was sent. */
    private fun change(onDone: (error: String?) -> Unit, request: suspend () -> ApiResult<*>?) {
        viewModelScope.launch {
            val result = request() ?: return@launch
            val error = (result as? ApiResult.Failure)?.let { describe(it.error) }
            refresh()
            onDone(error)
        }
    }

    private fun closeFileOf(workspace: Workspace) {
        if (open?.workspace?.id == workspace.id) closeFile()
    }

    private fun isOpen(workspace: Workspace, filename: String) = open?.key == "${workspace.id}/$filename"

    // --- search ---

    fun reload() {
        viewModelScope.launch { refresh() }
    }

    /** Searches the visible files of all workspaces, as of the last refresh - the open file with its current text. */
    fun search(query: String): List<SearchResult> = visibleFiles().flatMap { (ws, file) ->
        val content = if (isOpen(ws, file.filename)) editor.text else file.content.orEmpty()
        TodoSearch.find(content, query).map { SearchResult(ws, file.filename, it) }
    }

    fun jumpDone() {
        jumpLine = null
    }

    fun toggleShowHidden() {
        showHidden = !showHidden
    }

    private fun closeFile(reason: String? = null) {
        saveJob?.cancel()
        open = null
        conflict = false
        editor = TextFieldValue("")
        version = null
        dirty = false
        saveState = SaveState.Saved
        if (reason != null) message = reason
    }

    // --- editing ---

    fun onEditorChange(value: TextFieldValue) {
        if (value.text == editor.text) {
            editor = value // only the selection moved
            return
        }
        if (readOnly || saveState == SaveState.Gone) return
        pushUndo(force = false)
        editor = value
        changed()
    }

    fun togglePrefix(prefix: String) {
        if (readOnly || open == null) return
        val selection = editor.selection
        val result = PrefixToggle.toggle(editor.text, selection.start, selection.end, prefix)
        pushUndo(force = true)
        editor = TextFieldValue(result.text, TextRange(result.selectionStart, result.selectionEnd))
        changed()
    }

    /** List view: replace, remove or insert lines. */
    fun updateLine(index: Int, line: TodoLine) = editLines { it[index] = line }

    fun deleteLine(index: Int) = editLines { it.removeAt(index) }

    fun toggleDone(index: Int) = editLines { it[index] = todoLines.toggledDone(it[index]) }

    /**
     * Adds an empty open item at the end and returns its index. A trailing empty line (the file's last newline)
     * stays the last line.
     */
    fun appendLine(): Int {
        var index = 0
        editLines { lines ->
            index = if (lines.isNotEmpty() && lines.last().raw.isEmpty()) lines.size - 1 else lines.size
            lines.add(index, todoLines.parseLine(""))
        }
        return index
    }

    private fun editLines(change: (MutableList<TodoLine>) -> Unit) {
        if (readOnly || open == null || saveState == SaveState.Gone) return
        val lines = todoLines.parse(editor.text).toMutableList()
        change(lines)
        pushUndo(force = true)
        val text = todoLines.join(lines)
        editor = TextFieldValue(text, TextRange(editor.selection.start.coerceAtMost(text.length)))
        changed()
    }

    fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        canUndo = undoStack.isNotEmpty()
        editor = previous
        changed()
    }

    private fun pushUndo(force: Boolean) {
        // typing is grouped: one undo step per pause of a second
        val now = System.currentTimeMillis()
        if (force || now - lastUndoPush > 1000) {
            undoStack.addLast(editor)
            if (undoStack.size > 100) undoStack.removeFirst()
            canUndo = true
        }
        lastUndoPush = now
    }

    private fun changed() {
        dirty = true
        if (saveState != SaveState.Offline) saveState = SaveState.Pending
        scheduleSave(SAVE_DELAY_MS)
    }

    // --- saving ---

    private fun scheduleSave(delayMs: Long) {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(delayMs)
            // in its own job: cancelling saveJob must only stop the waiting. A request that is cancelled may still
            // be stored by the server, and without its new version the next save would end in a conflict.
            viewModelScope.launch { save() }
        }
    }

    /**
     * Saves what is pending now (before switching files, when the app goes to the background). Returns false if there
     * are still unsaved changes, because saving failed.
     */
    suspend fun flush(): Boolean {
        saveJob?.cancel()
        save()
        return !dirty
    }

    /** Closes the open file without saving - only after the user agreed to lose the changes. */
    fun discardChanges() = closeFile()

    private suspend fun save(overwrite: Boolean = false) = saveMutex.withLock {
        val file = open ?: return@withLock
        if (!dirty || conflict || saveState == SaveState.Gone) return@withLock
        val text = editor.text
        saveState = SaveState.Saving

        when (val result = api.save(file.workspace.id, file.filename, text, if (overwrite) null else version)) {
            is ApiResult.Success -> {
                // compare the key: a refresh may have updated the workspace (role, members) in the meantime
                if (open?.key != file.key) return@withLock
                version = result.value.version
                updateCachedFile(file, text, result.value.icon)
                if (editor.text == text) {
                    dirty = false
                    saveState = SaveState.Saved
                } else {
                    saveState = SaveState.Pending
                    scheduleSave(SAVE_DELAY_MS)
                }
            }
            is ApiResult.Failure -> when (val error = result.error) {
                is ApiError.Conflict -> {
                    conflict = true
                    saveState = SaveState.Pending
                }
                is ApiError.NotFound -> {
                    saveState = SaveState.Gone
                    message = "\"${file.filename}\" was moved or deleted in the meantime. Your last changes can't be saved."
                }
                ApiError.Network -> {
                    saveState = SaveState.Offline
                    scheduleSave(RETRY_DELAY_MS)
                }
                else -> {
                    saveState = SaveState.Pending
                    handle(error)
                }
            }
        }
    }

    fun resolveConflict(keepMine: Boolean) {
        conflict = false
        val file = open ?: return
        viewModelScope.launch {
            if (keepMine) {
                save(overwrite = true)
            } else {
                when (val result = api.file(file.workspace.id, file.filename)) {
                    is ApiResult.Failure -> handle(result.error)
                    is ApiResult.Success -> replaceWithServerVersion(result.value)
                }
            }
        }
    }

    private fun replaceWithServerVersion(file: TodoFile) {
        val content = file.content.orEmpty()
        saveJob?.cancel()
        contentGeneration++
        editor = TextFieldValue(content, TextRange(editor.selection.start.coerceAtMost(content.length)))
        open?.let { updateCachedFile(it, content, file.icon) }
        version = file.version
        dirty = false
        saveState = SaveState.Saved
        undoStack.clear()
        canUndo = false
    }

    /** Keeps the drawer (icon) and the search (content) in line with a file that was saved or loaded. */
    private fun updateCachedFile(file: OpenFile, content: String, icon: String?) {
        workspaces = workspaces.map { ws ->
            if (ws.workspace.id != file.workspace.id) ws
            else ws.copy(files = ws.files.map { if (it.filename == file.filename) it.copy(content = content, icon = icon ?: it.icon) else it })
        }
    }

    // --- lifecycle ---

    fun onAppPaused() {
        viewModelScope.launch { flush() }
    }

    /** Back in the app: the file may have been edited on another device. */
    fun onAppResumed() {
        // the first resume comes while the initial load is still running
        if (loading) return
        viewModelScope.launch { reloadAll() }
    }

    /** Asked for by the user: loads the open file and the file list again. What was typed is saved first. */
    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            try {
                flush()
                reloadAll()
            } finally {
                refreshing = false
            }
        }
    }

    private suspend fun reloadAll() {
        val file = open
        if (file != null && !dirty && !conflict) {
            val result = api.file(file.workspace.id, file.filename)
            if (result is ApiResult.Success && open?.key == file.key && !dirty && result.value.version != version) {
                replaceWithServerVersion(result.value)
            }
        }
        refresh()
    }

    // --- view ---

    fun toggleView() {
        val file = open ?: return
        viewModelScope.launch { setSwitched(file.key, file.key !in switched) }
    }

    private suspend fun setSwitched(key: String, now: Boolean) {
        if (now == key in switched) return
        switched = if (now) switched + key else switched - key
        store.setSwitched(key, now)
    }

    /** Makes the view of the open file the default for all files (stored on the server). */
    fun makeCurrentViewDefault() {
        val file = open ?: return
        val view = if (hybrid) VIEW_HYBRID else VIEW_EDITOR
        viewModelScope.launch {
            when (val result = api.setPreferredView(view)) {
                is ApiResult.Failure -> handle(result.error)
                is ApiResult.Success -> {
                    preferredView = view
                    setSwitched(file.key, false)
                    message = "New files open in the ${if (view == VIEW_HYBRID) "list" else "text"} view."
                }
            }
        }
    }

    private fun handle(error: ApiError) {
        if (error == ApiError.Unauthorized) onSessionExpired() else message = error.describe()
    }

    /** For errors shown in a dialog instead of the snackbar. */
    private fun describe(error: ApiError): String {
        if (error == ApiError.Unauthorized) onSessionExpired()
        return error.describe()
    }

    /** The position at the end of a line (index), or of the last line if there are fewer. */
    private fun lineEnd(text: String, line: Int): Int {
        var end = text.indexOf('\n')
        repeat(line) { if (end >= 0) end = text.indexOf('\n', end + 1) }
        return if (end < 0) text.length else end
    }

    companion object {
        const val VIEW_EDITOR = "editor"
        const val VIEW_HYBRID = "hybrid"
        private const val UNSAVED = "Your last changes to the open file aren't saved yet. Please try again."
        private const val SAVE_DELAY_MS = 700L
        private const val RETRY_DELAY_MS = 5000L

        fun factory(api: TodoApi, lineTypes: LineTypes, store: SessionStore, onSessionExpired: () -> Unit): ViewModelProvider.Factory =
            viewModelFactory { initializer { TodoViewModel(api, lineTypes, store, onSessionExpired) } }
    }
}
