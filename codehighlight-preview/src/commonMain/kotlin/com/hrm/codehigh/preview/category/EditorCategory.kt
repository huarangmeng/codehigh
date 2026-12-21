package com.hrm.codehigh.preview.category

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hrm.codehigh.document.TextChange
import com.hrm.codehigh.preview.data.SampleCode
import com.hrm.codehigh.renderer.CodeEditor
import com.hrm.codehigh.renderer.CodeEditorChange
import com.hrm.codehigh.renderer.CodeEditorMode
import com.hrm.codehigh.renderer.rememberCodeEditorState

/**
 * 编辑器分类：演示 Phase 1 骨架的可视化视口渲染、软换行、行号与基础编辑命令。
 */
@Composable
internal fun EditorCategory() {
    val state = rememberCodeEditorState(
        initialCode = SampleCode.KOTLIN,
        language = "kotlin",
    )
    var searchQuery by remember { mutableStateOf("") }
    var lastChange by remember { mutableStateOf<CodeEditorChange?>(null) }
    var changeCount by remember { mutableStateOf(0) }
    val cursor = state.document.offsetToLineColumn(state.cursorOffset.coerceIn(0, state.text.length))

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("代码编辑器（默认纯展示）", style = MaterialTheme.typography.titleLarge)
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Switch(
                            checked = state.config.showLineNumbers,
                            onCheckedChange = { state.config = state.config.copy(showLineNumbers = it) },
                        )
                        Text("显示行号")
                        Spacer(modifier = Modifier.weight(1f))
                        Switch(
                            checked = state.config.softWrap,
                            onCheckedChange = { state.config = state.config.copy(softWrap = it) },
                        )
                        Text("软换行")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("模式:")
                        CodeEditorMode.entries.forEach { mode ->
                            TextButton(
                                onClick = { state.config = state.config.copy(mode = mode) },
                            ) {
                                Text(
                                    text = when (mode) {
                                        CodeEditorMode.DISPLAY -> "纯展示"
                                        CodeEditorMode.READ_ONLY -> "只读"
                                        CodeEditorMode.EDITABLE -> "可编辑"
                                    },
                                    fontWeight = if (state.config.mode == mode) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            }
                        }
                    }
                    Text(
                        "光标: 第 ${cursor.line + 1} 行, 第 ${cursor.column + 1} 列 · 共 ${state.lineCount} 行",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            onClick = state::undo,
                            enabled = state.canUndo && state.config.mode == CodeEditorMode.EDITABLE,
                        ) { Text("撤销") }
                        TextButton(
                            onClick = state::redo,
                            enabled = state.canRedo && state.config.mode == CodeEditorMode.EDITABLE,
                        ) { Text("重做") }
                        TextButton(
                            onClick = {
                                state.applyChange(
                                    TextChange(
                                        startOffset = 0,
                                        removedLength = 0,
                                        insertedText = "// applyChange\n",
                                    )
                                )
                            },
                            enabled = state.config.mode == CodeEditorMode.EDITABLE,
                        ) { Text("applyChange 插入注释") }
                    }
                    Text(
                        "变更回调: $changeCount 次",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    val event = lastChange
                    Text(
                        if (event == null) {
                            "最近变更: 暂无（编辑或点击 applyChange）"
                        } else {
                            "最近变更: ${event.origin} · start=${event.change.startOffset}, " +
                                "removed=${event.change.removedLength}, " +
                                "inserted=${event.change.insertedText.length} · " +
                                "${event.document.lineCount} 行"
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                state.setSearch(it)
                            },
                            label = { Text("搜索") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { state.previousSearchMatch() },
                            enabled = state.searchMatches.isNotEmpty(),
                        ) { Text("上一个") }
                        TextButton(
                            onClick = { state.nextSearchMatch() },
                            enabled = state.searchMatches.isNotEmpty(),
                        ) { Text("下一个") }
                    }
                    if (searchQuery.isNotEmpty()) {
                        Text(
                            if (state.searchMatches.isEmpty()) {
                                "没有匹配"
                            } else {
                                "匹配 ${state.searchMatches.size} 个 · 当前第 ${state.activeSearchMatchIndex + 1} 个"
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
        item {
            Text("视口渲染（仅布局可见行），支持纯展示、只读与编辑模式", style = MaterialTheme.typography.titleMedium)
        }
        item {
            CodeEditor(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .clip(RoundedCornerShape(8.dp)),
                onChange = { event ->
                    lastChange = event
                    changeCount += 1
                },
            )
        }
    }
}
