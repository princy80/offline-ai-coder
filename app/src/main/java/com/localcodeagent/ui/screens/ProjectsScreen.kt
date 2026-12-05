package com.localcodeagent.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcodeagent.ui.MainUiState
import com.localcodeagent.ui.theme.*
import java.io.File

@Composable
fun ProjectsScreen(
    state: MainUiState,
    onPickSafFolder: () -> Unit,
    onCreateProject: (String) -> Unit,
    onSelectProject: (File) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onOpenFile: (String) -> Unit
) {
    var showNewDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DevBackground)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onPickSafFolder,
                modifier = Modifier.weight(1f)
            ) {
                Text("Open Folder", fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = { showNewDialog = true },
                modifier = Modifier.weight(1f)
            ) {
                Text("New Project", fontSize = 13.sp)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Active: ${state.currentProject?.name ?: "None"} (${state.projectFiles.size} files)",
            color = DevAccent,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search source files…", fontSize = 13.sp) }
        )

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.searchQuery.isNotBlank()) {
                items(state.searchMatches) { match ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DevSurface, RoundedCornerShape(6.dp))
                            .clickable { onOpenFile(match.relativePath) }
                            .padding(10.dp)
                    ) {
                        Text(
                            "${match.relativePath}:${match.lineNumber}",
                            color = DevAccent,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            match.lineText,
                            color = DevTextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2
                        )
                    }
                }
            } else {
                items(state.projectFiles) { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DevSurface, RoundedCornerShape(6.dp))
                            .clickable { onOpenFile(file.relativePath) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            file.relativePath,
                            color = DevTextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${file.sizeBytes} B",
                            color = DevTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        if (state.projects.size > 1) {
            Spacer(modifier = Modifier.height(8.dp))
            Text("Recent Projects", color = DevTextSecondary, fontSize = 12.sp)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.projects.take(3).forEach { proj ->
                    AssistChip(
                        onClick = { onSelectProject(File(proj.rootPath)) },
                        label = { Text(proj.name, fontSize = 11.sp) }
                    )
                }
            }
        }
    }

    if (showNewDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewDialog = false },
            title = { Text("Create Local Project") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("e.g. my_script") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNewDialog = false
                    onCreateProject(name)
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewDialog = false }) { Text("Cancel") }
            }
        )
    }
}
