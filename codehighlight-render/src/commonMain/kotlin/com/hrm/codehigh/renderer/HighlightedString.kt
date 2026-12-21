package com.hrm.codehigh.renderer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.hrm.codehigh.ast.CodeToken
import com.hrm.codehigh.ast.TokenType

internal enum class CodeLineKind {
    NORMAL,
    HIGHLIGHTED,
    DIFF_ADDED,
    DIFF_REMOVED,
    DIFF_META_HEADER,
    DIFF_META_HUNK
}

internal data class CodeLineRender(
    val text: AnnotatedString,
    val kind: CodeLineKind
)

internal fun buildLineRenders(
    sourceLines: List<String>,
    tokens: List<CodeToken>,
    colors: CodeColors,
    language: String = "",
    highlightedLines: Set<Int> = emptySet()
): List<CodeLineRender> {
    return buildCodeLineSnapshots(
        sourceLines = sourceLines,
        tokens = tokens,
        language = language,
        highlightedLines = highlightedLines,
    ).map { line ->
        CodeLineRender(
            text = buildCodeLineAnnotatedString(
                lineText = line.text,
                highlight = line.highlight,
                colors = colors,
            ),
            kind = line.kind,
        )
    }
}

/**
 * 构建带颜色 Span 的 AnnotatedString。
 * 对外公开，供尺寸测量和渲染使用。
 *
 * @param tokens Token 列表
 * @param colors 语法配色
 * @return 带颜色 Span 的 AnnotatedString
 */
fun buildHighlightedString(
    tokens: List<CodeToken>,
    colors: CodeColors
): AnnotatedString {
    return buildAnnotatedString {
        for (token in tokens) {
            val color = colors.colorFor(token.type)
            val fontWeight = when (token.type) {
                TokenType.KEYWORD -> FontWeight.Bold
                else -> FontWeight.Normal
            }
            val fontStyle = when (token.type) {
                TokenType.COMMENT -> FontStyle.Italic
                else -> FontStyle.Normal
            }
            pushStyle(
                SpanStyle(
                    color = color,
                    fontWeight = fontWeight,
                    fontStyle = fontStyle
                )
            )
            append(token.text)
            pop()
        }
    }
}

internal fun resolveLineKind(
    lineIndex: Int,
    lineText: String,
    language: String,
    highlightedLines: Set<Int>
): CodeLineKind {
    if (language.lowercase() == "diff") {
        return when {
            lineText.startsWith("@@") -> CodeLineKind.DIFF_META_HUNK
            lineText.startsWith("diff ") || lineText.startsWith("index ") || lineText.startsWith("+++") || lineText.startsWith(
                "---"
            ) -> CodeLineKind.DIFF_META_HEADER

            lineText.startsWith("+") -> CodeLineKind.DIFF_ADDED
            lineText.startsWith("-") -> CodeLineKind.DIFF_REMOVED
            else -> CodeLineKind.NORMAL
        }
    }

    return if (lineIndex + 1 in highlightedLines) CodeLineKind.HIGHLIGHTED else CodeLineKind.NORMAL
}

internal fun CodeColors.backgroundForLine(kind: CodeLineKind) = when (kind) {
    CodeLineKind.NORMAL -> Color.Transparent
    CodeLineKind.HIGHLIGHTED -> highlightedLineBackground
    CodeLineKind.DIFF_ADDED -> diffAddedLineBackground
    CodeLineKind.DIFF_REMOVED -> diffRemovedLineBackground
    CodeLineKind.DIFF_META_HEADER -> diffMetaLineBackground
    CodeLineKind.DIFF_META_HUNK -> diffHunkLineBackground
}
