package com.tfassbender.todo.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.data.remote.Trash
import com.tfassbender.todo.data.remote.TrashedFile
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.domain.DateLabel
import com.tfassbender.todo.domain.DiffLine
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import kotlinx.coroutines.launch

/** The deleted files of a workspace. A tap shows the content. */
@Composable
fun TrashPage(vm: TodoViewModel, workspace: Workspace, onBack: () -> Unit) {
    var trash by remember { mutableStateOf<Trash?>(null) }
    var preview by remember { mutableStateOf<Pair<TrashedFile, String>?>(null) }
    var restoring by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { trash = vm.loadTrash(workspace) ?: return@LaunchedEffect onBack() }

    fun restore(file: TrashedFile) {
        restoring = true
        scope.launch {
            if (vm.restoreTrashed(workspace, file)) preview = null
            // also after an error: someone else may have restored it
            vm.loadTrash(workspace)?.let { trash = it }
            restoring = false
        }
    }

    Page("Trash of ${if (workspace.personal) "your personal workspace" else workspace.name}", onBack) {
        val current = trash ?: return@Page
        Text(
            if (current.files.isEmpty()) "The trash is empty." else "Files are removed for good after ${current.keepDays} days.",
            style = AppType.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(current.files, key = { it.id }) { file ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { scope.launch { vm.loadTrashedFile(workspace, file.id)?.let { preview = file to it } } }
                        .padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(file.filename, style = AppType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Deleted: " + DateLabel.of(file.deletedAt) + file.deletedBy?.let { " by $it" }.orEmpty(), style = AppType.subtitle)
                    }
                    if (workspace.canEdit) OutlinedButton(onClick = { restore(file) }, enabled = !restoring) { Text("Restore") }
                }
                HorizontalDivider(color = AppColors.border.copy(alpha = 0.5f))
            }
        }
    }

    // over the list; back closes only this
    preview?.let { (file, content) ->
        Page(file.filename, onBack = { preview = null }) {
            if (workspace.canEdit) {
                OutlinedButton(onClick = { restore(file) }, enabled = !restoring, modifier = Modifier.align(Alignment.End).padding(horizontal = 16.dp)) { Text("Restore") }
            }
            VersionText(remember(content) { content.split('\n').map { DiffLine(DiffLine.Type.Same, it) } }, vm.lineTypes, signs = false, Modifier.weight(1f))
        }
    }
}
