package com.hrm.codehigh.renderer

import com.hrm.codehigh.document.CodeDocument
import kotlin.math.abs

/**
 * Shared line height map for code surfaces.
 *
 * In viewport mode, off-screen lines use estimated heights and visible lines replace estimates with
 * measured heights. In static intrinsic-height mode, all lines keep the fixed measured line height.
 */
internal class CodeLineMetrics(
    val document: CodeDocument,
    val softWrap: Boolean,
    val wrapWidthPx: Float,
    val baseLineHeightPx: Float,
    val charWidthPx: Float,
    val topPaddingPx: Float,
    val bottomPaddingPx: Float,
) {
    val lineCount: Int = document.lineCount
    private val heights = FloatArray(lineCount) { estimateHeight(it) }
    private val prefix = FloatArray(lineCount + 1)

    val maxLineLengthChars: Int = run {
        var maxLength = 0
        for (line in 0 until lineCount) {
            val length = document.lineLength(line)
            if (length > maxLength) maxLength = length
        }
        maxLength
    }

    init {
        prefix[0] = topPaddingPx
        for (line in 0 until lineCount) {
            prefix[line + 1] = prefix[line] + heights[line]
        }
    }

    val totalHeightPx: Float
        get() = prefix[lineCount] + bottomPaddingPx

    fun lineTop(line: Int): Float = prefix[line.coerceIn(0, lineCount - 1)]

    fun lineHeight(line: Int): Float = heights[line.coerceIn(0, lineCount - 1)]

    fun updateLineHeight(line: Int, height: Float) {
        if (line !in 0 until lineCount) return
        val safeHeight = height.coerceAtLeast(1f)
        if (abs(heights[line] - safeHeight) < 0.5f) return
        heights[line] = safeHeight
        for (index in line until lineCount) {
            prefix[index + 1] = prefix[index] + heights[index]
        }
    }

    /** Applies a batch of measured heights and recomputes prefix sums only once. */
    fun updateLineHeights(updates: List<Pair<Int, Float>>) {
        if (updates.isEmpty()) return
        var firstChanged = lineCount
        for ((line, height) in updates) {
            if (line !in 0 until lineCount) continue
            val safeHeight = height.coerceAtLeast(1f)
            if (abs(heights[line] - safeHeight) < 0.5f) continue
            heights[line] = safeHeight
            if (line < firstChanged) firstChanged = line
        }
        if (firstChanged == lineCount) return
        for (index in firstChanged until lineCount) {
            prefix[index + 1] = prefix[index] + heights[index]
        }
    }

    fun lineAtY(y: Float): Int {
        val target = y.coerceAtLeast(0f)
        var low = 0
        var high = lineCount - 1
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (prefix[mid] <= target) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    fun visibleLineRange(scrollY: Float, viewportHeightPx: Float, overscan: Int): IntRange {
        val safeScroll = scrollY.coerceAtLeast(0f)
        val safeHeight = viewportHeightPx.coerceAtLeast(1f)
        val first = (lineAtY(safeScroll) - overscan.coerceAtLeast(0)).coerceAtLeast(0)
        val last = (lineAtY(safeScroll + safeHeight) + overscan.coerceAtLeast(0))
            .coerceAtMost(lineCount - 1)
        return first..maxOf(first, last)
    }

    private fun estimateHeight(line: Int): Float {
        val lineHeight = baseLineHeightPx.coerceAtLeast(1f)
        if (!softWrap) return lineHeight
        val length = document.lineLength(line)
        val columns = (wrapWidthPx / charWidthPx.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        val rows = ((length + columns - 1) / columns).coerceAtLeast(1)
        return lineHeight * rows
    }
}
