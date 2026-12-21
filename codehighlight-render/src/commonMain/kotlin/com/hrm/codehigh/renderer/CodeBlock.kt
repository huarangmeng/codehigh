package com.hrm.codehigh.renderer

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hrm.codehigh.ast.CodeToken
import com.hrm.codehigh.document.CodeDocument
import com.hrm.codehigh.i18n.Strings
import com.hrm.codehigh.stream.IncrementalHighlighter
import kotlinx.coroutines.delay

/**
 * 代码块渲染组件。
 * 对外公开，支持完整的代码高亮功能。
 *
 * 这是静态展示重载；需要交互或编辑时使用接收 [CodeEditorState] 的 [CodeBlock] 重载。
 *
 * @param code 代码字符串
 * @param language 语言标识符（如 "kotlin"、"python"）
 * @param modifier Compose Modifier
 * @param isStreaming 是否处于流式输出状态，为 true 时在末尾显示光标动画
 * @param colors 语法与容器配色
 * @param typography 字体排版，与 measureCodeBlockSize 共用
 * @param layout 几何布局，与 measureCodeBlockSize 共用
 * @param showLineNumbers 是否显示行号
 * @param showCopyButton 是否显示复制按钮
 * @param maxVisibleLines 最大可见行数，超出时显示折叠按钮（null 表示不限制）
 * @param onTokenClick Token 点击回调
 */
@Composable
fun CodeBlock(
    code: String,
    language: String = "",
    title: String = "",
    modifier: Modifier = Modifier,
    colors: CodeColors = CodeDefaults.colors(),
    typography: CodeTypography = CodeDefaults.typography(),
    layout: CodeLayout = CodeDefaults.layout(),
    isStreaming: Boolean = false,
    showLineNumbers: Boolean = false,
    startLine: Int = 1,
    highlightedLines: Set<Int> = emptySet(),
    showCopyButton: Boolean = true,
    maxVisibleLines: Int? = null,
    onTokenClick: ((CodeToken) -> Unit)? = null,
) {
    val currentOnTokenClick by rememberUpdatedState(onTokenClick)
    val highlighter = remember(language) { IncrementalHighlighter() }

    var isExpanded by remember { mutableStateOf(false) }
    val lines = remember(code) { code.split("\n") }
    val totalLines = lines.size
    val isCollapsible = maxVisibleLines != null && totalLines > maxVisibleLines
    val visibleLineCount = when {
        !isCollapsible || isExpanded -> totalLines
        else -> maxVisibleLines // isCollapsible 为 true 时 maxVisibleLines 一定非空
    }

    val visibleLines = remember(lines, visibleLineCount) { lines.take(visibleLineCount) }
    val visibleCode = remember(visibleLines) { visibleLines.joinToString("\n") }
    val visibleAst = remember(visibleCode, language) { highlighter.update(visibleCode, language) }
    val snapshots = remember(visibleLines, visibleAst, language, highlightedLines) {
        buildCodeLineSnapshots(
            sourceLines = visibleLines,
            tokens = visibleAst.tokens,
            language = language,
            highlightedLines = highlightedLines,
        )
    }

    val showToolbar = title.isNotBlank() || language.isNotBlank() || showCopyButton
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val layoutDirection = LocalLayoutDirection.current
    val effectiveTextStyle = typography.resolvedText
    val dimensions = remember(visibleCode, language, title, showCopyButton, typography, layout, density, textMeasurer) {
        measureCodeBlockSize(visibleCode, language, title, showCopyButton, typography, layout, density, textMeasurer)
    }
    val lineHeightPx = dimensions.lineHeight
    val topPaddingPx = with(density) { layout.contentPadding.calculateTopPadding().toPx() }
    val bottomPaddingPx = with(density) { layout.contentPadding.calculateBottomPadding().toPx() }
    val startPaddingPx = with(density) {
        layout.contentPadding.calculateStartPadding(layoutDirection).toPx()
    }
    val endPaddingPx = with(density) {
        layout.contentPadding.calculateEndPadding(layoutDirection).toPx()
    }
    val numberWidthPx = with(density) { layout.lineNumberWidth.toPx() }
    val dividerWidthPx = with(density) { layout.lineNumberDividerWidth.toPx() }
    val lineNumberPaddingPx = with(density) { layout.lineNumberPadding.toPx() }
    val gutterWidthPx = if (showLineNumbers) numberWidthPx + dividerWidthPx else 0f
    val markerPaddingPx = with(density) { 6.dp.toPx() }
    val markerSpacingPx = with(density) { 8.dp.toPx() }
    val cursorWidthPx = with(density) { 2.dp.toPx() }
    val cursorHeightPx = with(density) { 16.dp.toPx() }

    val lineNumberStyle = remember(effectiveTextStyle, colors.lineNumber) {
        effectiveTextStyle.copy(color = colors.lineNumber, textAlign = TextAlign.End)
    }
    val diffMarkerStyle = remember(effectiveTextStyle) {
        effectiveTextStyle.copy(fontWeight = FontWeight.Bold)
    }
    val layoutCache = remember(colors, typography, density, textMeasurer, visibleLineCount) {
        CodeLineLayoutCache(
            maxLineEntries = maxOf(256, visibleLineCount),
            maxNumberEntries = maxOf(128, visibleLineCount),
        )
    }
    val metrics = remember(visibleCode, lineHeightPx, topPaddingPx, bottomPaddingPx) {
        CodeLineMetrics(
            document = CodeDocument(visibleCode),
            softWrap = false,
            wrapWidthPx = 1f,
            baseLineHeightPx = lineHeightPx,
            charWidthPx = 1f,
            topPaddingPx = topPaddingPx,
            bottomPaddingPx = bottomPaddingPx,
        )
    }

    val measuredCode = remember(
        snapshots,
        colors,
        effectiveTextStyle,
        textMeasurer,
        showLineNumbers,
        startLine,
        lineNumberStyle,
        diffMarkerStyle,
        layoutCache,
        density,
    ) {
        val measuredLines = ArrayList<StaticMeasuredLine>(snapshots.size)
        val lineNumberLayouts = ArrayList<TextLayoutResult?>(snapshots.size)
        val lineOffsets = IntArray(snapshots.size)
        var offset = 0
        var maxCodeWidth = 0f
        for (index in snapshots.indices) {
            val snapshot = snapshots[index]
            lineOffsets[index] = offset
            offset += snapshot.text.length + 1
            val lineStyle = effectiveTextStyle.copy(
                color = colors.textColorForLine(snapshot.kind),
                fontWeight = if (snapshot.kind == CodeLineKind.DIFF_META_HEADER ||
                    snapshot.kind == CodeLineKind.DIFF_META_HUNK
                ) {
                    FontWeight.SemiBold
                } else {
                    effectiveTextStyle.fontWeight
                },
            )
            val lineLayout = layoutCache.measureLine(
                lineText = snapshot.text,
                highlight = snapshot.highlight,
                colors = colors,
                baseTextStyle = lineStyle,
                textMeasurer = textMeasurer,
                softWrap = false,
                wrapWidthPx = 0f,
                styleKey = snapshot.kind,
            )
            val marker = diffMarkerForLine(snapshot.kind)
            val markerLayout = marker?.let {
                layoutCache.measureLabel(
                    label = it,
                    style = diffMarkerStyle.copy(color = colors.diffMarkerColorForLine(snapshot.kind)),
                    textMeasurer = textMeasurer,
                )
            }
            val markerOffsetPx = if (markerLayout != null) {
                markerLayout.size.width + markerPaddingPx * 2f + markerSpacingPx
            } else {
                0f
            }
            measuredLines.add(
                StaticMeasuredLine(
                    snapshot = snapshot,
                    layout = lineLayout,
                    markerLayout = markerLayout,
                    markerOffsetPx = markerOffsetPx,
                )
            )
            maxCodeWidth = maxOf(maxCodeWidth, markerOffsetPx + lineLayout.size.width.toFloat())
            lineNumberLayouts.add(
                if (showLineNumbers) {
                    layoutCache.measureLabel(
                        label = (startLine + index).toString(),
                        style = lineNumberStyle,
                        textMeasurer = textMeasurer,
                    )
                } else {
                    null
                }
            )
        }
        StaticMeasuredCode(
            lines = measuredLines,
            lineNumberLayouts = lineNumberLayouts,
            lineOffsets = lineOffsets,
            maxContentWidthPx = maxCodeWidth,
        )
    }

    val contentWidthPx = gutterWidthPx + startPaddingPx + measuredCode.maxContentWidthPx + endPaddingPx
    val contentHeightPx = metrics.totalHeightPx
    val contentWidthDp = with(density) { contentWidthPx.toDp() }
    val contentHeightDp = with(density) { contentHeightPx.toDp() }
    val codeLineHeightDp = with(density) { lineHeightPx.toDp() }
    val topPaddingDp = with(density) { topPaddingPx.toDp() }

    val cursorAlpha = if (isStreaming) {
        val transition = rememberInfiniteTransition(label = "codeBlockCursor")
        val alpha by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 500, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "codeBlockCursorAlpha",
        )
        alpha
    } else {
        0f
    }

    Column(
        modifier = modifier
            .then(if (layout.shape != androidx.compose.ui.graphics.RectangleShape) Modifier.clip(layout.shape) else Modifier)
            .background(colors.background)
            .fillMaxWidth()
    ) {
        if (showToolbar) {
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CodeBlockHeaderLabels(
                        title = title,
                        language = language,
                        colors = colors,
                        typography = typography,
                        modifier = Modifier.padding(end = layout.lineNumberPadding)
                    )
                    if (showCopyButton) {
                        CopyButton(code = code, colors = colors, textStyle = typography.resolvedAction)
                    }
                }
            }
        }

        val horizontalScrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(horizontalScrollState)
        ) {
            Box(
                modifier = Modifier
                    .width(contentWidthDp)
                    .height(contentHeightDp)
            ) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .then(
                            if (onTokenClick == null) {
                                Modifier
                            } else {
                                Modifier.pointerInput(
                                    measuredCode,
                                    visibleAst,
                                    metrics,
                                    gutterWidthPx,
                                    startPaddingPx,
                                    lineHeightPx,
                                ) {
                                    detectTapGestures { position ->
                                        val contentTop = metrics.lineTop(0)
                                        val contentBottom = contentTop + metrics.lineCount * lineHeightPx
                                        if (position.y < contentTop || position.y > contentBottom) {
                                            return@detectTapGestures
                                        }
                                        val line = metrics.lineAtY(position.y)
                                        val measuredLine = measuredCode.lines.getOrNull(line)
                                            ?: return@detectTapGestures
                                        val codeLeft = gutterWidthPx + startPaddingPx + measuredLine.markerOffsetPx
                                        val localX = position.x - codeLeft
                                        if (localX < 0f || localX > measuredLine.layout.size.width) {
                                            return@detectTapGestures
                                        }
                                        val textTop = metrics.lineTop(line) +
                                            ((lineHeightPx - measuredLine.layout.size.height) / 2f)
                                                .coerceAtLeast(0f)
                                        val localOffset = measuredLine.layout.getOffsetForPosition(
                                            Offset(localX, position.y - textTop)
                                        )
                                        val absoluteOffset = measuredCode.lineOffsets[line] + localOffset
                                        val token = visibleAst.tokens.firstOrNull { absoluteOffset in it.range }
                                            ?: return@detectTapGestures
                                        currentOnTokenClick?.invoke(token)
                                    }
                                }
                            }
                        )
                ) {
                    for (index in measuredCode.lines.indices) {
                        val line = measuredCode.lines[index]
                        val background = colors.backgroundForLine(line.snapshot.kind)
                        if (background.alpha > 0f) {
                            val top = metrics.lineTop(index)
                            drawRect(
                                color = background,
                                topLeft = Offset(gutterWidthPx, top),
                                size = Size(contentWidthPx - gutterWidthPx, lineHeightPx),
                            )
                        }
                    }

                    if (showLineNumbers) {
                        if (dividerWidthPx > 0f) {
                            drawRect(
                                color = colors.lineNumberDivider,
                                topLeft = Offset(numberWidthPx, metrics.lineTop(0)),
                                size = Size(dividerWidthPx, lineHeightPx * measuredCode.lines.size),
                            )
                        }
                        measuredCode.lineNumberLayouts.forEachIndexed { index, layout ->
                            if (layout != null) {
                                drawCodeLineNumber(
                                    layout = layout,
                                    lineTop = metrics.lineTop(index),
                                    numberWidthPx = numberWidthPx,
                                    lineNumberPaddingPx = lineNumberPaddingPx,
                                    baseLineHeightPx = lineHeightPx,
                                )
                            }
                        }
                    }

                    val codeAreaLeft = gutterWidthPx + startPaddingPx
                    for (index in measuredCode.lines.indices) {
                        val line = measuredCode.lines[index]
                        val top = metrics.lineTop(index)
                        val marker = line.markerLayout
                        if (marker != null) {
                            val markerTop = top + ((lineHeightPx - marker.size.height) / 2f)
                                .coerceAtLeast(0f)
                            val markerBackground = colors.diffMarkerBackgroundForLine(line.snapshot.kind)
                            if (markerBackground.alpha > 0f) {
                                drawRect(
                                    color = markerBackground,
                                    topLeft = Offset(codeAreaLeft, markerTop),
                                    size = Size(
                                        marker.size.width + markerPaddingPx * 2f,
                                        marker.size.height.toFloat(),
                                    ),
                                )
                            }
                            drawText(
                                textLayoutResult = marker,
                                topLeft = Offset(codeAreaLeft + markerPaddingPx, markerTop),
                            )
                        }
                        val textTop = top + ((lineHeightPx - line.layout.size.height) / 2f)
                            .coerceAtLeast(0f)
                        drawText(
                            textLayoutResult = line.layout,
                            topLeft = Offset(codeAreaLeft + line.markerOffsetPx, textTop),
                        )
                    }

                    if (isStreaming && cursorAlpha > 0f && measuredCode.lines.isNotEmpty()) {
                        val lastIndex = measuredCode.lines.lastIndex
                        val line = measuredCode.lines[lastIndex]
                        val cursorRect = line.layout.getCursorRect(line.snapshot.text.length)
                        val codeLeft = codeAreaLeft + line.markerOffsetPx
                        val top = metrics.lineTop(lastIndex) +
                            (lineHeightPx - cursorHeightPx).coerceAtLeast(0f)
                        drawRect(
                            color = colors.text.copy(alpha = cursorAlpha),
                            topLeft = Offset(codeLeft + cursorRect.left, top),
                            size = Size(cursorWidthPx, cursorHeightPx),
                        )
                    }
                }

                Column(modifier = Modifier.matchParentSize()) {
                    Spacer(modifier = Modifier.height(topPaddingDp))
                    visibleLines.forEach { line ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(codeLineHeightDp)
                                .clearAndSetSemantics { text = AnnotatedString(line) }
                        )
                    }
                }
            }
        }

        // 折叠/展开按钮
        if (isCollapsible) {
            DisableSelection {
                BasicText(
                    text = if (isExpanded) Strings.collapse() else Strings.expand(totalLines - visibleLineCount),
                    style = typography.resolvedCollapse.copy(color = colors.function),
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable { isExpanded = !isExpanded }
                )
            }
        }
    }
}

private data class StaticMeasuredLine(
    val snapshot: CodeLineSnapshot,
    val layout: TextLayoutResult,
    val markerLayout: TextLayoutResult?,
    val markerOffsetPx: Float,
)

private data class StaticMeasuredCode(
    val lines: List<StaticMeasuredLine>,
    val lineNumberLayouts: List<TextLayoutResult?>,
    val lineOffsets: IntArray,
    val maxContentWidthPx: Float,
)

private fun diffMarkerForLine(kind: CodeLineKind): String? = when (kind) {
    CodeLineKind.DIFF_ADDED -> "+"
    CodeLineKind.DIFF_REMOVED -> "-"
    CodeLineKind.DIFF_META_HEADER -> "⋯"
    CodeLineKind.DIFF_META_HUNK -> "@"
    else -> null
}

private fun CodeColors.diffMarkerBackgroundForLine(kind: CodeLineKind) = when (kind) {
    CodeLineKind.DIFF_ADDED -> diffAddedMarkerBackground
    CodeLineKind.DIFF_REMOVED -> diffRemovedMarkerBackground
    CodeLineKind.DIFF_META_HEADER -> diffMetaMarkerBackground
    CodeLineKind.DIFF_META_HUNK -> diffHunkMarkerBackground
    else -> Color.Transparent
}

private fun CodeColors.diffMarkerColorForLine(kind: CodeLineKind) = when (kind) {
    CodeLineKind.DIFF_ADDED -> diffAddedMarker
    CodeLineKind.DIFF_REMOVED -> diffRemovedMarker
    CodeLineKind.DIFF_META_HEADER -> diffMetaMarker
    CodeLineKind.DIFF_META_HUNK -> diffHunkMarker
    else -> text
}

private fun CodeColors.textColorForLine(kind: CodeLineKind) = when (kind) {
    CodeLineKind.DIFF_META_HEADER -> diffMetaText
    CodeLineKind.DIFF_META_HUNK -> diffHunkText
    else -> text
}

/**
 * 复制按钮组件。
 * 标记为 internal，仅供 CodeBlock 内部使用。
 */
@Composable
internal fun CopyButton(
    code: String,
    colors: CodeColors,
    textStyle: TextStyle,
) {
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
        }
    }

    DisableSelection {
        BasicText(
            text = if (copied) "✓ ${Strings.copied()}" else Strings.copy(),
            style = textStyle.copy(color = colors.action),
            modifier = Modifier
                .padding(4.dp)
                .clickable {
                    @Suppress("DEPRECATION")
                    clipboardManager.setText(AnnotatedString(code))
                    copied = true
                }
        )
    }
}
