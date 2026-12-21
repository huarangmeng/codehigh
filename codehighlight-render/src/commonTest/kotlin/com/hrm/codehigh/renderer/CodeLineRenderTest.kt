package com.hrm.codehigh.renderer

import com.hrm.codehigh.ast.CodeToken
import com.hrm.codehigh.ast.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals

class CodeLineRenderTest {

    @Test
    fun should_markHighlightedLines_when_highlightedLinesProvided() {
        val renders = buildLineRenders(
            sourceLines = listOf("fun hello()", "println(\"ok\")", "return"),
            tokens = listOf(
                CodeToken(TokenType.KEYWORD, "fun", 0 until 3),
                CodeToken(TokenType.PLAIN, " hello()", 3 until 11),
                CodeToken(TokenType.PLAIN, "\n", 11 until 12),
                CodeToken(TokenType.FUNCTION, "println", 12 until 19),
                CodeToken(TokenType.PLAIN, "(\"ok\")", 19 until 25),
                CodeToken(TokenType.PLAIN, "\n", 25 until 26),
                CodeToken(TokenType.KEYWORD, "return", 26 until 32)
            ),
            colors = CodeDefaults.darkColors(),
            language = "kotlin",
            highlightedLines = setOf(2)
        )

        assertEquals(CodeLineKind.NORMAL, renders[0].kind)
        assertEquals(CodeLineKind.HIGHLIGHTED, renders[1].kind)
        assertEquals(CodeLineKind.NORMAL, renders[2].kind)
    }

    @Test
    fun should_markDiffLines_when_diffLanguageProvided() {
        assertEquals(CodeLineKind.DIFF_META_HEADER, resolveLineKind(0, "diff --git a/a.kt b/a.kt", "diff", emptySet()))
        assertEquals(CodeLineKind.DIFF_META_HUNK, resolveLineKind(1, "@@ -1,2 +1,2 @@", "diff", emptySet()))
        assertEquals(CodeLineKind.DIFF_REMOVED, resolveLineKind(2, "-old line", "diff", emptySet()))
        assertEquals(CodeLineKind.DIFF_ADDED, resolveLineKind(3, "+new line", "diff", emptySet()))
        assertEquals(CodeLineKind.NORMAL, resolveLineKind(4, " unchanged", "diff", emptySet()))
    }

    @Test
    fun should_splitMultilineTokensIntoLineLocalHighlights_when_buildingSnapshots() {
        val code = "val a = 1\n/* comment\nstill */\nval b = 2"
        val commentStart = code.indexOf("/*")
        val commentEnd = code.indexOf("*/") + 1
        val snapshots = buildCodeLineSnapshots(
            sourceLines = code.split("\n"),
            tokens = listOf(
                CodeToken(
                    type = TokenType.COMMENT,
                    text = code.substring(commentStart, commentEnd + 1),
                    range = commentStart..commentEnd,
                )
            ),
        )

        assertEquals(4, snapshots.size)
        val firstCommentLine = snapshots[1].highlight!!
        assertEquals("/* comment", firstCommentLine.tokens.single().text)
        assertEquals(0..9, firstCommentLine.tokens.single().range)
        assertEquals(false, firstCommentLine.continuesFromPrevious)
        assertEquals(true, firstCommentLine.continuesToNext)

        val secondCommentLine = snapshots[2].highlight!!
        assertEquals("still */", secondCommentLine.tokens.single().text)
        assertEquals(0..7, secondCommentLine.tokens.single().range)
        assertEquals(true, secondCommentLine.continuesFromPrevious)
        assertEquals(false, secondCommentLine.continuesToNext)
        assertEquals(emptyList(), snapshots[0].highlight!!.tokens)
        assertEquals(emptyList(), snapshots[3].highlight!!.tokens)
    }

    @Test
    fun should_resolveLineKinds_when_buildingSnapshots() {
        val snapshots = buildCodeLineSnapshots(
            sourceLines = listOf(
                "diff --git a/a.kt b/a.kt",
                "@@ -1,2 +1,2 @@",
                "-old line",
                "+new line",
                " unchanged",
            ),
            tokens = emptyList(),
            language = "diff",
        )
        assertEquals(
            listOf(
                CodeLineKind.DIFF_META_HEADER,
                CodeLineKind.DIFF_META_HUNK,
                CodeLineKind.DIFF_REMOVED,
                CodeLineKind.DIFF_ADDED,
                CodeLineKind.NORMAL,
            ),
            snapshots.map { it.kind },
        )
    }
}
