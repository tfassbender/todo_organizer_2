package com.tfassbender.todo.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tfassbender.todo.R
import com.tfassbender.todo.data.remote.FileVersion
import com.tfassbender.todo.data.remote.Workspace
import com.tfassbender.todo.domain.DateLabel
import com.tfassbender.todo.domain.DiffLine
import com.tfassbender.todo.domain.LineDiff
import com.tfassbender.todo.domain.LineTypes
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import com.tfassbender.todo.ui.theme.lineStyle
import kotlinx.coroutines.launch

/** Steps through the earlier versions of a file, by default with the changes since then. */
@Composable
fun HistoryPage(vm: TodoViewModel, workspace: Workspace, filename: String, onBack: () -> Unit) {
    var versions by remember { mutableStateOf<List<FileVersion>?>(null) }
    var current by remember { mutableStateOf("") }
    var index by remember { mutableIntStateOf(0) }
    var showChanges by remember { mutableStateOf(true) }
    var restoring by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<FileVersion?>(null) }
    val contents = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val history = vm.loadHistory(workspace, filename) ?: return@LaunchedEffect onBack()
        current = history.second
        versions = history.first
    }
    val version = versions?.getOrNull(index)
    LaunchedEffect(version?.id) {
        if (version != null && version.id !in contents) {
            vm.loadVersion(workspace, filename, version.id)?.let { contents[version.id] = it }
        }
    }

    Page("History of $filename", onBack) {
        val list = versions ?: return@Page
        if (version == null) {
            Text(
                "No earlier versions yet. A version is kept whenever someone goes on editing the file after a break of 10 minutes, or when another person edits it.",
                style = AppType.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            return@Page
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { index++ }, enabled = index < list.lastIndex) {
                Icon(painterResource(R.drawable.ic_chevron_down), contentDescription = "Older version", Modifier.rotate(90f))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                var menu by remember { mutableStateOf(false) }
                TextButton(onClick = { menu = true }) { Text(label(version), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    list.forEachIndexed { i, item ->
                        DropdownMenuItem(
                            text = { Text(label(item), color = if (i == index) AppColors.accent else AppColors.text) },
                            onClick = { menu = false; index = i },
                        )
                    }
                }
            }
            IconButton(onClick = { index-- }, enabled = index > 0) {
                Icon(painterResource(R.drawable.ic_chevron_down), contentDescription = "Newer version", Modifier.rotate(-90f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable { showChanges = !showChanges }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = showChanges, onCheckedChange = { showChanges = it })
                Text("Changes", style = AppType.body)
            }
            if (workspace.canEdit) {
                OutlinedButton(enabled = !restoring, onClick = { confirm = version }) { Text("Restore") }
            }
        }

        val content = contents[version.id] ?: return@Page
        val lines = remember(content, current, showChanges) {
            if (showChanges) LineDiff.compare(content, current) else content.split('\n').map { DiffLine(DiffLine.Type.Same, it) }
        }
        if (showChanges) Legend(lines)
        HorizontalDivider(color = AppColors.border, modifier = Modifier.padding(top = 8.dp))
        VersionText(lines, vm.lineTypes, showChanges, Modifier.weight(1f))
    }

    confirm?.let { chosen ->
        ConfirmDialog(
            "Restore this version?",
            "The text of \"$filename\" is replaced with the version \"${label(chosen)}\". The current text stays in the history.",
            "Restore",
            onConfirm = {
                restoring = true
                scope.launch {
                    if (vm.restoreVersion(workspace, filename, chosen.id)) onBack()
                    restoring = false
                }
            },
            onDismiss = { confirm = null },
        )
    }
}

private fun label(version: FileVersion) = DateLabel.of(version.savedAt) + version.author?.let { " · $it" }.orEmpty()

@Composable
private fun Legend(lines: List<DiffLine>) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lines.all { it.type == DiffLine.Type.Same }) {
            Text("Same as the current text", style = AppType.small)
        } else {
            for ((text, color) in listOf("− removed since then" to AppColors.diffRemoved, "+ added since then" to AppColors.diffAdded)) {
                Text(text, style = AppType.subtitle.copy(color = AppColors.text), modifier = Modifier.background(color, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
    }
}

/** Read-only text in the styles of the line types; [signs]: with + and − for changed lines. Starts at the first change. */
@Composable
fun VersionText(lines: List<DiffLine>, lineTypes: LineTypes, signs: Boolean, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(lines) {
        state.scrollToItem((lines.indexOfFirst { it.type != DiffLine.Type.Same } - 3).coerceAtLeast(0))
    }
    LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(top = 8.dp, bottom = 80.dp)) {
        items(lines) { line ->
            val (sign, background) = when (line.type) {
                DiffLine.Type.Same -> "" to Color.Transparent
                DiffLine.Type.Added -> "+" to AppColors.diffAdded
                DiffLine.Type.Removed -> "−" to AppColors.diffRemoved
            }
            Row(Modifier.fillMaxWidth().background(background).padding(start = 12.dp, end = 12.dp)) {
                if (signs) Text(sign, style = AppType.editor, modifier = Modifier.width(18.dp))
                val style = AppType.editor.copy(lineHeight = 22.sp)
                Text(line.text, style = lineStyle(lineTypes.classify(line.text))?.let { style.merge(it) } ?: style)
            }
        }
    }
}
