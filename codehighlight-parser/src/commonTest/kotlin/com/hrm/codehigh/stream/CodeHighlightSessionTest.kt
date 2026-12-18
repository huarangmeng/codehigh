package com.hrm.codehigh.stream

import com.hrm.codehigh.ast.CodeToken
import com.hrm.codehigh.document.CodeDocument
import com.hrm.codehigh.document.TextChange
import com.hrm.codehigh.lexer.LanguageRegistry
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeHighlightSessionTest {

    private fun fullSnapshot(code: String, language: String): List<LineHighlight> {
        // Build the expected per-line structure independently using the public lexer output.
        val lexer = LanguageRegistry.getOrPlain(language)
        val tokens = lexer.tokenize(code)
        val document = CodeDocument(code)
        val lineStarts = IntArray(document.lineCount) { document.lineStart(it) }
        val lists = Array(document.lineCount) { ArrayList<CodeToken>() }
        val fromPrev = BooleanArray(document.lineCount)
        val toNext = BooleanArray(document.lineCount)

        fun lineIndexOf(offset: Int): Int {
            var low = 0
            var high = lineStarts.lastIndex
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (lineStarts[mid] <= offset) low = mid + 1 else high = mid - 1
            }
            return (low - 1).coerceAtLeast(0)
        }

        for (token in tokens) {
            val start = token.range.first
            val end = token.range.last + 1
            if (start >= end) continue
            var line = lineIndexOf(start.coerceIn(0, code.length))
            while (line < document.lineCount) {
                val lineStart = lineStarts[line]
                if (lineStart >= end) break
                val contentEnd = if (line + 1 < document.lineCount) lineStarts[line + 1] - 1 else code.length
                if (start < lineStart) {
                    fromPrev[line] = true
                    if (line > 0) toNext[line - 1] = true
                }
                val segmentStart = maxOf(start, lineStart)
                val segmentEnd = minOf(end, contentEnd)
                if (segmentStart < segmentEnd) {
                    lists[line].add(
                        CodeToken(
                            token.type,
                            code.substring(segmentStart, segmentEnd),
                            (segmentStart - lineStart) until (segmentEnd - lineStart),
                        )
                    )
                }
                line++
            }
        }
        return List(document.lineCount) { index -> LineHighlight(lists[index], fromPrev[index], toNext[index]) }
    }

    private fun assertLineCoverage(snapshot: HighlightSnapshot) {
        val document = CodeDocument(snapshot.source)
        snapshot.lines.forEachIndexed { index, line ->
            val reconstructed = line.tokens.joinToString("") { it.text }
            assertEquals(document.lineText(index), reconstructed, "token text coverage mismatch at line $index")
            line.tokens.forEach { token ->
                assertTrue(token.range.first >= 0, "negative token start")
                assertTrue(token.range.last < document.lineLength(index).coerceAtLeast(1) || token.text.isEmpty())
            }
        }
    }

    @Test
    fun should_buildSnapshot_when_sessionCreated() {
        val session = CodeHighlightSession("fun main() {\n    println(\"hi\")\n}", "kotlin")
        assertEquals(3, session.snapshot.lineCount)
        assertEquals(1L, session.snapshot.version)
        assertEquals("kotlin", session.snapshot.language)
        assertLineCoverage(session.snapshot)
        assertTrue(session.snapshot.tokensForLine(0).any { it.text == "fun" })
        assertTrue(session.snapshot.tokensForLine(1).any { it.text == "\"hi\"" })
    }

    @Test
    fun should_incrementVersionAndUpdateSource_when_changeApplied() {
        val session = CodeHighlightSession("val a = 1", "kotlin")
        val change = TextChange(startOffset = 8, removedLength = 1, insertedText = "42")
        val nextCode = change.applyTo(session.snapshot.source)
        val snapshot = session.applyChange(nextCode, change)

        assertEquals(2L, snapshot.version)
        assertEquals("val a = 42", snapshot.source)
        assertTrue(snapshot.tokensForLine(0).any { it.text == "42" })
        assertLineCoverage(snapshot)
    }

    @Test
    fun should_reparseFromMultilineToken_when_commentCloses() {
        val session = CodeHighlightSession("/*\nhello", "kotlin")
        val change = TextChange(startOffset = 8, removedLength = 0, insertedText = "\n*/\nfun test() {}")
        val nextCode = change.applyTo(session.snapshot.source)
        val snapshot = session.applyChange(nextCode, change)

        assertTrue(snapshot.lines[0].continuesToNext)
        assertTrue(snapshot.lines[1].continuesFromPrevious)
        assertTrue(snapshot.tokensForLine(3).any { it.text == "fun" })
        assertEquals(fullSnapshot(nextCode, "kotlin"), snapshot.lines)
    }

    @Test
    fun should_reparseOnlyLocalWindow_when_editingSingleLineInLargeDocument() {
        val code = (0 until 500).joinToString("\n") { "val value$it = $it + 1" }
        val session = CodeHighlightSession(code, "kotlin")
        val line = 250
        val offset = 4 // inside "val value250 = 250 + 1"
        val lineStart = session.snapshot.source.let { source ->
            var start = 0
            repeat(line) {
                start = source.indexOf('\n', start) + 1
            }
            start
        }
        val change = TextChange(lineStart + offset, 0, "x")
        val nextCode = change.applyTo(session.snapshot.source)
        val snapshot = session.applyChange(nextCode, change)

        assertTrue(
            session.lastReparsedLineCount in 1..4,
            "expected local reparse, got ${session.lastReparsedLineCount} lines",
        )
        assertEquals(fullSnapshot(nextCode, "kotlin"), snapshot.lines)
    }

    @Test
    fun should_reportFullWindow_when_editChangesMultilineTokenState() {
        val code = (0 until 100).joinToString("\n") { "val value$it = $it + 1" }
        val session = CodeHighlightSession(code, "kotlin")
        val change = TextChange(0, 0, "/*")
        val nextCode = change.applyTo(code)
        val snapshot = session.applyChange(nextCode, change)

        assertTrue(session.lastReparsedLineCount >= 100, "expected broad reparse, got ${session.lastReparsedLineCount}")
        assertEquals(fullSnapshot(nextCode, "kotlin"), snapshot.lines)
    }

    @Test
    fun should_backtrackToSafeStart_when_editingInsideMultilineHtmlTag() {
        val code = listOf(
            "<div",
            "  class=\"a\"",
            "  id=\"first\"",
            ">",
            "  <p>text</p>",
        ).joinToString("\n")
        val session = CodeHighlightSession(code, "html")
        val offset = code.indexOf("first")
        val change = TextChange(offset, 5, "second")
        val nextCode = change.applyTo(code)
        val snapshot = session.applyChange(nextCode, change)

        assertEquals(fullSnapshot(nextCode, "html"), snapshot.lines)
        assertLineCoverage(snapshot)
    }

    @Test
    fun should_matchFullTokenization_when_randomEditsApplied() {
        val triple = "\"\"\""
        val samples = mapOf(
            "kotlin" to listOf(
                "package demo",
                "/* block",
                "   comment */",
                "fun main() {",
                "    val text = $triple",
                "multi",
                "line",
                triple,
                "    // line comment",
                "    println(\"hi \$text\")",
                "}",
            ).joinToString("\n"),
            "python" to listOf(
                "def hello(name):",
                "    # comment",
                "    text = $triple" + "multi",
                "line$triple",
                "    other = '''still inside'''",
                "    return text",
            ).joinToString("\n"),
            "javascript" to listOf(
                "function test(x) {",
                "  /* multi",
                "     line */",
                "  const tpl = `hello",
                "world`;",
                "  return /ab+c/.test(x) ? tpl : \"no\";",
                "}",
            ).joinToString("\n"),
            "html" to listOf(
                "<div",
                "  class=\"a\"",
                "  id=\"first\"",
                ">",
                "  <p>text</p>",
                "  <!-- comment",
                "  still comment -->",
                "</div>",
            ).joinToString("\n"),
            "json" to listOf(
                "{",
                "  \"name\": \"demo\",",
                "  \"items\": [1, 2, 3],",
                "  \"nested\": {\"ok\": true}",
                "}",
            ).joinToString("\n"),
            "diff" to listOf(
                "diff --git a/a.kt b/a.kt",
                "@@ -1,2 +1,2 @@",
                "-old line",
                "+new line",
                " context",
            ).joinToString("\n"),
        )
        val insertions = listOf("", "a", " ", "\n", "/*", "*/", "\"\"\"", "'''", "<div", ">", "//", "{", "}", "\"", "`", "#")

        for ((language, sample) in samples) {
            val random = Random(language.hashCode())
            val session = CodeHighlightSession(sample, language)
            var current = sample
            repeat(80) { step ->
                val start = random.nextInt(current.length + 1)
                val removed = random.nextInt(0, minOf(6, current.length - start) + 1)
                val inserted = insertions[random.nextInt(insertions.size)]
                val change = TextChange(start, removed, inserted)
                val next = change.applyTo(current)
                val snapshot = session.applyChange(next, change)
                val expected = fullSnapshot(next, language)
                assertEquals(
                    expected,
                    snapshot.lines,
                    "Mismatch at $language step $step start=$start removed=$removed inserted=${inserted.replace("\n", "\\n")}",
                )
                current = next
            }
            assertLineCoverage(session.snapshot)
        }
    }

    @Test
    fun should_fallbackToFullParse_when_changeIsInvalid() {
        val session = CodeHighlightSession("val a = 1", "kotlin")
        val snapshot = session.applyChange("val b = 2", TextChange(999, 2, "x"))
        assertEquals("val b = 2", snapshot.source)
        assertEquals(fullSnapshot("val b = 2", "kotlin"), snapshot.lines)
        assertEquals(2L, snapshot.version)
    }

    @Test
    fun should_retokenizeFromScratch_when_languageChanges() {
        val session = CodeHighlightSession("def hello(): pass", "python")
        val previousVersion = session.snapshot.version
        val snapshot = session.setLanguage("kotlin")
        assertEquals("kotlin", snapshot.language)
        assertEquals(previousVersion + 1, snapshot.version)
        assertEquals(fullSnapshot("def hello(): pass", "kotlin"), snapshot.lines)
        assertEquals(snapshot, session.setLanguage("kotlin"))
    }

    @Test
    fun should_keepSnapshot_when_settingSameCode() {
        val session = CodeHighlightSession("val a = 1", "kotlin")
        val before = session.snapshot
        val same = session.setCode("val a = 1")
        assertEquals(before, same)
        assertEquals(before.version, same.version)
    }
}
