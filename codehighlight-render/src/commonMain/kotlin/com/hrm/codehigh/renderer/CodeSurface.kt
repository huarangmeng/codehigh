package com.hrm.codehigh.renderer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import com.hrm.codehigh.ast.CodeToken
import com.hrm.codehigh.ast.TokenType
import com.hrm.codehigh.stream.LineHighlight
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shared per-line model consumed by both the static [CodeBlock] adapter and the interactive
 * [CodeBlock] editor adapter.
 */
internal data class CodeLineSnapshot(
    val text: String,
    val highlight: LineHighlight?,
    val kind: CodeLineKind = CodeLineKind.NORMAL,
)

/**
 * Splits full-document tokens into line-local [LineHighlight] data and resolves visual line kinds.
 * This keeps the static and editable paths on the same line model without coupling their renderers.
 */
internal fun buildCodeLineSnapshots(
    sourceLines: List<String>,
    tokens: List<CodeToken>,
    language: String = "",
    highlightedLines: Set<Int> = emptySet(),
    startLineIndex: Int = 0,
): List<CodeLineSnapshot> {
    if (sourceLines.isEmpty()) return emptyList()
    val lineStarts = IntArray(sourceLines.size)
    var offset = 0
    for (index in sourceLines.indices) {
        lineStarts[index] = offset
        offset += sourceLines[index].length + 1
    }

    val tokenLists = Array(sourceLines.size) { ArrayList<CodeToken>() }
    val continuesFromPrevious = BooleanArray(sourceLines.size)
    val continuesToNext = BooleanArray(sourceLines.size)

    for (token in tokens) {
        val tokenStart = token.range.first
        val tokenEnd = token.range.last + 1
        if (tokenStart >= tokenEnd) continue
        var line = lineIndexForOffset(lineStarts, tokenStart)
        while (line < sourceLines.size) {
            val lineStart = lineStarts[line]
            if (lineStart >= tokenEnd) break
            val lineEnd = lineStart + sourceLines[line].length
            if (tokenStart < lineStart) {
                continuesFromPrevious[line] = true
                if (line - 1 >= 0) continuesToNext[line - 1] = true
            }
            val segmentStart = maxOf(tokenStart, lineStart)
            val segmentEnd = minOf(tokenEnd, lineEnd)
            if (segmentStart < segmentEnd) {
                val relativeStart = segmentStart - lineStart
                val relativeEnd = segmentEnd - lineStart
                tokenLists[line].add(
                    CodeToken(
                        type = token.type,
                        text = sourceLines[line].substring(relativeStart, relativeEnd),
                        range = relativeStart until relativeEnd,
                    )
                )
            }
            line++
        }
    }

    return List(sourceLines.size) { index ->
        CodeLineSnapshot(
            text = sourceLines[index],
            highlight = LineHighlight(
                tokens = tokenLists[index],
                continuesFromPrevious = continuesFromPrevious[index],
                continuesToNext = continuesToNext[index],
            ),
            kind = resolveLineKind(
                lineIndex = startLineIndex + index,
                lineText = sourceLines[index],
                language = language,
                highlightedLines = highlightedLines,
            ),
        )
    }
}

private fun lineIndexForOffset(lineStarts: IntArray, offset: Int): Int {
    var low = 0
    var high = lineStarts.lastIndex
    var result = 0
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lineStarts[mid] <= offset) {
            result = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return result
}

/**
 * Builds the styled text for one logical line. Token ranges are line-local and may be partial for
 * tokens that span multiple lines.
 */
internal fun buildCodeLineAnnotatedString(
    lineText: String,
    highlight: LineHighlight?,
    colors: CodeColors,
): AnnotatedString {
    if (lineText.isEmpty()) return AnnotatedString("")
    val tokens = highlight?.tokens.orEmpty()
    if (tokens.isEmpty()) return AnnotatedString(lineText)
    return buildAnnotatedString {
        var cursor = 0
        for (token in tokens) {
            val start = token.range.first.coerceIn(0, lineText.length)
            val end = (token.range.last + 1).coerceIn(start, lineText.length)
            if (end <= cursor) continue
            if (start > cursor) {
                append(lineText.substring(cursor, start))
            }
            val segmentStart = maxOf(start, cursor)
            if (segmentStart < end) {
                pushStyle(
                    SpanStyle(
                        color = colors.colorFor(token.type),
                        fontWeight = if (token.type == TokenType.KEYWORD) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                        fontStyle = if (token.type == TokenType.COMMENT) {
                            FontStyle.Italic
                        } else {
                            FontStyle.Normal
                        },
                    )
                )
                append(lineText.substring(segmentStart, end))
                pop()
                cursor = end
            }
        }
        if (cursor < lineText.length) {
            append(lineText.substring(cursor))
        }
    }
}

/**
 * Measures one line through the shared LRU cache. [styleKey] distinguishes lines that share text and
 * tokens but use different base styles, such as diff meta lines.
 */
internal fun CodeLineLayoutCache.measureLine(
    lineText: String,
    highlight: LineHighlight?,
    colors: CodeColors,
    baseTextStyle: TextStyle,
    textMeasurer: TextMeasurer,
    softWrap: Boolean,
    wrapWidthPx: Float,
    styleKey: Any? = null,
): TextLayoutResult {
    return getLine(lineText, highlight, styleKey) ?: run {
        val annotated = buildCodeLineAnnotatedString(lineText, highlight, colors)
        val measured = textMeasurer.measure(
            text = annotated,
            style = baseTextStyle,
            softWrap = softWrap,
            constraints = if (softWrap) {
                Constraints(maxWidth = wrapWidthPx.roundToInt().coerceAtLeast(1))
            } else {
                Constraints()
            },
            skipCache = false,
        )
        putLine(lineText, highlight, measured, styleKey)
        measured
    }
}

/** Measures a line number or diff marker label through the shared LRU cache. */
internal fun CodeLineLayoutCache.measureLabel(
    label: String,
    style: TextStyle,
    textMeasurer: TextMeasurer,
): TextLayoutResult {
    return getLineNumber(label) ?: run {
        val measured = textMeasurer.measure(
            text = label,
            style = style,
            softWrap = false,
            skipCache = false,
        )
        putLineNumber(label, measured)
        measured
    }
}

internal fun DrawScope.drawCodeLineNumber(
    layout: TextLayoutResult,
    lineTop: Float,
    numberWidthPx: Float,
    lineNumberPaddingPx: Float,
    baseLineHeightPx: Float,
) {
    val textX = (numberWidthPx - lineNumberPaddingPx - layout.size.width).coerceAtLeast(0f)
    val firstRowHeight = max(baseLineHeightPx, layout.size.height.toFloat())
    val textY = lineTop + ((firstRowHeight - layout.size.height) / 2f).coerceAtLeast(0f)
    drawText(layout, topLeft = Offset(textX, textY))
}

internal fun searchMatchesOnLine(
    matches: List<TextRange>,
    lineStart: Int,
    lineEnd: Int,
): List<TextRange> {
    if (matches.isEmpty() || lineStart >= lineEnd) return emptyList()
    var low = 0
    var high = matches.lastIndex
    var first = matches.size
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (matches[mid].max > lineStart) {
            first = mid
            high = mid - 1
        } else {
            low = mid + 1
        }
    }
    if (first == matches.size) return emptyList()
    val result = ArrayList<TextRange>()
    var index = first
    while (index < matches.size && matches[index].min < lineEnd) {
        result.add(matches[index])
        index++
    }
    return result
}

internal fun decorationsOnLine(
    decorations: List<CodeDecoration>,
    lineStart: Int,
    lineEnd: Int,
): List<CodeDecoration> {
    if (decorations.isEmpty() || lineStart >= lineEnd) return emptyList()
    val result = ArrayList<CodeDecoration>()
    for (decoration in decorations) {
        if (decoration.range.min >= lineEnd) break
        if (decoration.range.max > lineStart) {
            result.add(decoration)
        }
    }
    return result
}

internal fun DrawScope.drawCodeRangeHighlight(
    layoutResult: TextLayoutResult,
    localStart: Int,
    localEnd: Int,
    top: Float,
    leftPadding: Float,
    color: Color,
) {
    if (localStart >= localEnd) return
    val path = layoutResult.getPathForRange(localStart, localEnd)
    translate(left = leftPadding, top = top) {
        drawPath(path, color = color)
    }
}

internal fun DrawScope.drawCodeRangeUnderline(
    layoutResult: TextLayoutResult,
    localStart: Int,
    localEnd: Int,
    top: Float,
    leftPadding: Float,
    color: Color,
    strokeWidth: Float,
) {
    if (localStart >= localEnd) return
    val textLength = layoutResult.layoutInput.text.length
    val safeStart = localStart.coerceIn(0, textLength)
    val safeEnd = localEnd.coerceIn(safeStart, textLength)
    if (safeStart >= safeEnd) return
    val startLine = layoutResult.getLineForOffset(safeStart)
    val endLine = layoutResult.getLineForOffset((safeEnd - 1).coerceAtLeast(safeStart))
    for (line in startLine..endLine) {
        val visualStart = max(safeStart, layoutResult.getLineStart(line))
        val visualEnd = minOf(safeEnd, layoutResult.getLineEnd(line))
        if (visualEnd <= visualStart) continue
        val startX = layoutResult.getHorizontalPosition(visualStart, usePrimaryDirection = true)
        val endX = layoutResult.getHorizontalPosition(visualEnd, usePrimaryDirection = true)
        val y = top + layoutResult.getLineBottom(line) - strokeWidth
        drawLine(
            color = color,
            start = Offset(leftPadding + startX, y),
            end = Offset(leftPadding + endX, y),
            strokeWidth = strokeWidth,
        )
    }
}
