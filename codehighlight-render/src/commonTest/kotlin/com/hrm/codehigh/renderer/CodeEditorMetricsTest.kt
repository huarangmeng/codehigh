package com.hrm.codehigh.renderer

import com.hrm.codehigh.document.CodeDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeEditorMetricsTest {

    @Test
    fun should_mapLinesAndVisibleRange_when_softWrapDisabled() {
        val metrics = EditorLayoutMetrics(
            document = CodeDocument("a\nb\nc"),
            softWrap = false,
            wrapWidthPx = 200f,
            baseLineHeightPx = 10f,
            charWidthPx = 8f,
            topPaddingPx = 2f,
            bottomPaddingPx = 4f,
        )
        assertEquals(3, metrics.lineCount)
        assertEquals(2f, metrics.lineTop(0))
        assertEquals(12f, metrics.lineTop(1))
        assertEquals(36f, metrics.totalHeightPx)
        assertEquals(0, metrics.lineAtY(0f))
        assertEquals(1, metrics.lineAtY(12f))
        assertEquals(2, metrics.lineAtY(100f))
        assertEquals(0..1, metrics.visibleLineRange(scrollY = 0f, viewportHeightPx = 15f, overscan = 0))
    }

    @Test
    fun should_refineHeightAndPrefix_when_measuredHeightUpdated() {
        val metrics = EditorLayoutMetrics(
            document = CodeDocument("a\nb\nc"),
            softWrap = false,
            wrapWidthPx = 200f,
            baseLineHeightPx = 10f,
            charWidthPx = 8f,
            topPaddingPx = 2f,
            bottomPaddingPx = 4f,
        )
        metrics.updateLineHeight(0, 30f)
        assertEquals(32f, metrics.lineTop(1))
        assertEquals(42f, metrics.lineTop(2))
        assertEquals(56f, metrics.totalHeightPx)
        assertEquals(0, metrics.lineAtY(31f))
        assertEquals(1, metrics.lineAtY(32f))
    }

    @Test
    fun should_estimateWrappedHeight_when_softWrapEnabled() {
        val metrics = EditorLayoutMetrics(
            document = CodeDocument("0123456789012345678901234"),
            softWrap = true,
            wrapWidthPx = 40f,
            baseLineHeightPx = 10f,
            charWidthPx = 8f,
            topPaddingPx = 0f,
            bottomPaddingPx = 0f,
        )
        assertEquals(25, metrics.maxLineLengthChars)
        assertEquals(50f, metrics.totalHeightPx)
        assertTrue(metrics.visibleLineRange(0f, 50f, 0) == 0..0)
    }

    @Test
    fun should_applyBatchHeightsAndRebuildPrefixes_when_multipleLinesMeasured() {
        val metrics = EditorLayoutMetrics(
            document = CodeDocument("a\nb\nc"),
            softWrap = false,
            wrapWidthPx = 200f,
            baseLineHeightPx = 10f,
            charWidthPx = 8f,
            topPaddingPx = 2f,
            bottomPaddingPx = 4f,
        )
        metrics.updateLineHeights(listOf(0 to 30f, 2 to 20f))
        assertEquals(2f, metrics.lineTop(0))
        assertEquals(32f, metrics.lineTop(1))
        assertEquals(42f, metrics.lineTop(2))
        assertEquals(66f, metrics.totalHeightPx)
    }
}
