package com.hrm.codehigh.renderer

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Colors used by interactive [CodeBlock]. Syntax colors come from [syntax]; the remaining fields cover
 * editor-only overlays such as selection, active line and search matches.
 */
@Immutable
data class CodeEditorColors(
    val syntax: CodeColors = CodeColors(),
    val cursor: Color = syntax.text,
    val selectionBackground: Color = syntax.function.copy(alpha = 0.22f),
    val activeLineBackground: Color = syntax.highlightedLineBackground,
    val highlightedLineBackground: Color = syntax.highlightedLineBackground,
    val lineNumberBackground: Color = syntax.background,
    val lineNumber: Color = syntax.lineNumber,
    val lineNumberDivider: Color = syntax.lineNumberDivider,
    val searchMatchBackground: Color = syntax.constant.copy(alpha = 0.25f),
    val activeSearchMatchBackground: Color = syntax.constant.copy(alpha = 0.5f),
    val compositionUnderline: Color = syntax.function,
    val diagnosticError: Color = syntax.keyword,
    val diagnosticWarning: Color = syntax.number,
    val marker: Color = syntax.function,
) {
    companion object {
        /** Derives editor overlay colors from an existing [CodeColors] palette. */
        fun from(syntax: CodeColors): CodeEditorColors = CodeEditorColors(syntax = syntax)
    }
}
