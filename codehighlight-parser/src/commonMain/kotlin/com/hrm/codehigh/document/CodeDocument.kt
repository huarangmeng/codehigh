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
class CodeDocument internal constructor(
    /** Full source text. */
    val text: String,
    internal val lineStarts: IntArray,
) {
    /** Creates a document from [initialText]. */
    constructor(initialText: String = "") : this(initialText, computeLineStarts(initialText))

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
    fun apply(change: TextChange): CodeDocument {
        val length = text.length
        val start = change.startOffset.coerceIn(0, length)
        val end = (start + change.removedLength.coerceAtLeast(0)).coerceAtMost(length)
        val removed = end - start
        if (removed == 0 && change.insertedText.isEmpty()) return this
        val newText = buildString(length - removed + change.insertedText.length) {
            append(text, 0, start)
            append(change.insertedText)
            append(text, end, length)
        }
        val newStarts = updateLineStarts(lineStarts, start, removed, change.insertedText)
        return CodeDocument(newText, newStarts)
    }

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

/**
 * Updates line start offsets after replacing [removedLength] characters at [startOffset] with
 * [insertedText]. Work is proportional to the line count instead of the character count.
 */
internal fun updateLineStarts(
    oldStarts: IntArray,
    startOffset: Int,
    removedLength: Int,
    insertedText: String,
): IntArray {
    val oldEnd = startOffset + removedLength
    val delta = insertedText.length - removedLength
    var insertedNewlines = 0
    for (index in insertedText.indices) {
        if (insertedText[index] == '\n') insertedNewlines++
    }
    val buffer = IntArray(oldStarts.size + insertedNewlines)
    var count = 0

    for (start in oldStarts) {
        if (start <= startOffset) {
            buffer[count++] = start
        } else {
            break
        }
    }
    for (index in insertedText.indices) {
        if (insertedText[index] == '\n') {
            val newStart = startOffset + index + 1
            if (count == 0 || buffer[count - 1] != newStart) {
                buffer[count++] = newStart
            }
        }
    }
    for (index in oldStarts.indices) {
        val start = oldStarts[index]
        if (start > oldEnd) {
            val shifted = start + delta
            if (count == 0 || buffer[count - 1] != shifted) {
                buffer[count++] = shifted
            }
        }
    }
    if (count == 0) {
        buffer[0] = 0
        count = 1
    }
    return if (count == buffer.size) buffer else buffer.copyOf(count)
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
