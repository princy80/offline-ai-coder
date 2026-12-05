package com.localcodeagent.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcodeagent.storage.FileSnapshotEntity
import com.localcodeagent.ui.MainUiState
import com.localcodeagent.ui.theme.*

@Composable
fun CodeEditorScreen(
    state: MainUiState,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onRollback: (FileSnapshotEntity) -> Unit
) {
    var showHistory by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().background(DevBackground)) {
        // Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DevSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = (state.editorFilePath ?: "No file open") + if (state.editorDirty) " *" else "",
                color = DevTextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showHistory = !showHistory },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("Undo (${state.snapshots.size})", fontSize = 12.sp)
                }
                Button(
                    onClick = onSave,
                    enabled = state.editorDirty && state.editorFilePath != null,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("Save", fontSize = 12.sp)
                }
            }
        }

        if (showHistory) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .background(DevSurfaceVariant)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(state.snapshots) { snap ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DevSurface, RoundedCornerShape(4.dp))
                            .clickable {
                                showHistory = false
                                onRollback(snap)
                            }
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(snap.description, color = DevTextPrimary, fontSize = 12.sp)
                        Text("Rollback", color = DevAccent, fontSize = 12.sp)
                    }
                }
            }
        }

        if (state.editorFilePath == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Select a file in the Projects tab to edit.",
                    color = DevTextSecondary,
                    fontSize = 13.sp
                )
            }
        } else {
            val lineCount = remember(state.editorContent) {
                state.editorContent.count { it == '\n' } + 1
            }
            val scrollState = rememberScrollState()

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(8.dp)
            ) {
                // Line numbers gutter
                Column(
                    modifier = Modifier
                        .width(38.dp)
                        .padding(end = 6.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    for (i in 1..lineCount) {
                        Text(
                            text = i.toString(),
                            color = DevTextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                // Editable code area
                BasicTextField(
                    value = state.editorContent,
                    onValueChange = onContentChange,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    textStyle = TextStyle(
                        color = DevTextPrimary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(DevAccent)
                )
            }
        }
    }
}
