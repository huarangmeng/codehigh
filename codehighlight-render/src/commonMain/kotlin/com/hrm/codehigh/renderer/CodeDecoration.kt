package com.hrm.codehigh.renderer

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange

/**
 * Visual category of a [CodeDecoration].
 *
 * Search kinds draw range backgrounds; diagnostic and marker kinds draw underlines.
 */
enum class CodeDecorationKind {
    SEARCH_MATCH,
    ACTIVE_SEARCH_MATCH,
    DIAGNOSTIC_ERROR,
    DIAGNOSTIC_WARNING,
    MARKER,
}

/**
 * A host-provided range decoration in source offsets. Ranges are remapped automatically when the
 * document is edited and are rendered only for visible lines.
 */
@Immutable
data class CodeDecoration(
    val range: TextRange,
    val kind: CodeDecorationKind = CodeDecorationKind.MARKER,
)

/**
 * Search matching options used by [CodeEditorState.setSearch].
 */
@Immutable
data class CodeSearchOptions(
    val caseSensitive: Boolean = false,
    val wholeWord: Boolean = false,
)
