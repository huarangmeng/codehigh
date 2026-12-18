package com.hrm.codehigh.stream

import com.hrm.codehigh.ast.CodeToken
import com.hrm.codehigh.document.CodeDocument
import com.hrm.codehigh.document.TextChange
import com.hrm.codehigh.document.computeLineStarts
import com.hrm.codehigh.document.lineIndexForOffset
import com.hrm.codehigh.document.updateLineStarts
import com.hrm.codehigh.lexer.LanguageRegistry

/**
 * Per-line highlight tokens.
 *
 * Token ranges are relative to the start of the line content and exclude its trailing newline.
 * When a token spans multiple lines (for example a block comment or triple-quoted string), its
 * text is split into one segment per line and [continuesFromPrevious] / [continuesToNext] mark
 * the crossing boundaries.
 */
data class LineHighlight(
    val tokens: List<CodeToken>,
    val continuesFromPrevious: Boolean,
    val continuesToNext: Boolean,
)

/**
 * Immutable highlighted snapshot of a source document.
 *
 * @param version Monotonically increasing session version.
 * @param source Full source text this snapshot was produced from.
 * @param language Language identifier used for tokenization.
 * @param lines One entry per logical line.
 */
data class HighlightSnapshot(
    val version: Long,
    val source: String,
    val language: String,
    val lines: List<LineHighlight>,
) {
    /** Number of logical lines in this snapshot. */
    val lineCount: Int get() = lines.size

    /** Returns tokens for [line], or an empty list when out of range. */
    fun tokensForLine(line: Int): List<CodeToken> = lines.getOrNull(line)?.tokens.orEmpty()
}

/**
 * Incremental highlighting session for editable documents.
 *
 * Unlike [IncrementalHighlighter], which only supports append-only streaming, this session accepts
 * arbitrary [TextChange] edits. It re-lexes only a bounded window around the edit, verifies that
 * tokenization before the edit still matches the cached lines, and finds a stable resynchronization
 * line to splice the unchanged suffix. Any inconsistency falls back to full tokenization.
 *
 * ```kotlin
 * val session = CodeHighlightSession("fun main() {}", "kotlin")
 * val change = TextChange(startOffset = 12, removedLength = 0, insertedText = "\n")
 * val snapshot = session.applyChange(change.applyTo(session.snapshot.source), change)
 * ```
 */
class CodeHighlightSession(
    initialCode: String = "",
    language: String = "",
) {
    /** Current language identifier. */
    var language: String = ""
        private set

    /** Current highlighted snapshot. */
    var snapshot: HighlightSnapshot = HighlightSnapshot(0, "", "", emptyList())
        private set

    /** Number of lines re-lexed by the most recent [applyChange] call. */
    var lastReparsedLineCount: Int = 0
        private set

    private var lineStarts: IntArray = intArrayOf(0)
    private var versionCounter: Long = 0

    init {
        this.language = language
        reset(initialCode)
    }

    /** Replaces the document and performs a full tokenization. */
    fun reset(code: String): HighlightSnapshot {
        val starts = computeLineStarts(code)
        val lines = fullLineHighlights(code, starts)
        lineStarts = starts
        return publish(code, lines, reparsedLines = lines.size)
    }

    /** Replaces the whole source without an explicit change description. */
    fun setCode(code: String): HighlightSnapshot {
        if (code == snapshot.source) return snapshot
        return reset(code)
    }

    /** Changes the language and re-tokenizes the current source from scratch. */
    fun setLanguage(newLanguage: String): HighlightSnapshot {
        if (newLanguage == language) return snapshot
        language = newLanguage
        val code = snapshot.source
        val starts = computeLineStarts(code)
        val lines = fullLineHighlights(code, starts)
        lineStarts = starts
        return publish(code, lines, reparsedLines = lines.size)
    }

    /**
     * Applies [change] together with the resulting [newCode] and returns the new snapshot.
     *
     * Callers must pass `newCode` equal to `change.applyTo(snapshot.source)`. If the change is
     * invalid or inconsistent, the session safely falls back to a full tokenization of [newCode].
     */
    fun applyChange(newCode: String, change: TextChange): HighlightSnapshot {
        val oldCode = snapshot.source
        if (!change.isValidFor(oldCode.length) ||
            newCode.length != oldCode.length - change.removedLength + change.insertedText.length
        ) {
            return reset(newCode)
        }
        val newStarts = updateLineStarts(
            oldStarts = lineStarts,
            startOffset = change.startOffset,
            removedLength = change.removedLength,
            insertedText = change.insertedText,
        )
        return applyChangeInternal(newCode, change, newStarts)
    }

    /**
     * Applies [change] using an already updated [document] from [CodeDocument.apply].
     *
     * Passing the resulting document lets the session reuse its incrementally updated line index
     * instead of scanning the full source again.
     */
    fun applyChange(document: CodeDocument, change: TextChange): HighlightSnapshot {
        val newCode = document.text
        val oldCode = snapshot.source
        if (!change.isValidFor(oldCode.length) ||
            newCode.length != oldCode.length - change.removedLength + change.insertedText.length
        ) {
            return reset(newCode)
        }
        return applyChangeInternal(newCode, change, document.lineStarts)
    }

    private fun applyChangeInternal(
        newCode: String,
        change: TextChange,
        newStarts: IntArray,
    ): HighlightSnapshot {
        val oldSnapshot = snapshot
        val oldCode = oldSnapshot.source
        val oldLines = oldSnapshot.lines
        val oldStarts = lineStarts

        val newLineCount = newStarts.size
        val delta = change.insertedText.length - change.removedLength
        val safeStart = change.startOffset
        val changeStartLine = lineIndexForOffset(newStarts, safeStart.coerceIn(0, newCode.length))
        val changeEndNew = (safeStart + change.insertedText.length).coerceIn(0, newCode.length)
        val lastChangedLine = lineIndexForOffset(newStarts, changeEndNew)

        var startLine = maxOf(0, changeStartLine - 1)

        while (true) {
            var windowEndLine = minOf(newLineCount, lastChangedLine + 1 + INITIAL_LOOKAHEAD)
            var prefixMismatch = false

            while (true) {
                val relexed = relexWindow(newCode, newStarts, startLine, windowEndLine)

                var prefixOk = true
                for (line in startLine until changeStartLine) {
                    if (line >= oldLines.size || relexed[line - startLine] != oldLines[line]) {
                        prefixOk = false
                        break
                    }
                }
                if (!prefixOk) {
                    prefixMismatch = true
                    break
                }

                val reachedEof = windowEndLine >= newLineCount
                val compareEnd = if (reachedEof) newLineCount else windowEndLine - 1
                var resyncNew = -1
                var resyncOld = -1
                var candidate = maxOf(lastChangedLine + 1, startLine)
                while (candidate < compareEnd) {
                    if (!relexed[candidate - startLine].continuesFromPrevious) {
                        val oldOffset = newStarts[candidate] - delta
                        if (oldOffset in 0..oldCode.length) {
                            val oldIndex = lineIndexForOffset(oldStarts, oldOffset)
                            if (oldIndex < oldLines.size &&
                                oldStarts[oldIndex] == oldOffset &&
                                !oldLines[oldIndex].continuesFromPrevious
                            ) {
                                var matches = true
                                var line = candidate
                                while (line < compareEnd) {
                                    val oldLine = oldIndex + (line - candidate)
                                    if (oldLine >= oldLines.size ||
                                        relexed[line - startLine] != oldLines[oldLine]
                                    ) {
                                        matches = false
                                        break
                                    }
                                    line++
                                }
                                if (matches) {
                                    resyncNew = candidate
                                    resyncOld = oldIndex
                                    break
                                }
                            }
                        }
                    }
                    candidate++
                }

                if (resyncNew >= 0) {
                    val merged = ArrayList<LineHighlight>(newLineCount)
                    merged.addAll(oldLines.subList(0, startLine))
                    merged.addAll(relexed.subList(0, resyncNew - startLine))
                    merged.addAll(oldLines.subList(resyncOld, oldLines.size))
                    if (merged.size != newLineCount) {
                        return reset(newCode)
                    }
                    lineStarts = newStarts
                    return publish(newCode, merged, reparsedLines = resyncNew - startLine)
                }

                if (reachedEof) {
                    val merged = ArrayList<LineHighlight>(newLineCount)
                    merged.addAll(oldLines.subList(0, startLine))
                    merged.addAll(relexed)
                    if (merged.size != newLineCount) {
                        return reset(newCode)
                    }
                    lineStarts = newStarts
                    return publish(newCode, merged, reparsedLines = newLineCount - startLine)
                }

                val span = windowEndLine - startLine
                windowEndLine = minOf(newLineCount, startLine + maxOf(span * 2, span + INITIAL_LOOKAHEAD))
            }

            if (startLine == 0) {
                return reset(newCode)
            }
            val step = maxOf(1, startLine / 2)
            startLine = maxOf(0, startLine - step)
        }
    }

    private fun publish(
        source: String,
        lines: List<LineHighlight>,
        reparsedLines: Int,
    ): HighlightSnapshot {
        versionCounter += 1
        lastReparsedLineCount = reparsedLines
        val next = HighlightSnapshot(
            version = versionCounter,
            source = source,
            language = language,
            lines = lines,
        )
        snapshot = next
        return next
    }

    private fun fullLineHighlights(code: String, starts: IntArray): List<LineHighlight> {
        val safeTokens = runCatching { LanguageRegistry.getOrPlain(language).tokenize(code) }
            .getOrDefault(emptyList())
        return buildLineHighlightsForRange(code, safeTokens, starts, 0, starts.size)
    }

    private fun relexWindow(
        code: String,
        starts: IntArray,
        startLine: Int,
        endLine: Int,
    ): List<LineHighlight> {
        val subStart = starts[startLine]
        val subEnd = if (endLine < starts.size) starts[endLine] - 1 else code.length
        val sub = code.substring(subStart, subEnd)
        val tokens = runCatching { LanguageRegistry.getOrPlain(language).tokenize(sub) }
            .getOrDefault(emptyList())
            .map { token ->
                CodeToken(
                    type = token.type,
                    text = token.text,
                    range = (token.range.first + subStart) until (token.range.last + 1 + subStart),
                )
            }
        return buildLineHighlightsForRange(code, tokens, starts, startLine, endLine - startLine)
    }

    private companion object {
        private const val INITIAL_LOOKAHEAD = 32
    }
}

private fun buildLineHighlightsForRange(
    code: String,
    tokens: List<CodeToken>,
    lineStarts: IntArray,
    startLine: Int,
    lineCount: Int,
): List<LineHighlight> {
    val tokenLists = Array(lineCount) { ArrayList<CodeToken>() }
    val fromPrevious = BooleanArray(lineCount)
    val toNext = BooleanArray(lineCount)
    val endLine = startLine + lineCount

    for (token in tokens) {
        val tokenStart = token.range.first
        val tokenEnd = token.range.last + 1
        if (tokenStart >= tokenEnd) continue
        var line = lineIndexForOffset(lineStarts, tokenStart.coerceIn(0, code.length))
        while (line < lineStarts.size && line < endLine) {
            val lineStart = lineStarts[line]
            if (lineStart >= tokenEnd) break
            val contentEnd = if (line + 1 < lineStarts.size) lineStarts[line + 1] - 1 else code.length
            if (line >= startLine && tokenStart < lineStart) {
                fromPrevious[line - startLine] = true
                if (line - 1 >= startLine) {
                    toNext[line - 1 - startLine] = true
                }
            }
            if (line >= startLine) {
                val segmentStart = maxOf(tokenStart, lineStart)
                val segmentEnd = minOf(tokenEnd, contentEnd)
                if (segmentStart < segmentEnd) {
                    val relativeStart = segmentStart - lineStart
                    val relativeEnd = segmentEnd - lineStart
                    tokenLists[line - startLine].add(
                        CodeToken(
                            type = token.type,
                            text = code.substring(segmentStart, segmentEnd),
                            range = relativeStart until relativeEnd,
                        )
                    )
                }
            }
            line++
        }
    }

    return List(lineCount) { index ->
        LineHighlight(
            tokens = tokenLists[index],
            continuesFromPrevious = fromPrevious[index],
            continuesToNext = toNext[index],
        )
    }
}
