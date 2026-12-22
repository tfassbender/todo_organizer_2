package com.tfassbender.todo.ui.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.tfassbender.todo.R
import com.tfassbender.todo.domain.LineType
import com.tfassbender.todo.domain.TodoLine
import com.tfassbender.todo.domain.TodoLines
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import com.tfassbender.todo.ui.theme.lineStyle

/**
 * The optional view (mockup C): one row per line with an icon for its type. Tapping a row opens an edit card with
 * the text, type chips, indent, outdent and delete. Tapping the circle of an open item ticks it off.
 */
@Composable
fun HybridView(vm: TodoViewModel, modifier: Modifier = Modifier) {
    val lines = remember(vm.editor.text) { vm.todoLines.parse(vm.editor.text) }
    // reset when the content is replaced from the server: the indexes may point to other lines then
    var editing by rememberSaveable(vm.open?.key, vm.contentGeneration) { mutableStateOf<Int?>(null) }
    // the line just added with "Add item" - cancelling removes it again
    var added by rememberSaveable(vm.open?.key, vm.contentGeneration) { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()

    // after opening a search result: scroll to its line
    LaunchedEffect(vm.jumpLine) {
        val line = vm.jumpLine ?: return@LaunchedEffect
        listState.scrollToItem((line - 2).coerceAtLeast(0))
        vm.jumpDone()
    }

    LazyColumn(modifier.fillMaxWidth(), state = listState) {
        itemsIndexed(lines) { index, line ->
            if (editing == index && !vm.readOnly) {
                EditCard(
                    line = line,
                    todoLines = vm.todoLines,
                    onSave = { vm.updateLine(index, it); editing = null; added = null },
                    onDelete = { vm.deleteLine(index); editing = null; added = null },
                    onCancel = {
                        if (added == index) vm.deleteLine(index)
                        editing = null
                        added = null
                    },
                )
            } else {
                LineRow(
                    line = line,
                    onClick = if (vm.readOnly) null else ({ editing = index }),
                    onToggleDone = if (vm.readOnly) null else ({ vm.toggleDone(index) }),
                )
            }
        }
        if (!vm.readOnly) {
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { vm.appendLine().let { editing = it; added = it } }.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(20.dp), tint = AppColors.accent)
                    Text("Add item", style = AppType.body.copy(color = AppColors.accent), modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
        item { Spacer(Modifier.height(120.dp)) }
    }

}

private fun indentLevel(indent: String) = indent.sumOf { if (it == '\t') 2 else 1 } / 2

@Composable
private fun LineRow(line: TodoLine, onClick: (() -> Unit)?, onToggleDone: (() -> Unit)?) {
    if (line.type == LineType.EMPTY) {
        Box(Modifier.fillMaxWidth().height(14.dp).let { if (onClick != null) it.clickable(onClick = onClick) else it })
        return
    }
    val headline = LineType.isHeadline(line.type)
    Column {
        Row(
            Modifier.fillMaxWidth()
                .let { if (onClick != null) it.clickable(onClick = onClick) else it }
                .padding(start = 16.dp + 24.dp * indentLevel(line.indent), end = 16.dp, top = if (headline) 14.dp else 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (!headline) {
                TypeIcon(line.type, onToggleDone.takeIf { line.type == LineType.TODO || line.type == LineType.DONE })
                Spacer(Modifier.width(14.dp))
            }
            val style = lineStyle(line.type)
            Text(
                line.text,
                style = AppType.body.let { base -> if (style != null) base.merge(TextStyle(color = style.color, fontSize = style.fontSize, fontWeight = style.fontWeight, fontStyle = style.fontStyle, textDecoration = style.textDecoration)) else base },
            )
        }
        if (!headline) HorizontalDivider(color = AppColors.border.copy(alpha = 0.5f), modifier = Modifier.padding(start = 16.dp + 24.dp * indentLevel(line.indent)))
    }
}

@Composable
private fun TypeIcon(type: String, onToggle: (() -> Unit)?) {
    val (icon, tint) = when (type) {
        LineType.DONE -> R.drawable.ic_check_circle to AppColors.done
        LineType.IMPORTANT -> R.drawable.ic_alert_circle to AppColors.important
        LineType.QUESTION -> R.drawable.ic_help to AppColors.question
        LineType.RESULT -> R.drawable.ic_corner_down_right to AppColors.result
        LineType.COMMENT, LineType.STRUCK_COMMENT -> R.drawable.ic_comment to AppColors.comment
        LineType.STRUCK -> R.drawable.ic_x to AppColors.struck
        else -> R.drawable.ic_circle to AppColors.text
    }
    val modifier = Modifier.size(22.dp).let { if (onToggle != null) it.clickable(onClick = onToggle) else it }
    Icon(painterResource(icon), contentDescription = type, modifier = modifier, tint = tint)
}

/** The types offered in the edit card, as in the mockup. */
private val CHIPS = listOf(
    LineType.TODO to "Open", LineType.DONE to "Done", LineType.IMPORTANT to "Important", LineType.QUESTION to "Question",
    LineType.RESULT to "Result", LineType.COMMENT to "Comment", LineType.STRUCK to "Struck",
    "headline-1" to "H1", "headline-2" to "H2", "headline-3" to "H3",
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditCard(line: TodoLine, todoLines: TodoLines, onSave: (TodoLine) -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) {
    var text by remember(line) { mutableStateOf(TextFieldValue(line.text, TextRange(line.text.length))) }
    var type by remember(line) { mutableStateOf(if (line.type == LineType.EMPTY) LineType.TODO else line.type) }
    var indent by remember(line) { mutableStateOf(line.indent) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // keep the whole card (chips, buttons) above the keyboard, also while it slides in
    val bringIntoView = remember { BringIntoViewRequester() }
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(imeBottom) { bringIntoView.bringIntoView() }

    fun current() = todoLines.parseLine(todoLines.format(indent, type, text.text))

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AppColors.surface,
        border = BorderStroke(1.dp, AppColors.accent),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).bringIntoViewRequester(bringIntoView),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                // a line break would split the line in the file: Enter (e.g. of a hardware keyboard) saves instead
                value = text,
                onValueChange = {
                    if (it.text.contains('\n')) {
                        text = it.copy(text = it.text.replace("\n", ""))
                        onSave(current())
                    } else {
                        text = it
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave(current()) }),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((chipType, label) in CHIPS) {
                    val color = lineStyle(chipType)?.color ?: AppColors.text
                    FilterChip(
                        selected = type == chipType,
                        onClick = { type = chipType },
                        label = { Text(label, color = if (type == chipType) AppColors.onAccent else color) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AppColors.accent),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val canIndent = !LineType.isHeadline(type)
                IconButton(onClick = { indent = todoLines.outdented(current()).indent }, enabled = indent.isNotEmpty()) {
                    Icon(painterResource(R.drawable.ic_outdent), "Outdent")
                }
                IconButton(onClick = { indent = todoLines.indented(current()).indent }, enabled = canIndent) {
                    Icon(painterResource(R.drawable.ic_indent), "Indent")
                }
                IconButton(onClick = onDelete) { Icon(painterResource(R.drawable.ic_trash), "Delete line") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onCancel) { Icon(painterResource(R.drawable.ic_x), "Cancel") }
                Button(onClick = { onSave(current()) }) { Text("Save") }
            }
        }
    }
}
