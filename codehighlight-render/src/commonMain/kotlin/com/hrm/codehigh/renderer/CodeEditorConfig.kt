package com.hrm.codehigh.renderer

import androidx.compose.runtime.Immutable

/**
 * Editor behaviour and display options shared by [CodeEditor] and [CodeEditorState].
 *
 * @param showLineNumbers Whether to render the line number gutter.
 * @param softWrap Whether long lines wrap to the viewport width. When false the editor scrolls
 *   horizontally.
 * @param readOnly Disables user edits and editor key commands while keeping selection and copying.
 * @param indentSize Number of spaces inserted per indentation level when [useTabs] is false.
 * @param useTabs Insert tab characters instead of spaces for indentation commands.
 * @param autoIndent Inherit the current line indentation on newline and indent after opening brackets.
 * @param autoCloseBrackets Insert matching closing brackets and skip over existing closing brackets.
 * @param startLine First displayed line number.
 * @param highlightedLines One-based document line indices to highlight.
 */
@Immutable
data class CodeEditorConfig(
    val showLineNumbers: Boolean = true,
    val softWrap: Boolean = false,
    val readOnly: Boolean = false,
    val indentSize: Int = 4,
    val useTabs: Boolean = false,
    val autoIndent: Boolean = true,
    val autoCloseBrackets: Boolean = true,
    val startLine: Int = 1,
    val highlightedLines: Set<Int> = emptySet(),
)
