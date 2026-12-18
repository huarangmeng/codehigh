package com.hrm.codehigh.renderer

import androidx.compose.ui.text.TextRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodeEditorStateTest {

    @Test
    fun should_insertReplaceAndDelete_when_commandsInvoked() {
        val state = CodeEditorState("hello", "kotlin")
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
        val state = CodeEditorState("", "kotlin")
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
        val state = CodeEditorState("", "kotlin")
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
        val state = CodeEditorState("", "kotlin")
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
        val state = CodeEditorState("fun main() {", "kotlin")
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
        val state = CodeEditorState("a\nb\nc", "kotlin")
        state.setSelection(TextRange(0, state.text.length))
        state.indent()
        assertEquals("    a\n    b\n    c", state.text)
        state.outdent()
        assertEquals("a\nb\nc", state.text)
    }

    @Test
    fun should_removeOneIndentLevel_when_outdenting() {
        val state = CodeEditorState("        a\n    b", "kotlin")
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
    fun should_blockEdits_when_readOnly() {
        val state = CodeEditorState(
            initialCode = "val a = 1",
            language = "kotlin",
            initialConfig = CodeEditorConfig(readOnly = true),
        )
        state.moveCaretTo(state.text.length)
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
    fun should_clearHistory_when_setTextCalled() {
        val state = CodeEditorState("abc", "kotlin")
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
        val state = CodeEditorState("a😀b", "kotlin")
        state.moveCaretTo(3)
        state.deleteBackward()
        assertEquals("ab", state.text)
        assertEquals(1, state.cursorOffset)
    }
}
