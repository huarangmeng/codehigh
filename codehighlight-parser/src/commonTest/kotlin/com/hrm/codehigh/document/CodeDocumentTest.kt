package com.hrm.codehigh.document

import kotlin.random.Random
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

    @Test
    fun should_updateLineIndexIncrementally_when_applyingEdits() {
        val original = CodeDocument("first\nsecond\nthird")
        assertEquals(4, original.apply(TextChange(0, 0, "//\n")).lineCount)
        assertEquals(4, original.apply(TextChange(2, 0, "\n")).lineCount)
        assertEquals(2, original.apply(TextChange(5, 1, "")).lineCount)
        assertEquals(4, original.apply(TextChange(5, 1, "\n\n")).lineCount)

        val merged = original.apply(TextChange(5, 1, ""))
        assertEquals("firstsecond\nthird", merged.text)
        assertEquals(2, merged.lineCount)
        assertEquals("firstsecond", merged.lineText(0))
        assertEquals("third", merged.lineText(1))

        val split = original.apply(TextChange(5, 0, "\n\n"))
        assertEquals(5, split.lineCount)
        assertEquals("first", split.lineText(0))
        assertEquals("", split.lineText(1))
        assertEquals("", split.lineText(2))
        assertEquals("second", split.lineText(3))
        assertEquals("third", split.lineText(4))
    }

    @Test
    fun should_matchFreshDocument_when_randomEditsApplied() {
        val insertions = listOf("", "a", "\n", "\n\n", "x\ny", "//\n", " ")
        val random = Random(42)
        var document = CodeDocument("line one\nline two\nline three\n\nlast")
        repeat(200) {
            val start = random.nextInt(document.text.length + 1)
            val removed = random.nextInt(0, minOf(5, document.text.length - start) + 1)
            val inserted = insertions[random.nextInt(insertions.size)]
            val change = TextChange(start, removed, inserted)
            document = document.apply(change)
            val fresh = CodeDocument(document.text)
            assertEquals(fresh.lineCount, document.lineCount, "lineCount mismatch: ${document.text.replace("\n", "\\n")}")
            for (line in 0 until fresh.lineCount) {
                assertEquals(fresh.lineStart(line), document.lineStart(line), "lineStart mismatch at $line")
                assertEquals(fresh.lineEnd(line), document.lineEnd(line), "lineEnd mismatch at $line")
            }
            assertEquals(fresh.lineText(0), document.lineText(0))
            assertEquals(fresh.lineText(fresh.lineCount - 1), document.lineText(document.lineCount - 1))
        }
    }
}
