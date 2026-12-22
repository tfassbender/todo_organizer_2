package com.tfassbender.todo.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tfassbender.todo.domain.LineType
import com.tfassbender.todo.domain.LineTypes
import com.tfassbender.todo.ui.theme.AppColors
import com.tfassbender.todo.ui.theme.AppType
import com.tfassbender.todo.ui.theme.lineStyle

/** The main view (mockup B): the raw text with visible prefixes, styled per line, with line numbers. */
@Composable
fun EditorWithToolbar(vm: TodoViewModel, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        Box(Modifier.weight(1f)) {
            EditorView(vm, onFocus = { focused = it })
        }
        if (focused && !vm.readOnly) PrefixBar(vm.lineTypes, vm::togglePrefix)
    }
}

@Composable
private fun EditorView(vm: TodoViewModel, onFocus: (Boolean) -> Unit) {
    val transformation = remember(vm.lineTypes) { LineStyleTransformation(vm.lineTypes) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val text = vm.editor.text
    val scroll = rememberScrollState()

    // after opening a search result: scroll to its line, once the text is laid out
    LaunchedEffect(vm.jumpLine, layout) {
        val line = vm.jumpLine ?: return@LaunchedEffect
        val current = layout?.takeIf { it.layoutInput.text.text == vm.editor.text } ?: return@LaunchedEffect
        val start = vm.editor.text.split('\n').take(line).sumOf { it.length + 1 }.coerceAtMost(vm.editor.text.length)
        scroll.scrollTo((current.getLineTop(current.getLineForOffset(start)) - current.size.width / 4).toInt().coerceAtLeast(0))
        vm.jumpDone()
    }

    Row(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 8.dp, bottom = 120.dp)) {
        LineNumbers(text, layout, Modifier.width(36.dp))
        BasicTextField(
            value = vm.editor,
            onValueChange = vm::onEditorChange,
            readOnly = vm.readOnly,
            textStyle = AppType.editor.copy(lineHeight = 22.sp),
            cursorBrush = SolidColor(AppColors.accent),
            visualTransformation = transformation,
            onTextLayout = { layout = it },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true),
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp, end = 12.dp)
                .heightIn(min = 200.dp)
                .onFocusChanged { onFocus(it.isFocused) }
                .drawBehind { highlightCurrentLine(layout, vm.editor.selection.start, text) },
        )
    }
}

/** A light band behind the logical line with the cursor (all its wrapped rows). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.highlightCurrentLine(layout: TextLayoutResult?, cursor: Int, text: String) {
    if (layout == null || cursor > text.length || layout.layoutInput.text.length != text.length) return
    val start = text.lastIndexOf('\n', cursor - 1) + 1
    val end = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
    val top = layout.getLineTop(layout.getLineForOffset(start))
    val bottom = layout.getLineBottom(layout.getLineForOffset(end))
    drawRect(AppColors.currentLine, topLeft = Offset(-6.dp.toPx(), top), size = Size(size.width + 18.dp.toPx(), bottom - top))
}

/** One number per line of the file (not per wrapped row), at the height where the line starts. */
@Composable
private fun LineNumbers(text: String, layout: TextLayoutResult?, modifier: Modifier) {
    val density = LocalDensity.current
    val height = layout?.size?.height ?: 0
    Box(modifier.height(with(density) { height.toDp() })) {
        if (layout == null || layout.layoutInput.text.length != text.length) return@Box
        var start = 0
        var number = 1
        while (start <= text.length) {
            val line = layout.getLineForOffset(start)
            val top = layout.getLineTop(line)
            val lineHeight = layout.getLineBottom(line) - top
            Text(
                "$number",
                style = AppType.editor.copy(fontSize = 12.sp, color = AppColors.lineNumber, textAlign = TextAlign.End),
                modifier = Modifier.fillMaxWidth().offset { IntOffset(0, (top + (lineHeight - 16.sp.toPx()) / 2).toInt()) },
            )
            val next = text.indexOf('\n', start)
            if (next < 0) break
            start = next + 1
            number++
        }
    }
}

/** Colors and sizes per line type - the text itself (and so the cursor positions) stays unchanged. */
private class LineStyleTransformation(private val lineTypes: LineTypes) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val builder = AnnotatedString.Builder(text)
        var start = 0
        for (line in text.text.split('\n')) {
            lineStyle(lineTypes.classify(line))?.let { if (line.isNotEmpty()) builder.addStyle(it, start, start + line.length) }
            start += line.length + 1
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is LineStyleTransformation && other.lineTypes == lineTypes
    override fun hashCode() = lineTypes.hashCode()
}

/** The prefix buttons above the keyboard (`/ ! ? // > /- #`), in the colors of their line types. */
@Composable
fun PrefixBar(lineTypes: LineTypes, onToggle: (String) -> Unit) {
    val types = listOf(LineType.DONE, LineType.IMPORTANT, LineType.QUESTION, LineType.COMMENT, LineType.RESULT, LineType.STRUCK, "headline-1")
    Row(
        Modifier.fillMaxWidth().background(AppColors.surface).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (type in types) {
            val prefix = lineTypes.prefixOf(type).takeIf { it.isNotEmpty() } ?: continue
            Surface(
                onClick = { onToggle(prefix) },
                shape = RoundedCornerShape(8.dp),
                color = AppColors.surfaceHigh,
                modifier = Modifier.width(44.dp).height(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        prefix.trim(),
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        color = lineStyle(type)?.color?.takeIf { it != Color.Unspecified } ?: AppColors.text,
                    )
                }
            }
        }
    }
}
