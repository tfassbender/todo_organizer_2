package com.tfassbender.todo.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import com.tfassbender.todo.domain.LineType

/** The colors of the mockups (doc/mockups), close to the web editor's dark theme. The app is dark only. */
object AppColors {
    val bg = Color(0xFF1C1D22)
    val surface = Color(0xFF23252B)
    val surfaceHigh = Color(0xFF2C2F37)
    val border = Color(0xFF3A3E48)
    val text = Color(0xFFF1F2F4)
    val textMuted = Color(0xFF9CA3AF)
    val lineNumber = Color(0xFF6B7280)
    val accent = Color(0xFF5B9DF5)
    val onAccent = Color(0xFF0B1A2E)
    val currentLine = Color(0x14FFFFFF)

    val headline = Color(0xFFF1F2F4)
    val important = Color(0xFFFF6B6B)
    val question = Color(0xFF5B9DF5)
    val done = Color(0xFF7FB27F)
    val comment = Color(0xFF8A8F98)
    val result = Color(0xFFA5A0F0)
    val struck = Color(0xFF8A8F98)
    val error = Color(0xFFFF8A80)

    /** Changes between two versions. */
    val diffAdded = Color(0x387FB27F)
    val diffRemoved = Color(0x33FF6B6B)
}

object AppType {
    val editor = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = AppColors.text)
    val title = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppColors.text)
    val subtitle = TextStyle(fontSize = 13.sp, color = AppColors.textMuted)
    val body = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = AppColors.text)
    val small = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, color = AppColors.textMuted)
    /** A headline on a page with several sections. */
    val headline = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppColors.accent)
    val section = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppColors.accent)
}

/** How a line type looks, in the editor and in the list view. Null: plain text. */
fun lineStyle(type: String): SpanStyle? = when {
    LineType.isHeadline(type) -> SpanStyle(
        color = AppColors.headline, fontWeight = FontWeight.Bold,
        fontSize = when (LineType.headlineLevel(type)) { 1 -> 22.sp; 2 -> 19.sp; 3 -> 17.sp; else -> 16.sp },
    )
    type == LineType.IMPORTANT -> SpanStyle(color = AppColors.important)
    type == LineType.QUESTION -> SpanStyle(color = AppColors.question, fontStyle = FontStyle.Italic)
    type == LineType.DONE -> SpanStyle(color = AppColors.done)
    type == LineType.COMMENT -> SpanStyle(color = AppColors.comment)
    type == LineType.STRUCK_COMMENT -> SpanStyle(color = AppColors.comment, fontStyle = FontStyle.Italic, textDecoration = TextDecoration.LineThrough)
    type == LineType.RESULT -> SpanStyle(color = AppColors.result)
    type == LineType.STRUCK -> SpanStyle(color = AppColors.struck, textDecoration = TextDecoration.LineThrough)
    else -> null
}

@Composable
fun TodoTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = AppColors.accent, onPrimary = AppColors.onAccent,
        background = AppColors.bg, onBackground = AppColors.text,
        surface = AppColors.bg, onSurface = AppColors.text,
        surfaceVariant = AppColors.surfaceHigh, onSurfaceVariant = AppColors.textMuted,
        surfaceContainer = AppColors.surface, surfaceContainerHigh = AppColors.surfaceHigh,
        surfaceContainerLow = AppColors.surface, surfaceContainerLowest = AppColors.bg,
        outline = AppColors.border, outlineVariant = AppColors.border, error = AppColors.error,
        // the snackbar
        inverseSurface = AppColors.border, inverseOnSurface = AppColors.text, inversePrimary = AppColors.accent,
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalTextSelectionColors provides TextSelectionColors(AppColors.accent, AppColors.accent.copy(alpha = 0.35f)),
            content = content,
        )
    }
}
