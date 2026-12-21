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

/** Describes how a [CodeEditorChange] was produced. */
enum class CodeEditorChangeOrigin {
    /** A direct edit command, input proxy commit, or [CodeEditorState.applyChange]. */
    EDIT,

    /** Reverting a previous edit. */
    UNDO,

    /** Reapplying a reverted edit. */
    REDO,

    /** Replacing the whole document through [CodeEditorState.setText]. */
    REPLACE,
}

/**
 * Structured description of a committed source change.
 *
 * @property change Exact UTF-16 edit applied to the previous source.
 * @property document Document after the change.
 * @property selection Selection after the change.
 * @property origin How the change was produced.
 */
data class CodeEditorChange(
    val change: TextChange,
    val document: CodeDocument,
    val selection: TextRange,
    val origin: CodeEditorChangeOrigin,
)

/**
 * Observable state and edit command layer for interactive [CodeBlock].
 *
 * The state owns the source document, selection, undo/redo history and the incremental highlight
 * session. Editor commands are independent from Compose rendering, so they can be driven by the
 * input proxy, hardware key events or host code.
 *
 * ```kotlin
 * val state = rememberCodeEditorState(
 *     initialCode = "fun main() {}",
 *     language = "kotlin",
 *     config = CodeEditorConfig(mode = CodeEditorMode.EDITABLE),
 * )
 * CodeBlock(state = state, modifier = Modifier.fillMaxWidth())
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
    private val decorationState = mutableStateListOf<CodeDecoration>()
    private val changeListeners = mutableListOf<(CodeEditorChange) -> Unit>()

    private var searchQueryState by mutableStateOf("")
    private var searchOptionsState by mutableStateOf(CodeSearchOptions())
    private var searchMatchesState by mutableStateOf(emptyList<TextRange>())
    private var activeSearchMatchIndexState by mutableStateOf(-1)

    /** Mutable editor configuration. Updating it recomposes [CodeBlock]. */
    var config by mutableStateOf(initialConfig)

    private val isEditable: Boolean
        get() = config.mode == CodeEditorMode.EDITABLE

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

    /** Host-provided range decorations, sorted by range start. */
    val decorations: List<CodeDecoration> get() = decorationState

    /** Current search query, or an empty string when search is inactive. */
    val searchQuery: String get() = searchQueryState

    /** Current search options. */
    val searchOptions: CodeSearchOptions get() = searchOptionsState

    /** Sorted non-overlapping search matches for [text]. */
    val searchMatches: List<TextRange> get() = searchMatchesState

    /** Index of the active search match, or -1 when there are no matches. */
    val activeSearchMatchIndex: Int get() = activeSearchMatchIndexState

    /** Active search match range, or null when there are no matches. */
    val activeSearchMatch: TextRange?
        get() = searchMatchesState.getOrNull(activeSearchMatchIndexState)

    /** Replaces the whole document and clears history, decorations and search state. */
    fun setText(newText: String) {
        if (newText == text) return
        val oldLength = text.length
        documentState = CodeDocument(newText)
        snapshotState = highlightSession.reset(newText)
        anchorState = 0
        focusState = 0
        undoStack.clear()
        redoStack.clear()
        decorationState.clear()
        clearSearch()
        notifyChange(
            change = TextChange(0, oldLength, newText),
            origin = CodeEditorChangeOrigin.REPLACE,
        )
    }

    /**
     * Applies [change] as a single undoable edit.
     *
     * The current selection is mapped through the change: offsets before the edit stay fixed,
     * offsets after the edit shift with the document, and positions inside the replaced range move
     * to the end of [TextChange.insertedText]. A collapsed caret at a pure insertion point moves
     * after the inserted text.
     *
     * @return true when [change] was applied; false when the editor is not
     *   [CodeEditorMode.EDITABLE], [change] has an invalid range, or it removes and inserts nothing.
     */
    fun applyChange(change: TextChange): Boolean {
        if (!isEditable) return false
        if (!change.isValidFor(text.length)) return false
        if (change.removedLength == 0 && change.insertedText.isEmpty()) return false
        val mapped = mapSelectionThroughChange(change)
        applyTextChange(
            change = change,
            newAnchor = mapped.anchor,
            newFocus = mapped.focus,
            mergeTyping = false,
        )
        return true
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

    /**
     * Selects the word or character class run containing [offset]. Word characters are letters,
     * digits and underscores; whitespace and punctuation form their own runs.
     */
    fun selectWordAt(offset: Int) {
        val length = text.length
        if (length == 0) {
            setSelection(TextRange.Zero)
            return
        }
        val clamped = offset.coerceIn(0, length)
        val probe = if (clamped >= length) length - 1 else clamped
        val category = characterCategory(text[probe])
        var start = probe
        while (start > 0 && characterCategory(text[start - 1]) == category) {
            start--
        }
        var end = probe + 1
        while (end < length && characterCategory(text[end]) == category) {
            end++
        }
        setSelection(TextRange(start, end))
    }

    /** Clears undo and redo history. */
    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }

    /** Replaces all range decorations. Out-of-range and empty decorations are dropped. */
    fun setDecorations(decorations: List<CodeDecoration>) {
        val normalized = decorations
            .mapNotNull { normalizeDecoration(it) }
            .sortedBy { it.range.min }
        decorationState.clear()
        decorationState.addAll(normalized)
    }

    /** Adds a range decoration and keeps decorations sorted. */
    fun addDecoration(decoration: CodeDecoration) {
        val normalized = normalizeDecoration(decoration) ?: return
        val updated = decorationState + normalized
        decorationState.clear()
        decorationState.addAll(updated.sortedBy { it.range.min })
    }

    /** Removes an existing decoration. */
    fun removeDecoration(decoration: CodeDecoration) {
        decorationState.remove(decoration)
    }

    /** Removes every range decoration. */
    fun clearDecorations() {
        decorationState.clear()
    }

    /**
     * Updates search highlights for [query] using [options].
     *
     * This updates [searchMatches] and activates the first match without changing the selection.
     * Use [nextSearchMatch], [previousSearchMatch] or [selectSearchMatch] to jump to a match.
     */
    fun setSearch(query: String, options: CodeSearchOptions = searchOptionsState) {
        searchQueryState = query
        searchOptionsState = options
        refreshSearch(resetActive = true)
    }

    /** Clears search query and highlights. */
    fun clearSearch() {
        searchQueryState = ""
        searchMatchesState = emptyList()
        activeSearchMatchIndexState = -1
    }

    /** Activates and selects the next search match, optionally wrapping at the end. */
    fun nextSearchMatch(wrap: Boolean = true) {
        val matches = searchMatchesState
        if (matches.isEmpty()) return
        val next = activeSearchMatchIndexState + 1
        val resolved = if (next >= matches.size) {
            if (wrap) 0 else return
        } else {
            next.coerceAtLeast(0)
        }
        activeSearchMatchIndexState = resolved
        setSelection(matches[resolved])
    }

    /** Activates and selects the previous search match, optionally wrapping at the start. */
    fun previousSearchMatch(wrap: Boolean = true) {
        val matches = searchMatchesState
        if (matches.isEmpty()) return
        val previous = activeSearchMatchIndexState - 1
        val resolved = if (previous < 0) {
            if (wrap) matches.lastIndex else return
        } else {
            previous
        }
        activeSearchMatchIndexState = resolved
        setSelection(matches[resolved])
    }

    /** Activates and selects the search match at [index]. */
    fun selectSearchMatch(index: Int) {
        val match = searchMatchesState.getOrNull(index) ?: return
        activeSearchMatchIndexState = index
        setSelection(match)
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

    /**
     * Smart Home movement: jumps to the first non-whitespace character of the line, or to the
     * line start when the caret is already there.
     */
    fun moveCaretToLineStartSmart(extendSelection: Boolean = false) {
        val line = document.offsetToLineColumn(focusState).line
        val lineStart = document.lineStart(line)
        val lineEnd = document.lineEnd(line)
        var firstNonWhitespace = lineStart
        while (firstNonWhitespace < lineEnd &&
            (text[firstNonWhitespace] == ' ' || text[firstNonWhitespace] == '\t')
        ) {
            firstNonWhitespace++
        }
        val target = if (focusState == firstNonWhitespace) lineStart else firstNonWhitespace
        moveCaretTo(target, extendSelection)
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
        if (!isEditable || inserted.isEmpty()) return
        replaceSelectionInternal(inserted, mergeTyping = false)
    }

    /**
     * Handles typed text from the input proxy, applying newline indentation and bracket assistance.
     */
    fun insertTypedText(typed: String) {
        if (!isEditable || typed.isEmpty()) return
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
        if (!isEditable) return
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
        if (!isEditable) return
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
        if (!isEditable) return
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
        if (!isEditable) return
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
        if (!isEditable) return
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
        if (!isEditable) return
        val entry = undoStack.removeLastOrNull() ?: return
        redoStack.add(entry)
        applyExplicitChange(entry.inverse, entry.before, CodeEditorChangeOrigin.UNDO)
    }

    /** Reapplies the most recently reverted edit. */
    fun redo() {
        if (!isEditable) return
        val entry = redoStack.removeLastOrNull() ?: return
        undoStack.add(entry)
        applyExplicitChange(entry.forward, entry.after, CodeEditorChangeOrigin.REDO)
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
        val newDocument = documentState.apply(change)
        val newText = newDocument.text
        val removedText = oldText.substring(change.startOffset, change.startOffset + change.removedLength)
        val inverse = TextChange(change.startOffset, change.insertedText.length, removedText)
        val newSnapshot = highlightSession.applyChange(newDocument, change)

        documentState = newDocument
        snapshotState = newSnapshot
        anchorState = newAnchor.coerceIn(0, newText.length)
        focusState = newFocus.coerceIn(0, newText.length)
        remapDecorationsAfterChange(change, newText.length)
        refreshSearchAfterChange()

        val entry = HistoryEntry(
            forward = change,
            inverse = inverse,
            before = oldSelection,
            after = SelectionState(anchorState, focusState),
            mergeableTyping = mergeTyping,
        )
        recordHistory(entry, mergeTyping)
        notifyChange(change, CodeEditorChangeOrigin.EDIT)
    }

    private fun applyExplicitChange(
        change: TextChange,
        selection: SelectionState,
        origin: CodeEditorChangeOrigin,
    ) {
        val newDocument = documentState.apply(change)
        val newText = newDocument.text
        val newSnapshot = highlightSession.applyChange(newDocument, change)
        documentState = newDocument
        snapshotState = newSnapshot
        anchorState = selection.anchor.coerceIn(0, newText.length)
        focusState = selection.focus.coerceIn(0, newText.length)
        remapDecorationsAfterChange(change, newText.length)
        refreshSearchAfterChange()
        notifyChange(change, origin)
    }

    internal fun addChangeListener(listener: (CodeEditorChange) -> Unit) {
        changeListeners.add(listener)
    }

    internal fun removeChangeListener(listener: (CodeEditorChange) -> Unit) {
        changeListeners.remove(listener)
    }

    private fun mapSelectionThroughChange(change: TextChange): SelectionState {
        val changeEnd = change.startOffset + change.removedLength
        val delta = change.insertedText.length - change.removedLength
        fun mapOffset(offset: Int): Int = when {
            offset < change.startOffset -> offset
            offset >= changeEnd -> offset + delta
            else -> change.startOffset + change.insertedText.length
        }
        return SelectionState(
            anchor = mapOffset(anchorState),
            focus = mapOffset(focusState),
        )
    }

    private fun notifyChange(change: TextChange, origin: CodeEditorChangeOrigin) {
        if (changeListeners.isEmpty()) return
        val event = CodeEditorChange(
            change = change,
            document = documentState,
            selection = selection,
            origin = origin,
        )
        for (listener in changeListeners.toList()) {
            listener(event)
        }
    }

    private fun recordHistory(entry: HistoryEntry, mergeTyping: Boolean) {
        redoStack.clear()
        if (mergeTyping && undoStack.isNotEmpty()) {
            val last = undoStack.last()
            val previous = last.forward
            val current = entry.forward
            val canMerge = last.mergeableTyping &&
                previous.removedLength == 0 &&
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
                    mergeableTyping = true,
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

    private fun normalizeDecoration(decoration: CodeDecoration): CodeDecoration? {
        val length = text.length
        val start = decoration.range.min.coerceIn(0, length)
        val end = decoration.range.max.coerceIn(0, length)
        if (start >= end) return null
        return decoration.copy(range = TextRange(start, end))
    }

    private fun remapDecorationsAfterChange(change: TextChange, newTextLength: Int) {
        if (decorationState.isEmpty()) return
        val changeStart = change.startOffset
        val changeEnd = changeStart + change.removedLength
        val delta = change.insertedText.length - change.removedLength
        val updated = ArrayList<CodeDecoration>(decorationState.size)
        for (decoration in decorationState) {
            val start = decoration.range.min
            val end = decoration.range.max
            val mappedStart = when {
                start <= changeStart -> start
                start >= changeEnd -> start + delta
                else -> changeStart
            }
            val mappedEnd = when {
                end <= changeStart -> end
                end >= changeEnd -> end + delta
                else -> changeStart + change.insertedText.length
            }
            val safeStart = mappedStart.coerceIn(0, newTextLength)
            val safeEnd = mappedEnd.coerceIn(safeStart, newTextLength)
            if (safeEnd > safeStart) {
                updated.add(decoration.copy(range = TextRange(safeStart, safeEnd)))
            }
        }
        updated.sortBy { it.range.min }
        decorationState.clear()
        decorationState.addAll(updated)
    }

    private fun refreshSearchAfterChange() {
        if (searchQueryState.isEmpty()) return
        refreshSearch(resetActive = false)
    }

    private fun refreshSearch(resetActive: Boolean) {
        val matches = computeSearchMatches(text, searchQueryState, searchOptionsState)
        searchMatchesState = matches
        activeSearchMatchIndexState = when {
            matches.isEmpty() -> -1
            resetActive -> 0
            activeSearchMatchIndexState in matches.indices -> activeSearchMatchIndexState
            else -> matches.lastIndex
        }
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
        val mergeableTyping: Boolean,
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

        private fun computeSearchMatches(
            source: String,
            query: String,
            options: CodeSearchOptions,
        ): List<TextRange> {
            if (query.isEmpty() || query.length > source.length) return emptyList()
            val matches = ArrayList<TextRange>()
            var cursor = 0
            while (cursor <= source.length - query.length) {
                val found = source.indexOf(query, cursor, ignoreCase = !options.caseSensitive)
                if (found < 0) break
                val end = found + query.length
                val wholeWordOk = !options.wholeWord ||
                    isWordStartBoundary(source, found) && isWordEndBoundary(source, end)
                if (wholeWordOk) {
                    matches.add(TextRange(found, end))
                }
                cursor = found + query.length.coerceAtLeast(1)
            }
            return matches
        }

        private fun isWordStartBoundary(text: String, index: Int): Boolean {
            return index <= 0 || !isWordChar(text[index - 1])
        }

        private fun isWordEndBoundary(text: String, index: Int): Boolean {
            return index >= text.length || !isWordChar(text[index])
        }

        private fun isWordChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_'

        private fun characterCategory(char: Char): Int = when {
            char.isWhitespace() -> 0
            char.isLetterOrDigit() || char == '_' -> 1
            else -> 2
        }
    }
}

/**
 * Creates and remembers a [CodeEditorState] for an interactive [CodeBlock].
 *
 * The editor defaults to [CodeEditorMode.DISPLAY]; pass [CodeEditorConfig.mode] explicitly to
 * enable read-only interaction or editing.
 */
@Composable
fun rememberCodeEditorState(
    initialCode: String = "",
    language: String = "",
    config: CodeEditorConfig = CodeEditorConfig(),
): CodeEditorState = remember { CodeEditorState(initialCode, language, config) }
