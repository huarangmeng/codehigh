package com.hrm.codehigh.document

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodeDocumentTest {

    @Test
    fun should_exposeLineMetadata_when_textHasTrailingNewline() {
        val document = CodeDocument("first\nsecond\n")
        assertEquals(3, document.lineCount)
        assertEquals("first", document.lineText(0))
        assertEquals("second", document.lineText(1))
        assertEquals("", document.lineText(2))
        assertEquals(0, document.lineStart(0))
        assertEquals(5, document.lineEnd(0))
        assertEquals(6, document.lineStart(1))
        assertEquals(12, document.lineEnd(1))
        assertEquals(13, document.lineStart(2))
    }

    @Test
    fun should_convertOffsetsAndLineColumns_when_positionsProvided() {
        val document = CodeDocument("val a = 1\nval b = 2")
        assertEquals(LineColumn(0, 0), document.offsetToLineColumn(0))
        assertEquals(LineColumn(0, 9), document.offsetToLineColumn(9))
        assertEquals(LineColumn(1, 0), document.offsetToLineColumn(10))
        assertEquals(LineColumn(1, 9), document.offsetToLineColumn(19))
        assertEquals(10, document.lineColumnToOffset(1, 0))
        assertEquals(19, document.lineColumnToOffset(1, 9))
        assertEquals(0, document.lineColumnToOffset(-5, -3))
        assertEquals(19, document.lineColumnToOffset(99, 99))
    }

    @Test
    fun should_applyChange_when_rangesAreValid() {
        val document = CodeDocument("fun main() {}")
        val updated = document.apply(TextChange(startOffset = 12, removedLength = 0, insertedText = "\n"))
        assertEquals("fun main() {\n}", updated.text)
        assertEquals(2, updated.lineCount)
        assertEquals("fun main() {", updated.lineText(0))
        assertEquals("}", updated.lineText(1))
    }

    @Test
    fun should_clampInvalidChangeRange_when_applying() {
        val document = CodeDocument("abc")
        val updated = document.apply(TextChange(startOffset = 99, removedLength = 10, insertedText = "!"))
        assertEquals("abc!", updated.text)
        assertEquals("abc!", TextChange(-2, -5, "abc!").applyTo(""))
    }

    @Test
    fun should_validateTextChange_when_lengthProvided() {
        assertTrue(TextChange(1, 2, "x").isValidFor(5))
        assertTrue(TextChange(5, 0, "x").isValidFor(5))
        assertFalse(TextChange(6, 0, "x").isValidFor(5))
        assertFalse(TextChange(4, 2, "x").isValidFor(5))
        assertFalse(TextChange(-1, 0, "x").isValidFor(5))
    }
}
