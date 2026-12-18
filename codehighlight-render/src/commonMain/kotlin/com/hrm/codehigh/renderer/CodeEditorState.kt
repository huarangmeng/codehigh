package com.hrm.codehigh.renderer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import com.hrm.codehigh.document.CodeDocument
import com.hrm.codehigh.document.TextChange
import com.hrm.codehigh.stream.CodeHighlightSession
import com.hrm.codehigh.stream.HighlightSnapshot

/**
 * Observable state and edit command layer for [CodeEditor].
 *
 * The state owns the source document, selection, undo/redo history and the incremental highlight
 * session. Editor commands are independent from Compose rendering, so they can be driven by the
 * input proxy, hardware key events or host code.
 *
 * ```kotlin
 * val state = rememberCodeEditorState(initialCode = "fun main() {}", language = "kotlin")
 * CodeEditor(state = state, modifier = Modifier.fillMaxWidth())
 * ```
 */
@Stable
class CodeEditorState(
    initialCode: String = "",
    language: String = "",
    initialConfig: CodeEditorConfig = CodeEditorConfig(),
) {
    private val highlightSession = CodeHighlightSession(initialCode, language)

    private var documentState by mutableStateOf(CodeDocument(initialCode))
    private var snapshotState by mutableStateOf(highlightSession.snapshot)
    private var languageState by mutableStateOf(language)
    private var anchorState by mutableStateOf(0)
    private var focusState by mutableStateOf(0)

    private val undoStack = mutableStateListOf<HistoryEntry>()
    private val redoStack = mutableStateListOf<HistoryEntry>()

    /** Mutable editor configuration. Updating it recomposes [CodeEditor]. */
    var config by mutableStateOf(initialConfig)

    /** Current source text. */
    val text: String get() = documentState.text

    /** Immutable document view of the current source. */
    val document: CodeDocument get() = documentState

    /** Number of logical lines. */
    val lineCount: Int get() = documentState.lineCount

    /** Current language identifier. */
    val language: String get() = languageState

    /** Current immutable highlight snapshot. */
    val snapshot: HighlightSnapshot get() = snapshotState

    /** Normalized selection range in UTF-16 offsets. */
    val selection: TextRange get() = TextRange(minOf(anchorState, focusState), maxOf(anchorState, focusState))

    /** Active caret offset, which is the focus end of the selection. */
    val cursorOffset: Int get() = focusState

    /** Selected source text, or an empty string when the selection is collapsed. */
    val selectedText: String
        get() {
            val range = selection
            return if (range.collapsed) "" else text.substring(range.min, range.max)
        }

    /** Whether [undo] can revert an edit. */
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    /** Whether [redo] can reapply a reverted edit. */
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Replaces the whole document and clears history. */
    fun setText(newText: String) {
        if (newText == text) return
        documentState = CodeDocument(newText)
        snapshotState = highlightSession.reset(newText)
        anchorState = 0
        focusState = 0
        undoStack.clear()
        redoStack.clear()
    }

    /** Switches highlighting language and re-tokenizes from scratch. */
    fun setLanguage(newLanguage: String) {
        if (newLanguage == language) return
        languageState = newLanguage
        snapshotState = highlightSession.setLanguage(newLanguage)
    }

    /** Collapses or extends the current selection to [range]. */
    fun setSelection(range: TextRange) {
        val start = range.min.coerceIn(0, text.length)
        val end = range.max.coerceIn(0, text.length)
        anchorState = start
        focusState = end
    }

    /** Selects the whole document. */
    fun selectAll() {
        anchorState = 0
        focusState = text.length
    }

    /** Clears undo and redo history. */
    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }

    /** Moves the caret or extends the selection to [offset]. */
    fun moveCaretTo(offset: Int, extendSelection: Boolean = false) {
        val target = offset.coerceIn(0, text.length)
        if (extendSelection) {
            focusState = target
        } else {
            anchorState = target
            focusState = target
        }
    }

    /** Moves the caret left or right, optionally extending the selection. */
    fun moveCaretBy(delta: Int, extendSelection: Boolean = false) {
        val range = selection
        if (!extendSelection && !range.collapsed) {
            val target = if (delta < 0) range.min else range.max
            anchorState = target
            focusState = target
            return
        }
        val target = moveByCodePoint(focusState, delta)
        if (extendSelection) {
            focusState = target
        } else {
            anchorState = target
            focusState = target
        }
    }

    /** Moves the caret to the start of the current logical line. */
    fun moveCaretToLineStart(extendSelection: Boolean = false) {
        val line = document.offsetToLineColumn(focusState).line
        moveCaretTo(document.lineStart(line), extendSelection)
    }

    /** Moves the caret to the end of the current logical line. */
    fun moveCaretToLineEnd(extendSelection: Boolean = false) {
        val line = document.offsetToLineColumn(focusState).line
        moveCaretTo(document.lineEnd(line), extendSelection)
    }

    /** Moves the caret up or down by logical lines, preserving the column when possible. */
    fun moveCaretVertically(lineDelta: Int, extendSelection: Boolean = false) {
        val position = document.offsetToLineColumn(focusState)
        val targetLine = (position.line + lineDelta).coerceIn(0, lineCount - 1)
        val targetOffset = document.lineColumnToOffset(targetLine, position.column)
        moveCaretTo(targetOffset, extendSelection)
    }

    /** Inserts [inserted] at the current selection as a single undoable edit. */
    fun insertText(inserted: String) {
        if (config.readOnly || inserted.isEmpty()) return
        replaceSelectionInternal(inserted, mergeTyping = false)
    }

    /**
     * Handles typed text from the input proxy, applying newline indentation and bracket assistance.
     */
    fun insertTypedText(typed: String) {
        if (config.readOnly || typed.isEmpty()) return
        when {
            typed == "\n" || typed == "\r\n" -> newLine()
            typed.length == 1 && config.autoCloseBrackets && typed[0] == '(' -> insertOpeningBracket('(', ')')
            typed.length == 1 && config.autoCloseBrackets && typed[0] == '[' -> insertOpeningBracket('[', ']')
            typed.length == 1 && config.autoCloseBrackets && typed[0] == '{' -> insertOpeningBracket('{', '}')
            typed.length == 1 && config.autoCloseBrackets && typed[0] in CLOSING_BRACKETS -> {
                val selection = selection
                if (selection.collapsed &&
                    focusState < text.length &&
                    text[focusState] == typed[0]
                ) {
                    anchorState = focusState + 1
                    focusState = focusState + 1
                } else {
                    replaceSelectionInternal(typed, mergeTyping = false)
                }
            }
            else -> replaceSelectionInternal(
                inserted = typed,
                mergeTyping = typed.length == 1 && selection.collapsed && typed[0] != '\n',
            )
        }
    }

    /** Inserts a newline at the selection while inheriting the current line indentation. */
    fun newLine() {
        if (config.readOnly) return
        val range = selection
        val lineIndex = document.offsetToLineColumn(range.min).line
        val lineText = document.lineText(lineIndex)
        val leadingWhitespace = lineText.takeWhile { it == ' ' || it == '\t' }
        val before = text.getOrNull(range.min - 1)
        val extraIndent = if (config.autoIndent && before in OPENING_BRACKETS) indentUnit() else ""
        val inserted = "\n" + leadingWhitespace + extraIndent
        val change = TextChange(
            startOffset = range.min,
            removedLength = range.max - range.min,
            insertedText = inserted,
        )
        val caret = range.min + inserted.length
        applyTextChange(change, caret, caret, mergeTyping = false)
    }

    /** Deletes the selection, or one code point before the caret. */
    fun deleteBackward() {
        if (config.readOnly) return
        val range = selection
        if (!range.collapsed) {
            val change = TextChange(range.min, range.max - range.min, "")
            applyTextChange(change, range.min, range.min, mergeTyping = false)
            return
        }
        if (focusState <= 0) return
        val start = previousCodePointStart(text, focusState)
        val change = TextChange(start, focusState - start, "")
        applyTextChange(change, start, start, mergeTyping = false)
    }

    /** Deletes the selection, or one code point after the caret. */
    fun deleteForward() {
        if (config.readOnly) return
        val range = selection
        if (!range.collapsed) {
            val change = TextChange(range.min, range.max - range.min, "")
            applyTextChange(change, range.min, range.min, mergeTyping = false)
            return
        }
        if (focusState >= text.length) return
        val end = nextCodePointEnd(text, focusState)
        val change = TextChange(focusState, end - focusState, "")
        applyTextChange(change, focusState, focusState, mergeTyping = false)
    }

    /** Inserts an indentation unit at the cursor or indents selected lines. */
    fun indent() {
        if (config.readOnly) return
        val range = selection
        val startPosition = document.offsetToLineColumn(range.min)
        var endLine = document.offsetToLineColumn(range.max).line
        if (!range.collapsed &&
            range.max == document.lineStart(endLine) &&
            endLine > startPosition.line
        ) {
            endLine -= 1
        }
        if (range.collapsed && startPosition.line == endLine) {
            if (config.useTabs) {
                replaceSelectionInternal("\t", mergeTyping = false)
            } else {
                val size = config.indentSize.coerceAtLeast(1)
                val column = startPosition.column
                val spaces = size - (column % size)
                replaceSelectionInternal(" ".repeat(spaces), mergeTyping = false)
            }
            return
        }
        editLines(startPosition.line, endLine) { line ->
            val prefix = indentUnit()
            LineEdit(newText = prefix + line, deltaBeforeContent = prefix.length)
        }
    }

    /** Removes one indentation level at the cursor or from selected lines. */
    fun outdent() {
        if (config.readOnly) return
        val range = selection
        val startLine = document.offsetToLineColumn(range.min).line
        var endLine = document.offsetToLineColumn(range.max).line
        if (!range.collapsed &&
            range.max == document.lineStart(endLine) &&
            endLine > startLine
        ) {
            endLine -= 1
        }
        if (range.collapsed && range.min == document.lineStart(startLine)) {
            // Outdent at line start still operates on the current line.
        }
        editLines(startLine, endLine) { line ->
            val removed = when {
                line.startsWith("\t") -> 1
                else -> line.takeWhile { it == ' ' }.length.coerceAtMost(config.indentSize.coerceAtLeast(1))
            }
            LineEdit(newText = line.substring(removed), deltaBeforeContent = -removed)
        }
    }

    /** Reverts the most recent edit. */
    fun undo() {
        if (config.readOnly) return
        val entry = undoStack.removeLastOrNull() ?: return
        redoStack.add(entry)
        applyExplicitChange(entry.inverse, entry.before)
    }

    /** Reapplies the most recently reverted edit. */
    fun redo() {
        if (config.readOnly) return
        val entry = redoStack.removeLastOrNull() ?: return
        undoStack.add(entry)
        applyExplicitChange(entry.forward, entry.after)
    }

    private fun insertOpeningBracket(open: Char, close: Char) {
        val range = selection
        if (!range.collapsed) {
            val selected = text.substring(range.min, range.max)
            val replacement = buildString { append(open); append(selected); append(close) }
            val change = TextChange(range.min, range.max - range.min, replacement)
            applyTextChange(
                change = change,
                newAnchor = range.min + 1,
                newFocus = range.min + 1 + selected.length,
                mergeTyping = false,
            )
        } else {
            val inserted = "$open$close"
            val change = TextChange(range.min, 0, inserted)
            applyTextChange(change, range.min + 1, range.min + 1, mergeTyping = false)
        }
    }

    private fun replaceSelectionInternal(inserted: String, mergeTyping: Boolean) {
        val range = selection
        val change = TextChange(range.min, range.max - range.min, inserted)
        val caret = range.min + inserted.length
        applyTextChange(change, caret, caret, mergeTyping = mergeTyping)
    }

    private fun applyTextChange(
        change: TextChange,
        newAnchor: Int,
        newFocus: Int,
        mergeTyping: Boolean,
    ) {
        if (change.removedLength == 0 && change.insertedText.isEmpty()) return
        val oldText = text
        val oldSelection = SelectionState(anchorState, focusState)
        val newText = change.applyTo(oldText)
        val removedText = oldText.substring(change.startOffset, change.startOffset + change.removedLength)
        val inverse = TextChange(change.startOffset, change.insertedText.length, removedText)
        val newSnapshot = highlightSession.applyChange(newText, change)

        documentState = CodeDocument(newText)
        snapshotState = newSnapshot
        anchorState = newAnchor.coerceIn(0, newText.length)
        focusState = newFocus.coerceIn(0, newText.length)

        val entry = HistoryEntry(
            forward = change,
            inverse = inverse,
            before = oldSelection,
            after = SelectionState(anchorState, focusState),
        )
        recordHistory(entry, mergeTyping)
    }

    private fun applyExplicitChange(change: TextChange, selection: SelectionState) {
        val newText = change.applyTo(text)
        val newSnapshot = highlightSession.applyChange(newText, change)
        documentState = CodeDocument(newText)
        snapshotState = newSnapshot
        anchorState = selection.anchor.coerceIn(0, newText.length)
        focusState = selection.focus.coerceIn(0, newText.length)
    }

    private fun recordHistory(entry: HistoryEntry, mergeTyping: Boolean) {
        redoStack.clear()
        if (mergeTyping && undoStack.isNotEmpty()) {
            val last = undoStack.last()
            val previous = last.forward
            val current = entry.forward
            val canMerge = previous.removedLength == 0 &&
                current.removedLength == 0 &&
                previous.insertedText.isNotEmpty() &&
                current.insertedText.isNotEmpty() &&
                !previous.insertedText.contains('\n') &&
                !current.insertedText.contains('\n') &&
                previous.startOffset + previous.insertedText.length == current.startOffset
            if (canMerge) {
                val mergedInserted = previous.insertedText + current.insertedText
                val mergedForward = TextChange(previous.startOffset, 0, mergedInserted)
                val mergedInverse = TextChange(previous.startOffset, mergedInserted.length, "")
                undoStack[undoStack.lastIndex] = HistoryEntry(
                    forward = mergedForward,
                    inverse = mergedInverse,
                    before = last.before,
                    after = entry.after,
                )
                return
            }
        }
        undoStack.add(entry)
    }

    private fun editLines(
        startLine: Int,
        endLine: Int,
        transform: (String) -> LineEdit,
    ) {
        if (startLine > endLine) return
        val oldAnchor = anchorState
        val oldFocus = focusState
        val lineStarts = IntArray(endLine - startLine + 1) { document.lineStart(startLine + it) }
        val oldLines = List(endLine - startLine + 1) { document.lineText(startLine + it) }
        val edits = oldLines.map(transform)
        val newSegment = edits.joinToString("\n") { it.newText }
        val editStart = lineStarts.first()
        val editEnd = document.lineEnd(endLine)
        val change = TextChange(editStart, editEnd - editStart, newSegment)

        fun mapOffset(offset: Int): Int {
            var delta = 0
            for (index in edits.indices) {
                if (lineStarts[index] <= offset) {
                    delta += edits[index].deltaBeforeContent
                } else {
                    break
                }
            }
            return (offset + delta).coerceIn(0, text.length - change.removedLength + change.insertedText.length)
        }

        applyTextChange(
            change = change,
            newAnchor = mapOffset(oldAnchor),
            newFocus = mapOffset(oldFocus),
            mergeTyping = false,
        )
    }

    private fun indentUnit(): String {
        return if (config.useTabs) "\t" else " ".repeat(config.indentSize.coerceAtLeast(1))
    }

    private fun moveByCodePoint(offset: Int, delta: Int): Int {
        if (delta == 0) return offset
        return if (delta > 0) {
            var result = offset
            repeat(delta) {
                if (result < text.length) result = nextCodePointEnd(text, result)
            }
            result
        } else {
            var result = offset
            repeat(-delta) {
                if (result > 0) result = previousCodePointStart(text, result)
            }
            result
        }
    }

    private data class SelectionState(val anchor: Int, val focus: Int)

    private data class HistoryEntry(
        val forward: TextChange,
        val inverse: TextChange,
        val before: SelectionState,
        val after: SelectionState,
    )

    private data class LineEdit(
        val newText: String,
        val deltaBeforeContent: Int,
    )

    private companion object {
        private val OPENING_BRACKETS = setOf('(', '[', '{')
        private val CLOSING_BRACKETS = setOf(')', ']', '}')

        private fun previousCodePointStart(text: String, offset: Int): Int {
            if (offset >= 2 &&
                text[offset - 1].isLowSurrogate() &&
                text[offset - 2].isHighSurrogate()
            ) {
                return offset - 2
            }
            return (offset - 1).coerceAtLeast(0)
        }

        private fun nextCodePointEnd(text: String, offset: Int): Int {
            if (offset + 1 < text.length &&
                text[offset].isHighSurrogate() &&
                text[offset + 1].isLowSurrogate()
            ) {
                return offset + 2
            }
            return (offset + 1).coerceAtMost(text.length)
        }
    }
}

/** Creates and remembers a [CodeEditorState] for a [CodeEditor]. */
@Composable
fun rememberCodeEditorState(
    initialCode: String = "",
    language: String = "",
    config: CodeEditorConfig = CodeEditorConfig(),
): CodeEditorState = remember { CodeEditorState(initialCode, language, config) }
