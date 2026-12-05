package com.localcodeagent.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcodeagent.ui.MainUiState
import com.localcodeagent.ui.theme.*

@Composable
fun TerminalScreen(
    state: MainUiState,
    onRunCommand: (String) -> Unit,
    onGitAction: (String) -> Unit,
    onDebugLastError: () -> Unit
) {
    var cmdInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.terminalOutput.size) {
        if (state.terminalOutput.isNotEmpty()) {
            listState.animateScrollToItem(state.terminalOutput.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(DevBackground)) {
        // Git & working dir strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DevSurface)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = state.gitStatusText.lines().firstOrNull() ?: "No repo",
                color = DevTextSecondary,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = { onGitAction("status") }, label = { Text("git status", fontSize = 11.sp) })
                AssistChip(onClick = { onGitAction("diff") }, label = { Text("diff", fontSize = 11.sp) })
                AssistChip(onClick = { onGitAction("log") }, label = { Text("log", fontSize = 11.sp) })
            }
        }

        // Auto-debug banner when a command fails with a recognizable error
        state.lastDetectedError?.let { err ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DevRed.copy(alpha = 0.18f), RoundedCornerShape(0.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Error in ${err.filePath}:${err.lineNumber}",
                    color = DevRed,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = onDebugLastError,
                    colors = ButtonDefaults.buttonColors(containerColor = DevRed),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("Fix with AI", fontSize = 12.sp)
                }
            }
        }

        // Terminal output
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(state.terminalOutput) { line ->
                val color = when {
                    line.startsWith("$ ") -> DevAccent
                    line.startsWith("[exit 0") -> DevGreen
                    line.startsWith("[exit ") -> DevRed
                    else -> DevTextPrimary
                }
                Text(
                    text = line,
                    color = color,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Command input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DevSurface)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = cmdInput,
                onValueChange = { cmdInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Shell command (e.g. ls -la, python3 main.py)", fontSize = 12.sp) },
                enabled = !state.isCommandRunning
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    val cmd = cmdInput.trim()
                    if (cmd.isNotEmpty()) {
                        cmdInput = ""
                        onRunCommand(cmd)
                    }
                },
                enabled = !state.isCommandRunning
            ) {
                Text("Run", fontSize = 13.sp)
            }
        }
    }
}
