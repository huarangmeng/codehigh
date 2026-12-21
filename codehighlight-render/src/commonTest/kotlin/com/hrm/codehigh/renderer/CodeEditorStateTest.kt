package com.hrm.codehigh.renderer

import androidx.compose.ui.text.TextRange
import com.hrm.codehigh.document.TextChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodeEditorStateTest {

    @Test
    fun should_insertReplaceAndDelete_when_commandsInvoked() {
        val state = editableState("hello", "kotlin")
        state.setSelection(TextRange(5))
        state.insertTypedText("!")
        assertEquals("hello!", state.text)
        assertEquals(TextRange(6), state.selection)

        state.setSelection(TextRange(0, 5))
        state.insertTypedText("bye")
        assertEquals("bye!", state.text)
        assertEquals(TextRange(3), state.selection)

        state.moveCaretTo(0)
        state.deleteForward()
        assertEquals("ye!", state.text)
        assertEquals(0, state.cursorOffset)

        state.moveCaretTo(state.text.length)
        state.deleteBackward()
        assertEquals("ye", state.text)
        assertEquals(2, state.cursorOffset)
    }

    @Test
    fun should_undoAndRedo_when_editsRecorded() {
        val state = editableState("", "kotlin")
        state.insertText("a")
        state.insertText("b")
        state.insertText("c")
        assertEquals("abc", state.text)
        assertTrue(state.canUndo)
        assertFalse(state.canRedo)

        state.undo()
        assertEquals("ab", state.text)
        assertTrue(state.canRedo)
        state.undo()
        assertEquals("a", state.text)
        state.redo()
        assertEquals("ab", state.text)
        state.redo()
        assertEquals("abc", state.text)
        assertFalse(state.canRedo)
    }

    @Test
    fun should_mergeConsecutiveTypedCharacters_when_undoing() {
        val state = editableState("", "kotlin")
        state.insertTypedText("a")
        state.insertTypedText("b")
        state.insertTypedText("c")
        assertEquals("abc", state.text)

        state.undo()
        assertEquals("", state.text)
        state.redo()
        assertEquals("abc", state.text)
    }

    @Test
    fun should_autoCloseAndSkipBrackets_when_typing() {
        val state = editableState("", "kotlin")
        state.insertTypedText("(")
        assertEquals("()", state.text)
        assertEquals(1, state.cursorOffset)
        state.insertTypedText(")")
        assertEquals("()", state.text)
        assertEquals(2, state.cursorOffset)

        state.setText("x")
        state.setSelection(TextRange(0, 1))
        state.insertTypedText("[")
        assertEquals("[x]", state.text)
        assertEquals(TextRange(1, 2), state.selection)
    }

    @Test
    fun should_autoIndent_when_typingNewline() {
        val state = editableState("fun main() {", "kotlin")
        state.moveCaretTo(state.text.length)
        state.newLine()
        assertEquals("fun main() {\n    ", state.text)
        assertEquals(state.text.length, state.cursorOffset)

        state.insertTypedText("println(1)")
        state.newLine()
        state.insertTypedText("}")
        assertEquals("fun main() {\n    println(1)\n    }", state.text)
    }

    @Test
    fun should_indentAndOutdentSelectedLines_when_commandsInvoked() {
        val state = editableState("a\nb\nc", "kotlin")
        state.setSelection(TextRange(0, state.text.length))
        state.indent()
        assertEquals("    a\n    b\n    c", state.text)
        state.outdent()
        assertEquals("a\nb\nc", state.text)
    }

    @Test
    fun should_removeOneIndentLevel_when_outdenting() {
        val state = editableState("        a\n    b", "kotlin")
        state.setSelection(TextRange(0, state.text.length))
        state.outdent()
        assertEquals("    a\nb", state.text)
    }

    @Test
    fun should_moveCaretAcrossLines_when_verticalMovementRequested() {
        val state = CodeEditorState("abc\ndef\ngh", "kotlin")
        state.moveCaretTo(2)
        state.moveCaretVertically(1)
        assertEquals(6, state.cursorOffset)
        state.moveCaretVertically(1)
        assertEquals(10, state.cursorOffset)
        state.moveCaretVertically(-2)
        assertEquals(2, state.cursorOffset)
        state.moveCaretToLineEnd()
        assertEquals(3, state.cursorOffset)
        state.moveCaretToLineStart()
        assertEquals(0, state.cursorOffset)
    }

    @Test
    fun should_toggleBetweenLineStartAndFirstNonWhitespace_when_smartHomeUsed() {
        val state = CodeEditorState("    val value = 1", "kotlin")
        state.moveCaretTo(10)
        state.moveCaretToLineStartSmart()
        assertEquals(4, state.cursorOffset)
        state.moveCaretToLineStartSmart()
        assertEquals(0, state.cursorOffset)
        state.moveCaretToLineStartSmart(extendSelection = true)
        assertEquals(TextRange(0, 4), state.selection)
    }

    @Test
    fun should_selectWordOrClassRun_when_selectWordAtCalled() {
        val state = CodeEditorState("val answer = 42", "kotlin")
        state.selectWordAt(5)
        assertEquals(TextRange(4, 10), state.selection)
        state.selectWordAt(1)
        assertEquals(TextRange(0, 3), state.selection)
        state.selectWordAt(13)
        assertEquals(TextRange(13, 15), state.selection)
        state.selectWordAt(state.text.length)
        assertEquals(TextRange(13, 15), state.selection)

        val empty = CodeEditorState("", "kotlin")
        empty.selectWordAt(0)
        assertEquals(TextRange.Zero, empty.selection)
    }

    @Test
    fun should_blockEdits_whenModeIsReadOnly() {
        val state = CodeEditorState(
            initialCode = "val a = 1",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.READ_ONLY),
        )
        state.moveCaretTo(state.text.length)
        state.selectAll()
        assertEquals(TextRange(0, state.text.length), state.selection)
        state.insertTypedText("x")
        state.deleteBackward()
        state.newLine()
        state.indent()
        state.undo()
        assertEquals("val a = 1", state.text)
        assertFalse(state.canUndo)
        assertTrue(state.canRedo.not())
    }

    @Test
    fun should_defaultToDisplayMode_whenConfigNotSpecified() {
        val state = CodeEditorState("abc", "kotlin")
        assertEquals(CodeEditorMode.DISPLAY, state.config.mode)
        assertFalse(state.applyChange(TextChange(0, 0, "x")))
        assertEquals("abc", state.text)
    }

    @Test
    fun should_blockEdits_whenModeIsDisplay() {
        val state = CodeEditorState(
            initialCode = "val a = 1",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.DISPLAY),
        )
        assertFalse(state.applyChange(TextChange(0, 0, "x")))
        state.insertTypedText("x")
        state.deleteBackward()
        state.newLine()
        state.indent()
        assertEquals("val a = 1", state.text)
        assertFalse(state.canUndo)
    }

    @Test
    fun should_preserveDocumentSelectionAndHistory_whenModeChanges() {
        val state = CodeEditorState(
            initialCode = "abc",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.DISPLAY),
        )
        state.setSelection(TextRange(1, 2))
        assertFalse(state.applyChange(TextChange(3, 0, "d")))

        state.config = state.config.copy(mode = CodeEditorMode.EDITABLE)
        assertTrue(state.applyChange(TextChange(3, 0, "d")))
        assertEquals("abcd", state.text)
        assertEquals(TextRange(1, 2), state.selection)

        state.config = state.config.copy(mode = CodeEditorMode.READ_ONLY)
        assertFalse(state.applyChange(TextChange(0, 0, "x")))
        assertEquals("abcd", state.text)
        assertTrue(state.canUndo)

        state.config = state.config.copy(mode = CodeEditorMode.EDITABLE)
        state.undo()
        assertEquals("abc", state.text)
    }

    @Test
    fun should_clearHistory_when_setTextCalled() {
        val state = editableState("abc", "kotlin")
        state.moveCaretTo(3)
        state.insertTypedText("d")
        assertTrue(state.canUndo)
        val versionBeforeSetText = state.snapshot.version
        state.setText("new")
        assertEquals("new", state.text)
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)
        assertEquals(0, state.cursorOffset)
        assertEquals(versionBeforeSetText + 1, state.snapshot.version)
        assertEquals("new", state.snapshot.source)
    }

    @Test
    fun should_retokenize_when_languageChanges() {
        val state = CodeEditorState("def hello(): pass", "python")
        val previousVersion = state.snapshot.version
        state.setLanguage("kotlin")
        assertEquals("kotlin", state.language)
        assertEquals(previousVersion + 1, state.snapshot.version)
        assertTrue(state.snapshot.tokensForLine(0).any { it.text == "def" })
    }

    @Test
    fun should_deleteWholeSurrogatePair_when_deletingBackward() {
        val state = editableState("a😀b", "kotlin")
        state.moveCaretTo(3)
        state.deleteBackward()
        assertEquals("ab", state.text)
        assertEquals(1, state.cursorOffset)
    }

    @Test
    fun should_findAndNavigateSearchMatches_when_searchRequested() {
        val state = CodeEditorState("abc abc\nABC", "kotlin")
        state.setSearch("abc")
        assertEquals(3, state.searchMatches.size)
        assertEquals(TextRange(0, 3), state.activeSearchMatch)
        assertEquals(0, state.activeSearchMatchIndex)

        state.nextSearchMatch()
        assertEquals(TextRange(4, 7), state.selection)
        assertEquals(1, state.activeSearchMatchIndex)

        state.nextSearchMatch()
        assertEquals(TextRange(8, 11), state.selection)

        state.nextSearchMatch()
        assertEquals(TextRange(0, 3), state.selection)

        state.previousSearchMatch()
        assertEquals(TextRange(8, 11), state.selection)

        state.clearSearch()
        assertTrue(state.searchMatches.isEmpty())
        assertEquals(-1, state.activeSearchMatchIndex)
        assertEquals("", state.searchQuery)
    }

    @Test
    fun should_honorSearchOptions_when_computingMatches() {
        val state = CodeEditorState("a ab a", "kotlin")
        state.setSearch("a", CodeSearchOptions(wholeWord = true))
        assertEquals(listOf(TextRange(0, 1), TextRange(5, 6)), state.searchMatches)

        state.setSearch("A", CodeSearchOptions(caseSensitive = true))
        assertTrue(state.searchMatches.isEmpty())

        state.setSearch("a", CodeSearchOptions(caseSensitive = true))
        assertEquals(3, state.searchMatches.size)
    }

    @Test
    fun should_refreshSearchMatches_when_textEdited() {
        val state = editableState("one two one", "kotlin")
        state.setSearch("one")
        assertEquals(listOf(TextRange(0, 3), TextRange(8, 11)), state.searchMatches)
        state.moveCaretTo(0)
        state.insertTypedText("x")
        assertEquals("xone two one", state.text)
        assertEquals(listOf(TextRange(1, 4), TextRange(9, 12)), state.searchMatches)
        assertEquals(0, state.activeSearchMatchIndex)
    }

    @Test
    fun should_remapDecorations_when_documentChanges() {
        val state = editableState("abcdef", "kotlin")
        state.setDecorations(
            listOf(CodeDecoration(TextRange(2, 4), CodeDecorationKind.DIAGNOSTIC_ERROR))
        )
        state.moveCaretTo(0)
        state.insertTypedText("X")
        assertEquals(listOf(TextRange(3, 5)), state.decorations.map { it.range })

        state.moveCaretTo(4)
        state.deleteBackward()
        assertEquals("Xabdef", state.text)
        assertEquals(listOf(TextRange(3, 4)), state.decorations.map { it.range })

        state.selectAll()
        state.deleteBackward()
        assertEquals("", state.text)
        assertTrue(state.decorations.isEmpty())
    }

    @Test
    fun should_sortAndDropInvalidDecorations_when_setDecorationsCalled() {
        val state = editableState("abcdef", "kotlin")
        state.setDecorations(
            listOf(
                CodeDecoration(TextRange(4, 6), CodeDecorationKind.MARKER),
                CodeDecoration(TextRange(0, 2), CodeDecorationKind.DIAGNOSTIC_WARNING),
                CodeDecoration(TextRange(3, 3), CodeDecorationKind.MARKER),
                CodeDecoration(TextRange(8, 12), CodeDecorationKind.MARKER),
            )
        )
        assertEquals(
            listOf(TextRange(0, 2), TextRange(4, 6)),
            state.decorations.map { it.range },
        )
        assertEquals(
            listOf(CodeDecorationKind.DIAGNOSTIC_WARNING, CodeDecorationKind.MARKER),
            state.decorations.map { it.kind },
        )
    }

    @Test
    fun should_clearDecorationsAndSearch_when_setTextCalled() {
        val state = CodeEditorState("abc abc", "kotlin")
        state.setSearch("abc")
        state.setDecorations(listOf(CodeDecoration(TextRange(0, 3))))
        state.setText("new text")
        assertEquals("", state.searchQuery)
        assertTrue(state.searchMatches.isEmpty())
        assertTrue(state.decorations.isEmpty())
        assertEquals(-1, state.activeSearchMatchIndex)
    }

    @Test
    fun should_applyChangeWithMappedSelection_when_rangeIsValid() {
        val state = editableState("val answer = 41", "kotlin")
        state.setSelection(TextRange(13))
        assertTrue(state.applyChange(TextChange(13, 2, "42")))
        assertEquals("val answer = 42", state.text)
        assertEquals(TextRange(15), state.selection)

        state.setSelection(TextRange(0, 3))
        assertTrue(state.applyChange(TextChange(4, 0, "new ")))
        assertEquals("val new answer = 42", state.text)
        assertEquals(TextRange(0, 3), state.selection)

        state.setSelection(TextRange(4, 8))
        assertTrue(state.applyChange(TextChange(4, 4, "final ")))
        assertEquals("val final answer = 42", state.text)
        assertEquals(TextRange(10), state.selection)

        assertTrue(state.canUndo)
        state.undo()
        assertEquals("val new answer = 42", state.text)
        state.redo()
        assertEquals("val final answer = 42", state.text)
    }

    @Test
    fun should_keepApplyChangeAsSeparateUndoStep_when_typingFollows() {
        val state = editableState("", "kotlin")
        assertTrue(state.applyChange(TextChange(0, 0, "abc")))
        state.insertTypedText("d")
        assertEquals("abcd", state.text)
        state.undo()
        assertEquals("abc", state.text)
    }

    @Test
    fun should_rejectInvalidOrBlockedChanges_when_applyChangeCalled() {
        val state = editableState("abc", "kotlin")
        assertFalse(state.applyChange(TextChange(2, 2, "x")))
        assertFalse(state.applyChange(TextChange(-1, 0, "x")))
        assertFalse(state.applyChange(TextChange(0, 0, "")))
        assertEquals("abc", state.text)
        assertFalse(state.canUndo)

        val readOnly = CodeEditorState(
            initialCode = "abc",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.READ_ONLY),
        )
        assertFalse(readOnly.applyChange(TextChange(0, 0, "x")))
        assertEquals("abc", readOnly.text)
    }

    @Test
    fun should_emitStructuredChanges_when_editsUndoRedoAndReplace() {
        val state = editableState("", "kotlin")
        val events = mutableListOf<CodeEditorChange>()
        state.addChangeListener { events += it }

        assertTrue(state.applyChange(TextChange(0, 0, "abc")))
        state.insertTypedText("d")
        state.undo()
        state.redo()
        state.setText("reset")

        assertEquals(
            listOf(
                CodeEditorChangeOrigin.EDIT,
                CodeEditorChangeOrigin.EDIT,
                CodeEditorChangeOrigin.UNDO,
                CodeEditorChangeOrigin.REDO,
                CodeEditorChangeOrigin.REPLACE,
            ),
            events.map { it.origin },
        )
        assertEquals(TextChange(0, 0, "abc"), events[0].change)
        assertEquals("abc", events[0].document.text)
        assertEquals(TextRange(3), events[0].selection)

        assertEquals(TextChange(3, 0, "d"), events[1].change)
        assertEquals(TextRange(4), events[1].selection)

        assertEquals(TextChange(3, 1, ""), events[2].change)
        assertEquals("abc", events[2].document.text)
        assertEquals(TextRange(3), events[2].selection)

        assertEquals(TextChange(3, 0, "d"), events[3].change)
        assertEquals("abcd", events[3].document.text)
        assertEquals(TextRange(4), events[3].selection)

        assertEquals(TextChange(0, 4, "reset"), events[4].change)
        assertEquals("reset", events[4].document.text)
        assertEquals(TextRange.Zero, events[4].selection)
    }

    private fun editableState(initialCode: String, language: String = "kotlin") =
        CodeEditorState(
            initialCode = initialCode,
            language = language,
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.EDITABLE),
        )
}
