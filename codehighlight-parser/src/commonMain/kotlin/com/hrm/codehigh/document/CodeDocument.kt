package com.hrm.codehigh.document

/**
 * Immutable text edit expressed in UTF-16 code unit offsets.
 *
 * @param startOffset Offset where the edited range starts, in `0..text.length`.
 * @param removedLength Number of characters removed from [startOffset].
 * @param insertedText Text inserted at [startOffset] after the removed range.
 */
data class TextChange(
    val startOffset: Int,
    val removedLength: Int,
    val insertedText: String,
) {
    /**
     * Returns true when this change fits inside a text of [textLength] characters.
     */
    fun isValidFor(textLength: Int): Boolean {
        return startOffset >= 0 &&
            removedLength >= 0 &&
            startOffset <= textLength &&
            removedLength <= textLength - startOffset
    }

    /**
     * Applies this change to [text]. Invalid ranges are clamped instead of throwing.
     */
    fun applyTo(text: String): String {
        val start = startOffset.coerceIn(0, text.length)
        val end = (start + removedLength.coerceAtLeast(0)).coerceAtMost(text.length)
        return buildString(text.length - (end - start) + insertedText.length) {
            append(text, 0, start)
            append(insertedText)
            append(text, end, text.length)
        }
    }
}

/**
 * Zero-based line and UTF-16 column position in a [CodeDocument].
 */
data class LineColumn(
    val line: Int,
    val column: Int,
)

/**
 * Immutable source document with line lookup helpers and edit application.
 *
 * The document preserves the original line endings: lines are split at `'\n'`, and a trailing
 * newline creates an additional empty final line.
 *
 * ```kotlin
 * val document = CodeDocument("val answer = 42\nprintln(answer)")
 * val updated = document.apply(TextChange(startOffset = 4, removedLength = 6, insertedText = "result"))
 * val position = updated.offsetToLineColumn(0)
 * ```
 */
class CodeDocument(initialText: String = "") {
    /** Full source text. */
    val text: String = initialText

    private val lineStarts: IntArray = computeLineStarts(initialText)

    /** Number of logical lines. Always at least 1. */
    val lineCount: Int get() = lineStarts.size

    /** UTF-16 offset where [line] starts. Out-of-range lines are clamped. */
    fun lineStart(line: Int): Int = lineStarts[line.coerceIn(0, lineStarts.lastIndex)]

    /** UTF-16 offset where [line] content ends, excluding its trailing newline. */
    fun lineEnd(line: Int): Int {
        val clamped = line.coerceIn(0, lineStarts.lastIndex)
        return if (clamped + 1 < lineStarts.size) lineStarts[clamped + 1] - 1 else text.length
    }

    /** Length of [line] content, excluding the trailing newline. */
    fun lineLength(line: Int): Int = (lineEnd(line) - lineStart(line)).coerceAtLeast(0)

    /** Source text of [line] without its trailing newline. Out-of-range lines yield empty text. */
    fun lineText(line: Int): String {
        if (line !in 0 until lineCount) return ""
        return text.substring(lineStart(line), lineEnd(line))
    }

    /** Converts a UTF-16 offset to a zero-based [LineColumn]. Offsets are clamped. */
    fun offsetToLineColumn(offset: Int): LineColumn {
        val safeOffset = offset.coerceIn(0, text.length)
        val line = lineIndexForOffset(lineStarts, safeOffset)
        return LineColumn(line = line, column = safeOffset - lineStarts[line])
    }

    /** Converts a zero-based [LineColumn] to a UTF-16 offset, clamping line and column. */
    fun lineColumnToOffset(line: Int, column: Int): Int {
        val clampedLine = line.coerceIn(0, lineStarts.lastIndex)
        val start = lineStarts[clampedLine]
        val length = lineEnd(clampedLine) - start
        return start + column.coerceIn(0, length.coerceAtLeast(0))
    }

    /** Returns a new document with [change] applied. Invalid change ranges are clamped. */
    fun apply(change: TextChange): CodeDocument = CodeDocument(change.applyTo(text))

    override fun equals(other: Any?): Boolean = other is CodeDocument && other.text == text

    override fun hashCode(): Int = text.hashCode()

    override fun toString(): String = "CodeDocument(lineCount=$lineCount, length=${text.length})"
}

internal fun computeLineStarts(text: String): IntArray {
    var count = 1
    for (index in text.indices) {
        if (text[index] == '\n') count++
    }
    val starts = IntArray(count)
    var line = 1
    for (index in text.indices) {
        if (text[index] == '\n') starts[line++] = index + 1
    }
    return starts
}

internal fun lineIndexForOffset(lineStarts: IntArray, offset: Int): Int {
    var low = 0
    var high = lineStarts.lastIndex
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lineStarts[mid] <= offset) {
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return (low - 1).coerceAtLeast(0)
}
