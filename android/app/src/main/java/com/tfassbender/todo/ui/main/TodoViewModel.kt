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
import com.tfassbender.todo.data.remote.TodoFile
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.data.remote.describe
import com.tfassbender.todo.domain.LineTypes
import com.tfassbender.todo.domain.PrefixToggle
import com.tfassbender.todo.domain.TodoLine
import com.tfassbender.todo.domain.TodoLines
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class WorkspaceFiles(val workspace: Workspace, val files: List<TodoFile>)

data class OpenFile(val workspace: Workspace, val filename: String) {
    val key get() = "${workspace.id}/$filename"
}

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
    var showHidden by mutableStateOf(false)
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

    /** A short message for the snackbar. */
    var message by mutableStateOf<String?>(null)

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
            refresh(openFirst = true)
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
                    visibleFiles().firstOrNull()?.let { (ws, file) -> load(ws, file.filename) }
                }
            }
        }
        loading = false
    }

    fun visibleFiles(): List<Pair<Workspace, TodoFile>> = workspaces
        .filter { !it.workspace.hidden }
        .flatMap { ws -> ws.files.filter { !it.hidden }.map { ws.workspace to it } }

    fun openFile(workspace: Workspace, filename: String) {
        if (conflict) return
        viewModelScope.launch {
            flush()
            load(workspace, filename)
        }
    }

    private suspend fun load(workspace: Workspace, filename: String) {
        when (val result = api.file(workspace.id, filename)) {
            is ApiResult.Failure -> handle(result.error)
            is ApiResult.Success -> {
                open = OpenFile(workspace, filename)
                contentGeneration++
                editor = TextFieldValue(result.value.content.orEmpty(), TextRange(firstLineEnd(result.value.content.orEmpty())))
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

    fun toggleShowHidden() {
        showHidden = !showHidden
    }

    private fun closeFile(reason: String) {
        open = null
        editor = TextFieldValue("")
        version = null
        dirty = false
        saveState = SaveState.Saved
        message = reason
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
            save()
        }
    }

    /** Saves what is pending now (before switching files, when the app goes to the background). */
    suspend fun flush() {
        saveJob?.cancel()
        save()
    }

    private suspend fun save(overwrite: Boolean = false) = saveMutex.withLock {
        val file = open ?: return@withLock
        if (!dirty || conflict || saveState == SaveState.Gone) return@withLock
        val text = editor.text
        saveState = SaveState.Saving

        when (val result = api.save(file.workspace.id, file.filename, text, if (overwrite) null else version)) {
            is ApiResult.Success -> {
                if (open != file) return@withLock
                version = result.value.version
                updateCachedFile(file, result.value.icon)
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
        version = file.version
        dirty = false
        saveState = SaveState.Saved
        undoStack.clear()
        canUndo = false
    }

    private fun updateCachedFile(file: OpenFile, icon: String?) {
        workspaces = workspaces.map { ws ->
            if (ws.workspace.id != file.workspace.id) ws
            else ws.copy(files = ws.files.map { if (it.filename == file.filename) it.copy(icon = icon ?: it.icon) else it })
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
        viewModelScope.launch {
            val file = open
            if (file != null && !dirty && !conflict) {
                val result = api.file(file.workspace.id, file.filename)
                if (result is ApiResult.Success && open == file && !dirty && result.value.version != version) {
                    replaceWithServerVersion(result.value)
                }
            }
            refresh()
        }
    }

    // --- view ---

    fun toggleView() {
        val file = open ?: return
        val now = file.key !in switched
        switched = if (now) switched + file.key else switched - file.key
        viewModelScope.launch { store.setSwitched(file.key, now) }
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
                    switched = switched - file.key
                    store.setSwitched(file.key, false)
                    message = "New files open in the ${if (view == VIEW_HYBRID) "list" else "text"} view."
                }
            }
        }
    }

    private fun handle(error: ApiError) {
        if (error == ApiError.Unauthorized) onSessionExpired() else message = error.describe()
    }

    private fun firstLineEnd(text: String) = text.indexOf('\n').let { if (it < 0) text.length else it }

    companion object {
        const val VIEW_EDITOR = "editor"
        const val VIEW_HYBRID = "hybrid"
        private const val SAVE_DELAY_MS = 700L
        private const val RETRY_DELAY_MS = 5000L

        fun factory(api: TodoApi, lineTypes: LineTypes, store: SessionStore, onSessionExpired: () -> Unit): ViewModelProvider.Factory =
            viewModelFactory { initializer { TodoViewModel(api, lineTypes, store, onSessionExpired) } }
    }
}
