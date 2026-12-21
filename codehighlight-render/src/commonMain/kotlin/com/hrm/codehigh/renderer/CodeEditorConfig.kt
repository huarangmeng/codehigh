package com.hrm.codehigh.renderer

import androidx.compose.runtime.Immutable

/**
 * Interaction level of an interactive [CodeBlock].
 *
 * Switching modes preserves the document, selection and undo history, so an editor can move
 * between display, read-only and editable states without reloading its content.
 */
enum class CodeEditorMode {
    /**
     * Non-interactive presentation: the editor cannot receive focus or selection input, hides the
     * caret and active-line highlight, and only renders highlighted content with scrolling.
     */
    DISPLAY,

    /**
     * Interactive read-only mode: the editor can receive focus, move the caret, select and copy
     * text, but edit commands are ignored.
     */
    READ_ONLY,

    /** Full editing mode with text input, keyboard navigation and undo/redo. */
    EDITABLE,
}

/**
 * Editor behaviour and display options shared by interactive [CodeBlock] and [CodeEditorState].
 *
 * @param showLineNumbers Whether to render the line number gutter.
 * @param softWrap Whether long lines wrap to the viewport width. When false the editor scrolls
 *   horizontally.
 * @param mode Interaction level. Defaults to [CodeEditorMode.DISPLAY], which hides focus and
 *   selection. [CodeEditorMode.READ_ONLY] keeps navigation and copying without edits, and
 *   [CodeEditorMode.EDITABLE] allows edits.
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
    val mode: CodeEditorMode = CodeEditorMode.DISPLAY,
    val indentSize: Int = 4,
    val useTabs: Boolean = false,
    val autoIndent: Boolean = true,
    val autoCloseBrackets: Boolean = true,
    val startLine: Int = 1,
    val highlightedLines: Set<Int> = emptySet(),
)
