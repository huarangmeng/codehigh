package com.hrm.codehigh.renderer

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.hrm.codehigh.document.TextChange
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CodeEditorDesktopTest {

    @Test
    fun should_renderHighlightedLines_when_editorDisplayed() = runSkikoComposeUiTest(
        size = Size(512f, 256f),
    ) {
        val state = CodeEditorState(
            initialCode = "fun main() {\n    val value = 42\n}",
            language = "kotlin",
        )
        val editorColors = CodeEditorColors.from(CodeDefaults.lightColors())
        setContent {
            CodeEditor(
                state = state,
                modifier = Modifier.fillMaxSize().testTag("editor"),
                colors = editorColors,
            )
        }
        waitForIdle()
        onNodeWithTag("editor").assertIsDisplayed()
        val pixels = onNodeWithTag("editor").captureToImage().toPixelMap()
        val keyword = editorColors.syntax.keyword
        var keywordPixels = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val pixel = pixels[x, y]
                if (abs(pixel.red - keyword.red) < 0.1f &&
                    abs(pixel.green - keyword.green) < 0.1f &&
                    abs(pixel.blue - keyword.blue) < 0.1f
                ) {
                    keywordPixels++
                }
            }
        }
        assertTrue(keywordPixels > 2, "Expected rendered keyword pixels, got $keywordPixels")
    }

    @Test
    fun should_renderWrappedLines_when_softWrapEnabled() = runSkikoComposeUiTest(
        size = Size(260f, 200f),
    ) {
        val state = CodeEditorState(
            initialCode = "fun main() { val message = \"" + "wrapped ".repeat(12) + "\" }",
            language = "kotlin",
            initialConfig = CodeEditorConfig(softWrap = true, showLineNumbers = true),
        )
        val editorColors = CodeEditorColors.from(CodeDefaults.lightColors())
        setContent {
            CodeEditor(
                state = state,
                modifier = Modifier.fillMaxSize().testTag("editor"),
                colors = editorColors,
            )
        }
        waitForIdle()
        onNodeWithTag("editor").assertIsDisplayed()
        val pixels = onNodeWithTag("editor").captureToImage().toPixelMap()
        val keyword = editorColors.syntax.keyword
        var keywordPixels = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val pixel = pixels[x, y]
                if (abs(pixel.red - keyword.red) < 0.1f &&
                    abs(pixel.green - keyword.green) < 0.1f &&
                    abs(pixel.blue - keyword.blue) < 0.1f
                ) {
                    keywordPixels++
                }
            }
        }
        assertTrue(keywordPixels > 2, "Expected rendered wrapped keyword pixels, got $keywordPixels")
    }

    @Test
    fun should_renderSearchAndDecorationHighlights_when_configured() = runSkikoComposeUiTest(
        size = Size(512f, 256f),
    ) {
        val state = CodeEditorState(
            initialCode = "val first = 1\nval second = 2\nval third = 3",
            language = "kotlin",
        )
        state.setSearch("second")
        state.setDecorations(
            listOf(CodeDecoration(androidx.compose.ui.text.TextRange(0, 3), CodeDecorationKind.DIAGNOSTIC_ERROR))
        )
        setContent {
            CodeEditor(
                state = state,
                modifier = Modifier.fillMaxSize().testTag("editor"),
            )
        }
        waitForIdle()
        onNodeWithTag("editor").assertIsDisplayed()
        onNodeWithTag("editor").captureToImage()

        state.selectSearchMatch(0)
        waitForIdle()
        val start = state.text.indexOf("second")
        assertEquals(androidx.compose.ui.text.TextRange(start, start + 6), state.selection)
    }

    @Test
    fun should_insertTextAndHandleEditorKeys_when_inputProxyFocused() = runSkikoComposeUiTest(
        size = Size(512f, 256f),
    ) {
        val state = CodeEditorState(
            initialCode = "",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.EDITABLE),
        )
        setContent {
            CodeEditor(
                state = state,
                modifier = Modifier.fillMaxSize(),
            )
        }
        waitForIdle()

        val input = onNode(hasSetTextAction())
        input.performTextInput("fun main() {")
        waitUntil(timeoutMillis = 5_000) { state.text == "fun main() {" }

        input.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { state.lineCount == 2 }
        assertEquals("fun main() {\n    ", state.text)

        input.performKeyInput { pressKey(Key.Tab) }
        waitUntil(timeoutMillis = 5_000) { state.text.endsWith("        ") }
        assertEquals("fun main() {\n        ", state.text)

        input.performKeyInput {
            withKeyDown(Key.MetaLeft) { pressKey(Key.Z) }
        }
        waitUntil(timeoutMillis = 5_000) { state.text == "fun main() {\n    " }

        input.performKeyInput { pressKey(Key.Backspace) }
        waitUntil(timeoutMillis = 5_000) { state.text == "fun main() {\n   " }
    }

    @Test
    fun should_emitStructuredChangeEvents_when_editorAndStateEdit() = runSkikoComposeUiTest(
        size = Size(512f, 256f),
    ) {
        val state = CodeEditorState(
            initialCode = "",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.EDITABLE),
        )
        val events = mutableListOf<CodeEditorChange>()
        setContent {
            CodeEditor(
                state = state,
                modifier = Modifier.fillMaxSize(),
                onChange = { events += it },
            )
        }
        waitForIdle()

        state.applyChange(TextChange(0, 0, "val x = 1"))
        assertEquals(1, events.size)
        assertEquals(TextChange(0, 0, "val x = 1"), events.single().change)
        assertEquals("val x = 1", events.single().document.text)

        val input = onNode(hasSetTextAction())
        input.performTextInput("2")
        waitUntil(timeoutMillis = 5_000) { state.text == "val x = 12" }
        waitForIdle()
        assertEquals(2, events.size)
        assertEquals(TextChange(9, 0, "2"), events.last().change)
        assertEquals(TextRange(10), events.last().selection)
    }

    @Test
    fun should_enableEditing_whenModeChangesFromDisplayToEditable() = runSkikoComposeUiTest(
        size = Size(512f, 256f),
    ) {
        val state = CodeEditorState(
            initialCode = "abc",
            language = "kotlin",
            initialConfig = CodeEditorConfig(mode = CodeEditorMode.DISPLAY),
        )
        setContent {
            CodeEditor(
                state = state,
                modifier = Modifier.fillMaxSize(),
            )
        }
        waitForIdle()

        state.config = state.config.copy(mode = CodeEditorMode.EDITABLE)
        waitForIdle()

        val input = onNode(hasSetTextAction())
        input.performTextInput("x")
        waitUntil(timeoutMillis = 5_000) { state.text == "xabc" }
        assertEquals("xabc", state.text)
    }
}
