package com.hrm.codehigh.renderer

import androidx.compose.ui.text.TextLayoutResult
import com.hrm.codehigh.stream.LineHighlight

/**
 * Bounded LRU cache of measured line layouts and line-number layouts. Unchanged lines reuse the
 * same [LineHighlight] instance from [com.hrm.codehigh.stream.CodeHighlightSession], so cache
 * lookups stay cheap after single-line edits.
 */
internal class EditorLineLayoutCache(
    private val maxLineEntries: Int = 256,
    private val maxNumberEntries: Int = 128,
) {
    private data class LineKey(
        val text: String,
        val highlight: LineHighlight?,
    )

    private val lineLayouts = LinkedHashMap<LineKey, TextLayoutResult>()
    private val numberLayouts = LinkedHashMap<String, TextLayoutResult>()

    fun getLine(text: String, highlight: LineHighlight?): TextLayoutResult? {
        val key = LineKey(text, highlight)
        val cached = lineLayouts.remove(key) ?: return null
        lineLayouts[key] = cached
        return cached
    }

    fun putLine(text: String, highlight: LineHighlight?, layout: TextLayoutResult) {
        val key = LineKey(text, highlight)
        lineLayouts.remove(key)
        lineLayouts[key] = layout
        trimToSize(lineLayouts, maxLineEntries)
    }

    fun getLineNumber(label: String): TextLayoutResult? {
        val cached = numberLayouts.remove(label) ?: return null
        numberLayouts[label] = cached
        return cached
    }

    fun putLineNumber(label: String, layout: TextLayoutResult) {
        numberLayouts.remove(label)
        numberLayouts[label] = layout
        trimToSize(numberLayouts, maxNumberEntries)
    }

    private fun <K, V> trimToSize(map: LinkedHashMap<K, V>, maxEntries: Int) {
        while (map.size > maxEntries) {
            val iterator = map.keys.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }
}
