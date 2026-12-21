package com.hrm.codehigh.renderer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.hrm.codehigh.ast.TokenType
import com.hrm.codehigh.stream.LineHighlight
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive [CodeBlock] overload backed by [CodeEditorState].
 *
 * This overload renders only lines intersecting the viewport and supports display, read-only and
 * editable modes, line numbers, soft wrap, selection and a transparent input proxy for IME and
 * clipboard integration. The host must provide a bounded size (for example via
 * `Modifier.height(...)` or `Modifier.fillMaxSize()`).
 *
 * Use the `CodeBlock(code = ...)` overload for static, non-interactive code display.
 *
 * ```kotlin
 * val state = rememberCodeEditorState(
 *     initialCode = "fun main() {}",
 *     language = "kotlin",
 *     config = CodeEditorConfig(mode = CodeEditorMode.EDITABLE),
 * )
 * CodeBlock(
 *     state = state,
 *     modifier = Modifier.fillMaxWidth().height(240.dp),
 * )
 * ```
 *
 * @param state editor state and edit commands.
 * @param modifier size and layout modifier; the editor needs a bounded width and height.
 * @param colors editor overlay and syntax colors.
 * @param typography typography shared with the static [CodeBlock] overload.
 * @param layout geometry shared with the static [CodeBlock] overload.
 * @param autoFocus requests input focus when the editor enters composition.
 * @param onCodeChange called after the source text changes.
 * @param onSelectionChange called after the selection changes.
 * @param onChange called synchronously with structured details for every committed text change,
 *   including [CodeEditorState.applyChange], undo, redo and [CodeEditorState.setText].
 */
@Composable
fun CodeBlock(
    state: CodeEditorState,
    modifier: Modifier = Modifier,
    colors: CodeEditorColors = CodeDefaults.editorColors(),
    typography: CodeTypography = CodeDefaults.typography(),
    layout: CodeLayout = CodeDefaults.layout(),
    autoFocus: Boolean = false,
    onCodeChange: ((String) -> Unit)? = null,
    onSelectionChange: ((TextRange) -> Unit)? = null,
    onChange: ((CodeEditorChange) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)
    val proxyState = rememberTextFieldState()
    val focusRequester = remember { FocusRequester() }
    var isFocused by remember { mutableStateOf(false) }
    val verticalScrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var previousMode by remember { mutableStateOf(state.config.mode) }
    val currentOnCodeChange by rememberUpdatedState(onCodeChange)
    val currentOnSelectionChange by rememberUpdatedState(onSelectionChange)
    val currentOnChange by rememberUpdatedState(onChange)

    val baseTextStyle = remember(typography, colors.syntax) {
        typography.resolvedText.copy(color = colors.syntax.text)
    }
    val baseLineHeightPx = remember(baseTextStyle, textMeasurer) {
        val normal = textMeasurer.measure(
            text = "Mg",
            style = baseTextStyle,
            softWrap = false,
            skipCache = true,
        ).size.height
        val bold = textMeasurer.measure(
            text = "Mg",
            style = baseTextStyle.copy(fontWeight = FontWeight.Bold),
            softWrap = false,
            skipCache = true,
        ).size.height
        maxOf(normal, bold, 1).toFloat()
    }
    val charWidthPx = remember(baseTextStyle, textMeasurer) {
        val width = textMeasurer.measure(
            text = "0000000000",
            style = baseTextStyle,
            softWrap = false,
            skipCache = true,
        ).size.width
        if (width > 0) width / 10f else 8f
    }

    // Transparent proxy: receives committed text from IME/soft keyboard and forwards it to the
    // editor state. The proxy itself never holds the full document.
    LaunchedEffect(state, proxyState) {
        snapshotFlow { proxyState.text.toString() to proxyState.composition }
            .collect { (pending, composition) ->
                if (composition == null && pending.isNotEmpty()) {
                    state.insertTypedText(pending)
                    proxyState.edit {
                        if (length > 0) replace(0, length, "")
                    }
                }
            }
    }

    DisposableEffect(state) {
        val listener: (CodeEditorChange) -> Unit = { event ->
            currentOnChange?.invoke(event)
        }
        state.addChangeListener(listener)
        onDispose {
            state.removeChangeListener(listener)
        }
    }

    LaunchedEffect(state) {
        var lastText = state.text
        snapshotFlow { state.text }.collect { newText ->
            if (newText != lastText) {
                lastText = newText
                currentOnCodeChange?.invoke(newText)
            }
        }
    }

    LaunchedEffect(state) {
        var lastSelection = state.selection
        snapshotFlow { state.selection }.collect { newSelection ->
            if (newSelection != lastSelection) {
                lastSelection = newSelection
                currentOnSelectionChange?.invoke(newSelection)
            }
        }
    }

    LaunchedEffect(state.config.mode, autoFocus) {
        val mode = state.config.mode
        when {
            mode == CodeEditorMode.DISPLAY -> focusManager.clearFocus()
            previousMode == CodeEditorMode.DISPLAY || autoFocus -> focusRequester.requestFocus()
        }
        previousMode = mode
    }

    val copyToClipboard: (String) -> Unit = { text ->
        @Suppress("DEPRECATION")
        clipboardManager.setText(AnnotatedString(text))
    }
    val readClipboard: () -> String? = {
        @Suppress("DEPRECATION")
        clipboardManager.getText()?.text
    }

    BoxWithConstraints(
        modifier = modifier
            .clip(layout.shape)
            .background(colors.syntax.background)
            .onPreviewKeyEvent { event ->
                if (state.config.mode == CodeEditorMode.DISPLAY) {
                    false
                } else {
                    handleEditorKeyEvent(
                        event = event,
                        state = state,
                        proxyState = proxyState,
                        copyToClipboard = copyToClipboard,
                        readClipboard = readClipboard,
                    )
                }
            },
    ) {
        val config = state.config
        val viewportWidthPx = with(density) { maxWidth.toPx() }.takeIf { it.isFinite() && it > 0f } ?: 800f
        val rawViewportHeightPx = with(density) { maxHeight.toPx() }.takeIf { it.isFinite() && it > 0f }
        val viewportHeightPx = rawViewportHeightPx ?: (baseLineHeightPx * 20f)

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
        val gutterWidthPx = if (config.showLineNumbers) numberWidthPx + dividerWidthPx else 0f
        val codeViewportWidthPx = (viewportWidthPx - gutterWidthPx).coerceAtLeast(1f)
        val wrapWidthPx = (codeViewportWidthPx - startPaddingPx - endPaddingPx).coerceAtLeast(1f)

        val metrics = remember(
            state.document,
            config.softWrap,
            wrapWidthPx,
            baseLineHeightPx,
            charWidthPx,
            topPaddingPx,
            bottomPaddingPx,
        ) {
            EditorLayoutMetrics(
                document = state.document,
                softWrap = config.softWrap,
                wrapWidthPx = wrapWidthPx,
                baseLineHeightPx = baseLineHeightPx,
                charWidthPx = charWidthPx,
                topPaddingPx = topPaddingPx,
                bottomPaddingPx = bottomPaddingPx,
            )
        }

        val visibleRange by remember(metrics, viewportHeightPx) {
            derivedStateOf {
                metrics.visibleLineRange(
                    scrollY = verticalScrollState.value.toFloat(),
                    viewportHeightPx = viewportHeightPx,
                    overscan = 2,
                )
            }
        }

        val lineNumberStyle = remember(baseTextStyle, colors.lineNumber) {
            baseTextStyle.copy(color = colors.lineNumber, textAlign = TextAlign.End)
        }
        val lineLayoutCache = remember(
            colors.syntax,
            baseTextStyle,
            config.softWrap,
            wrapWidthPx,
            lineNumberStyle,
            textMeasurer,
        ) {
            EditorLineLayoutCache()
        }

        val visibleData = remember(
            metrics,
            visibleRange,
            state.snapshot,
            colors.syntax,
            baseTextStyle,
            config.softWrap,
            config.showLineNumbers,
            config.startLine,
            wrapWidthPx,
            lineNumberStyle,
            textMeasurer,
            lineLayoutCache,
        ) {
            measureVisibleLines(
                range = visibleRange,
                document = state.document,
                snapshotLines = state.snapshot.lines,
                metrics = metrics,
                colors = colors.syntax,
                baseTextStyle = baseTextStyle,
                textMeasurer = textMeasurer,
                softWrap = config.softWrap,
                wrapWidthPx = wrapWidthPx,
                showLineNumbers = config.showLineNumbers,
                startLine = config.startLine,
                lineNumberStyle = lineNumberStyle,
                layoutCache = lineLayoutCache,
            )
        }

        val contentHeightPx = max(metrics.totalHeightPx, viewportHeightPx)
        val contentHeightDp = with(density) { contentHeightPx.toDp() }
        val codeContentWidthPx = if (config.softWrap) {
            codeViewportWidthPx
        } else {
            max(
                codeViewportWidthPx,
                startPaddingPx + metrics.maxLineLengthChars * charWidthPx + endPaddingPx + charWidthPx,
            )
        }
        val codeContentWidthDp = with(density) { codeContentWidthPx.toDp() }
        val gutterWidthDp = with(density) { gutterWidthPx.toDp() }
        val cursorWidthPx = with(density) { 2.dp.toPx() }
        val underlineWidthPx = with(density) { 1.5.dp.toPx() }

        LaunchedEffect(state.cursorOffset, metrics, viewportHeightPx, config.mode) {
            if (config.mode == CodeEditorMode.DISPLAY) return@LaunchedEffect
            val cursorLine = state.document.offsetToLineColumn(
                state.cursorOffset.coerceIn(0, state.text.length)
            ).line
            val lineTop = metrics.lineTop(cursorLine)
            val lineBottom = lineTop + metrics.lineHeight(cursorLine)
            val scroll = verticalScrollState.value.toFloat()
            val viewportBottom = scroll + viewportHeightPx
            when {
                lineTop < scroll -> verticalScrollState.scrollTo(lineTop.roundToInt().coerceAtLeast(0))
                lineBottom > viewportBottom -> {
                    verticalScrollState.scrollTo(
                        (lineBottom - viewportHeightPx).roundToInt().coerceAtLeast(0)
                    )
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            BasicTextField(
                state = proxyState,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(1.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState -> isFocused = focusState.isFocused },
                enabled = config.mode != CodeEditorMode.DISPLAY,
                readOnly = config.mode != CodeEditorMode.EDITABLE,
                textStyle = TextStyle(color = Color.Transparent),
                cursorBrush = SolidColor(Color.Transparent),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScrollState),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(contentHeightDp),
                ) {
                    if (config.showLineNumbers) {
                        Canvas(
                            modifier = Modifier
                                .width(gutterWidthDp)
                                .height(contentHeightDp),
                        ) {
                            val dividerLeft = numberWidthPx
                            if (dividerWidthPx > 0f) {
                                drawRect(
                                    color = colors.lineNumberDivider,
                                    topLeft = Offset(dividerLeft, 0f),
                                    size = Size(dividerWidthPx, size.height),
                                )
                            }
                            for ((line, numberLayout) in visibleData.lineNumberLayouts) {
                                val lineTop = metrics.lineTop(line)
                                val textX = (numberWidthPx - lineNumberPaddingPx - numberLayout.size.width)
                                    .coerceAtLeast(0f)
                                val firstRowHeight = max(metrics.baseLineHeightPx, numberLayout.size.height.toFloat())
                                val textY = lineTop + ((firstRowHeight - numberLayout.size.height) / 2f)
                                    .coerceAtLeast(0f)
                                drawText(numberLayout, topLeft = Offset(textX, textY))
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(
                                if (!config.softWrap) {
                                    Modifier.horizontalScroll(horizontalScrollState)
                                } else {
                                    Modifier
                                }
                            ),
                    ) {
                        Canvas(
                            modifier = Modifier
                                .width(codeContentWidthDp)
                                .height(contentHeightDp)
                                .pointerInput(
                                    metrics,
                                    visibleData,
                                    config.softWrap,
                                    config.mode,
                                    baseTextStyle,
                                ) {
                                    if (config.mode == CodeEditorMode.DISPLAY) return@pointerInput
                                    fun offsetAt(position: Offset): Int {
                                        val line = metrics.lineAtY(position.y)
                                        val document = state.document
                                        val lineStart = document.lineStart(line)
                                        val lineLength = document.lineLength(line)
                                        val layoutResult = visibleData.layouts[line]
                                        val localOffset = if (layoutResult != null) {
                                            layoutResult.getOffsetForPosition(
                                                Offset(
                                                    x = (position.x - startPaddingPx).coerceAtLeast(0f),
                                                    y = position.y - metrics.lineTop(line),
                                                )
                                            )
                                        } else {
                                            ((position.x - startPaddingPx) / charWidthPx)
                                                .roundToInt()
                                                .coerceIn(0, lineLength)
                                        }
                                        return lineStart + localOffset.coerceIn(0, lineLength)
                                    }
                                    detectTapGestures(
                                        onTap = { position ->
                                            focusRequester.requestFocus()
                                            state.moveCaretTo(offsetAt(position))
                                        },
                                        onDoubleTap = { position ->
                                            focusRequester.requestFocus()
                                            state.selectWordAt(offsetAt(position))
                                        },
                                    )
                                },
                        ) {
                            val document = state.document
                            val selection = state.selection
                            val cursorLine = document.offsetToLineColumn(
                                state.cursorOffset.coerceIn(0, state.text.length)
                            ).line

                            if (config.highlightedLines.isNotEmpty()) {
                                for (line in visibleData.layouts.keys) {
                                    if ((line + 1) in config.highlightedLines) {
                                        val top = metrics.lineTop(line)
                                        drawRect(
                                            color = colors.highlightedLineBackground,
                                            topLeft = Offset(0f, top),
                                            size = Size(size.width, metrics.lineHeight(line)),
                                        )
                                    }
                                }
                            }

                            if (config.mode != CodeEditorMode.DISPLAY &&
                                isFocused &&
                                colors.activeLineBackground.alpha > 0f
                            ) {
                                val top = metrics.lineTop(cursorLine)
                                drawRect(
                                    color = colors.activeLineBackground,
                                    topLeft = Offset(0f, top),
                                    size = Size(size.width, metrics.lineHeight(cursorLine)),
                                )
                            }

                            val searchMatches = state.searchMatches
                            val activeSearchMatch = state.activeSearchMatch
                            val decorations = state.decorations
                            for ((line, layoutResult) in visibleData.layouts) {
                                val lineStart = document.lineStart(line)
                                val lineLength = document.lineLength(line)
                                val lineEnd = lineStart + lineLength
                                val top = metrics.lineTop(line)
                                for (match in searchMatchesOnLine(searchMatches, lineStart, lineEnd)) {
                                    val localStart = (maxOf(match.min, lineStart) - lineStart)
                                        .coerceIn(0, lineLength)
                                    val localEnd = (minOf(match.max, lineEnd) - lineStart)
                                        .coerceIn(0, lineLength)
                                    if (localStart < localEnd) {
                                        drawRangeHighlight(
                                            layoutResult = layoutResult,
                                            localStart = localStart,
                                            localEnd = localEnd,
                                            top = top,
                                            leftPadding = startPaddingPx,
                                            color = if (match == activeSearchMatch) {
                                                colors.activeSearchMatchBackground
                                            } else {
                                                colors.searchMatchBackground
                                            },
                                        )
                                    }
                                }
                                for (decoration in decorationsOnLine(decorations, lineStart, lineEnd)) {
                                    val background = when (decoration.kind) {
                                        CodeDecorationKind.SEARCH_MATCH -> colors.searchMatchBackground
                                        CodeDecorationKind.ACTIVE_SEARCH_MATCH -> colors.activeSearchMatchBackground
                                        else -> null
                                    } ?: continue
                                    val localStart = (maxOf(decoration.range.min, lineStart) - lineStart)
                                        .coerceIn(0, lineLength)
                                    val localEnd = (minOf(decoration.range.max, lineEnd) - lineStart)
                                        .coerceIn(0, lineLength)
                                    if (localStart < localEnd) {
                                        drawRangeHighlight(
                                            layoutResult = layoutResult,
                                            localStart = localStart,
                                            localEnd = localEnd,
                                            top = top,
                                            leftPadding = startPaddingPx,
                                            color = background,
                                        )
                                    }
                                }
                            }

                            if (config.mode != CodeEditorMode.DISPLAY && !selection.collapsed) {
                                for ((line, layoutResult) in visibleData.layouts) {
                                    val lineStart = document.lineStart(line)
                                    val lineLength = document.lineLength(line)
                                    val lineEnd = lineStart + lineLength
                                    if (selection.max < lineStart || selection.min > lineEnd) continue
                                    val localStart = (maxOf(selection.min, lineStart) - lineStart)
                                        .coerceIn(0, lineLength)
                                    val localEnd = (minOf(selection.max, lineEnd) - lineStart)
                                        .coerceIn(0, lineLength)
                                    val top = metrics.lineTop(line)
                                    if (localStart < localEnd) {
                                        val path = layoutResult.getPathForRange(localStart, localEnd)
                                        translate(left = startPaddingPx, top = top) {
                                            drawPath(path, color = colors.selectionBackground)
                                        }
                                    }
                                    val newlineSelected = selection.min <= lineEnd && selection.max > lineEnd
                                    if (newlineSelected) {
                                        val endRect = layoutResult.getCursorRect(lineLength)
                                        val height = if (endRect.height > 0f) endRect.height else metrics.lineHeight(line)
                                        drawRect(
                                            color = colors.selectionBackground,
                                            topLeft = Offset(startPaddingPx + endRect.left, top + endRect.top),
                                            size = Size(charWidthPx * 0.5f, height),
                                        )
                                    }
                                }
                            }

                            for ((line, layoutResult) in visibleData.layouts) {
                                drawText(
                                    textLayoutResult = layoutResult,
                                    topLeft = Offset(startPaddingPx, metrics.lineTop(line)),
                                )
                            }

                            for ((line, layoutResult) in visibleData.layouts) {
                                val lineStart = document.lineStart(line)
                                val lineEnd = lineStart + document.lineLength(line)
                                val top = metrics.lineTop(line)
                                for (decoration in decorationsOnLine(decorations, lineStart, lineEnd)) {
                                    val color = when (decoration.kind) {
                                        CodeDecorationKind.DIAGNOSTIC_ERROR -> colors.diagnosticError
                                        CodeDecorationKind.DIAGNOSTIC_WARNING -> colors.diagnosticWarning
                                        CodeDecorationKind.MARKER -> colors.marker
                                        else -> null
                                    } ?: continue
                                    val localStart = (maxOf(decoration.range.min, lineStart) - lineStart)
                                        .coerceIn(0, document.lineLength(line))
                                    val localEnd = (minOf(decoration.range.max, lineEnd) - lineStart)
                                        .coerceIn(0, document.lineLength(line))
                                    drawRangeUnderline(
                                        layoutResult = layoutResult,
                                        localStart = localStart,
                                        localEnd = localEnd,
                                        top = top,
                                        leftPadding = startPaddingPx,
                                        color = color,
                                        strokeWidth = underlineWidthPx,
                                    )
                                }
                            }

                            if (config.mode != CodeEditorMode.DISPLAY && isFocused) {
                                val cursor = state.cursorOffset.coerceIn(0, state.text.length)
                                val line = document.offsetToLineColumn(cursor).line
                                val layoutResult = visibleData.layouts[line]
                                if (layoutResult != null) {
                                    val lineStart = document.lineStart(line)
                                    val localOffset = (cursor - lineStart)
                                        .coerceIn(0, document.lineLength(line))
                                    val cursorRect = layoutResult.getCursorRect(localOffset)
                                    val top = metrics.lineTop(line)
                                    val caretHeight = if (cursorRect.height > 0f) {
                                        cursorRect.height
                                    } else {
                                        metrics.lineHeight(line)
                                    }
                                    drawRect(
                                        color = colors.cursor,
                                        topLeft = Offset(startPaddingPx + cursorRect.left, top + cursorRect.top),
                                        size = Size(cursorWidthPx, caretHeight),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class VisibleEditorLines(
    val layouts: Map<Int, TextLayoutResult>,
    val lineNumberLayouts: Map<Int, TextLayoutResult>,
)

private fun measureVisibleLines(
    range: IntRange,
    document: com.hrm.codehigh.document.CodeDocument,
    snapshotLines: List<LineHighlight>,
    metrics: EditorLayoutMetrics,
    colors: CodeColors,
    baseTextStyle: TextStyle,
    textMeasurer: TextMeasurer,
    softWrap: Boolean,
    wrapWidthPx: Float,
    showLineNumbers: Boolean,
    startLine: Int,
    lineNumberStyle: TextStyle,
    layoutCache: EditorLineLayoutCache,
): VisibleEditorLines {
    val layouts = LinkedHashMap<Int, TextLayoutResult>()
    val lineNumbers = LinkedHashMap<Int, TextLayoutResult>()
    val heightUpdates = ArrayList<Pair<Int, Float>>(range.count())
    val constraints = if (softWrap) {
        Constraints(maxWidth = wrapWidthPx.roundToInt().coerceAtLeast(1))
    } else {
        Constraints()
    }
    for (line in range) {
        val lineText = document.lineText(line)
        val highlight = snapshotLines.getOrNull(line)
        val layout = layoutCache.getLine(lineText, highlight) ?: run {
            val annotated = buildEditorLineAnnotatedString(
                lineText = lineText,
                highlight = highlight,
                colors = colors,
            )
            val measured = textMeasurer.measure(
                text = annotated,
                style = baseTextStyle,
                softWrap = softWrap,
                constraints = constraints,
                skipCache = false,
            )
            layoutCache.putLine(lineText, highlight, measured)
            measured
        }
        layouts[line] = layout
        heightUpdates.add(line to max(layout.size.height.toFloat(), metrics.baseLineHeightPx))
        if (showLineNumbers) {
            val label = (startLine + line).toString()
            lineNumbers[line] = layoutCache.getLineNumber(label) ?: run {
                val measured = textMeasurer.measure(
                    text = label,
                    style = lineNumberStyle,
                    softWrap = false,
                    skipCache = false,
                )
                layoutCache.putLineNumber(label, measured)
                measured
            }
        }
    }
    metrics.updateLineHeights(heightUpdates)
    return VisibleEditorLines(layouts = layouts, lineNumberLayouts = lineNumbers)
}

private fun buildEditorLineAnnotatedString(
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

private fun searchMatchesOnLine(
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

private fun decorationsOnLine(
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

private fun DrawScope.drawRangeHighlight(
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

private fun DrawScope.drawRangeUnderline(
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
        val visualEnd = min(safeEnd, layoutResult.getLineEnd(line))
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

private fun handleEditorKeyEvent(
    event: KeyEvent,
    state: CodeEditorState,
    proxyState: TextFieldState,
    copyToClipboard: (String) -> Unit,
    readClipboard: () -> String?,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (proxyState.composition != null) return false

    val shortcut = event.isCtrlPressed || event.isMetaPressed
    if (shortcut) {
        return when (event.key) {
            Key.Z -> {
                if (event.isShiftPressed) state.redo() else state.undo()
                true
            }
            Key.Y -> {
                state.redo()
                true
            }
            Key.A -> {
                state.selectAll()
                true
            }
            Key.C -> {
                val selected = state.selectedText
                if (selected.isNotEmpty()) copyToClipboard(selected)
                true
            }
            Key.X -> {
                val selected = state.selectedText
                if (selected.isNotEmpty()) {
                    copyToClipboard(selected)
                    state.deleteBackward()
                }
                true
            }
            Key.V -> {
                readClipboard()?.let { state.insertText(it) }
                true
            }
            else -> false
        }
    }

    val extend = event.isShiftPressed
    return when (event.key) {
        Key.DirectionLeft -> {
            state.moveCaretBy(-1, extend)
            true
        }
        Key.DirectionRight -> {
            state.moveCaretBy(1, extend)
            true
        }
        Key.DirectionUp -> {
            state.moveCaretVertically(-1, extend)
            true
        }
        Key.DirectionDown -> {
            state.moveCaretVertically(1, extend)
            true
        }
        Key.MoveHome -> {
            state.moveCaretToLineStartSmart(extend)
            true
        }
        Key.MoveEnd -> {
            state.moveCaretToLineEnd(extend)
            true
        }
        Key.Backspace -> {
            state.deleteBackward()
            true
        }
        Key.Delete -> {
            state.deleteForward()
            true
        }
        Key.Enter, Key.NumPadEnter -> {
            state.newLine()
            true
        }
        Key.Tab -> {
            if (event.isShiftPressed) state.outdent() else state.indent()
            true
        }
        else -> false
    }
}
