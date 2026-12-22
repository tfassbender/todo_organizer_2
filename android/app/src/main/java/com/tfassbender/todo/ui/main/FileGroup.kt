package com.tfassbender.todo.ui.main

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.tfassbender.todo.R
import com.tfassbender.todo.data.remote.TodoFile
import com.tfassbender.todo.domain.FileOrder
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import kotlin.math.abs

/** What the menu of a file offers. */
enum class FileAction { Rename, Copy, Move, Share, History, ToggleHidden, Delete }

/** The scrolling area of the drawer, to scroll on while a file is dragged to its edge. */
class DrawerViewport(val scroll: ScrollState) {
    var coordinates: LayoutCoordinates? = null
}

/** The file being dragged. The order only changes on screen until the finger is lifted. */
private class DragState {
    var filename by mutableStateOf<String?>(null)
    var order by mutableStateOf<List<TodoFile>>(emptyList())
    var offset by mutableFloatStateOf(0f)
    var rowHeight = 0
    var distance = 0f
    /** The finger's position in the viewport. */
    var pointerY = 0f

    fun start(file: TodoFile, files: List<TodoFile>, height: Int) {
        order = files
        offset = 0f
        distance = 0f
        rowHeight = height
        filename = file.filename
    }

    fun dragBy(delta: Float) {
        distance += abs(delta)
        val (newOrder, rest) = FileOrder.drag(order, order.indexOfFirst { it.filename == filename }, offset + delta, rowHeight)
        order = newOrder
        offset = rest
    }
}

/**
 * The files of one workspace. Like in the web app a long press picks a file up to reorder it, only within its
 * workspace. A long press without moving opens the menu, like the ⋮ button.
 */
@Composable
fun FileGroup(
    files: List<TodoFile>,
    selected: String?,
    showHidden: Boolean,
    /** False for a hidden workspace: its files are hidden anyway. */
    canChangeVisibility: Boolean,
    actions: List<FileAction>,
    viewport: DrawerViewport,
    onOpen: (TodoFile) -> Unit,
    onAction: (TodoFile, FileAction) -> Unit,
    onReorder: (List<String>) -> Unit,
) {
    val drag = remember { DragState() }
    var menuOf by remember { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    val currentFiles by rememberUpdatedState(files)
    val currentOnReorder by rememberUpdatedState(onReorder)
    val density = LocalDensity.current
    val edge = with(density) { 56.dp.toPx() }
    val touchSlop = with(density) { 8.dp.toPx() }

    LaunchedEffect(drag.filename) {
        while (drag.filename != null) {
            withFrameNanos { }
            val height = viewport.coordinates?.takeIf { it.isAttached }?.size?.height ?: continue
            if (drag.distance < touchSlop) continue
            val speed = when {
                drag.pointerY < edge -> (drag.pointerY - edge) / 6
                drag.pointerY > height - edge -> (drag.pointerY - height + edge) / 6
                else -> 0f
            }.coerceIn(-edge / 4, edge / 4)
            if (speed != 0f) drag.dragBy(viewport.scroll.scrollBy(speed))
        }
    }

    Column {
        for (file in if (drag.filename != null) drag.order else files) {
            key(file.filename) {
                val dragged = drag.filename == file.filename
                val currentFile by rememberUpdatedState(file)
                val row = remember { arrayOfNulls<LayoutCoordinates>(1) }
                Box(
                    Modifier
                        .zIndex(if (dragged) 1f else 0f)
                        .onGloballyPositioned { row[0] = it }
                        .graphicsLayer { translationY = if (dragged) drag.offset else 0f },
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (dragged || selected == file.filename) AppColors.surfaceHigh else Color.Transparent)
                            .clickable { onOpen(file) }
                            .pointerInput(Unit) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        drag.start(currentFile, currentFiles, row[0]?.size?.height ?: 0)
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        val area = viewport.coordinates
                                        val coordinates = row[0]
                                        if (area != null && coordinates != null && area.isAttached && coordinates.isAttached) {
                                            drag.pointerY = area.localPositionOf(coordinates, change.position).y + drag.offset
                                        }
                                        drag.dragBy(amount.y)
                                    },
                                    onDragEnd = {
                                        val order = drag.order.map { it.filename }
                                        val moved = drag.distance >= touchSlop
                                        // the new order is set before the drag ends, so the rows don't jump back
                                        if (moved) currentOnReorder(order) else menuOf = currentFile.filename
                                        drag.filename = null
                                    },
                                    onDragCancel = { drag.filename = null },
                                )
                            }
                            .padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showHidden) Checkbox(checked = !file.hidden, enabled = canChangeVisibility, onCheckedChange = { onAction(file, FileAction.ToggleHidden) })
                        FileIcon(file)
                        Spacer(Modifier.size(12.dp))
                        Text(
                            file.filename, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            style = if (file.hidden) AppType.body.copy(color = AppColors.textMuted, fontStyle = FontStyle.Italic) else AppType.body,
                        )
                        Box {
                            IconButton(onClick = { menuOf = file.filename }, modifier = Modifier.size(42.dp)) {
                                Icon(painterResource(R.drawable.ic_more), contentDescription = "Menu of ${file.filename}", Modifier.size(18.dp), tint = AppColors.textMuted)
                            }
                            FileMenu(
                                file, actions, expanded = menuOf == file.filename, onDismiss = { menuOf = null },
                                onAction = { menuOf = null; onAction(file, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileMenu(file: TodoFile, actions: List<FileAction>, expanded: Boolean, onDismiss: () -> Unit, onAction: (FileAction) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        for (action in actions) {
            val (label, icon) = when (action) {
                FileAction.Rename -> "Rename" to R.drawable.ic_pencil
                FileAction.Copy -> "Copy…" to R.drawable.ic_copy
                FileAction.Move -> "Move to…" to R.drawable.ic_move
                FileAction.Share -> "Share…" to R.drawable.ic_user_plus
                FileAction.History -> "History" to R.drawable.ic_history
                FileAction.ToggleHidden -> if (file.hidden) "Show" to R.drawable.ic_eye else "Hide" to R.drawable.ic_eye_off
                FileAction.Delete -> "Delete" to R.drawable.ic_trash
            }
            val color = if (action == FileAction.Delete) AppColors.error else AppColors.text
            DropdownMenuItem(
                text = { Text(label, color = color) },
                leadingIcon = { Icon(painterResource(icon), null, tint = color) },
                onClick = { onAction(action) },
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
