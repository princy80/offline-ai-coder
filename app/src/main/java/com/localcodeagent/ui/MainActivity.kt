package com.localcodeagent.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcodeagent.ui.screens.*
import com.localcodeagent.ui.theme.DevSurface
import com.localcodeagent.ui.theme.LocalCodeAgentTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashFile = java.io.File(filesDir, "last_crash.txt")
        val previousCrash = if (crashFile.exists()) {
            crashFile.readText().also { crashFile.delete() }
        } else null

        setContent {
            LocalCodeAgentTheme {
                val state by viewModel.state.collectAsState()
                var crashText by remember { mutableStateOf(previousCrash) }

                val folderPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { uri ->
                    if (uri != null) viewModel.importSafProject(uri)
                }

                val ggufPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) viewModel.importModelUri(uri)
                }

                Scaffold(
                    bottomBar = {
                        NavigationBar(containerColor = DevSurface) {
                            AppTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = state.activeTab == tab,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {},
                                    label = { Text(tab.label, fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                        state.statusBanner?.let { banner ->
                            Snackbar(
                                modifier = Modifier.padding(8.dp),
                                action = {
                                    TextButton(onClick = { viewModel.clearBanner() }) {
                                        Text("OK")
                                    }
                                }
                            ) {
                                Text(banner, fontSize = 12.sp)
                            }
                        }

                        when (state.activeTab) {
                            AppTab.CHAT -> ChatScreen(
                                state = state,
                                onSendPrompt = viewModel::sendPrompt,
                                onCancelGeneration = viewModel::cancelGeneration,
                                onNewConversation = { viewModel.createNewConversation() },
                                onSelectConversation = viewModel::selectConversation
                            )
                            AppTab.PROJECTS -> ProjectsScreen(
                                state = state,
                                onPickSafFolder = { folderPicker.launch(null) },
                                onCreateProject = viewModel::createProject,
                                onSelectProject = viewModel::openProject,
                                onSearchQueryChange = viewModel::updateSearchQuery,
                                onOpenFile = viewModel::openFileInEditor
                            )
                            AppTab.EDITOR -> CodeEditorScreen(
                                state = state,
                                onContentChange = viewModel::updateEditorContent,
                                onSave = viewModel::saveEditorFile,
                                onRollback = viewModel::rollbackSnapshot
                            )
                            AppTab.TERMINAL -> TerminalScreen(
                                state = state,
                                onRunCommand = viewModel::runTerminalCommand,
                                onGitAction = viewModel::runGitAction,
                                onDebugLastError = viewModel::debugLastErrorWithAi
                            )
                            AppTab.MODELS -> ModelsScreen(
                                state = state,
                                catalog = viewModel.getRecommendedCatalog(),
                                onImportGguf = { ggufPicker.launch(arrayOf("*/*")) },
                                onDownloadModel = viewModel::downloadRecommendedModel,
                                onLoadModel = viewModel::loadModel,
                                onUnloadModel = viewModel::unloadModel,
                                onDeleteModel = viewModel::deleteModel,
                                onClearCache = viewModel::clearCache,
                                onUpdateConfig = viewModel::updateModelConfig
                            )
                        }
                    }
                }

                // Security approval dialog for destructive commands
                state.pendingApproval?.let { pending ->
                    AlertDialog(
                        onDismissRequest = { viewModel.resolveCommandApproval(false) },
                        title = { Text("Approve Command?") },
                        text = {
                            Text("This command may modify or delete files:\n\n${pending.command}")
                        },
                        confirmButton = {
                            Button(onClick = { viewModel.resolveCommandApproval(true) }) {
                                Text("Allow")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.resolveCommandApproval(false) }) {
                                Text("Deny")
                            }
                        }
                    )
                }

                crashText?.let { trace ->
                    AlertDialog(
                        onDismissRequest = { crashText = null },
                        title = { Text("Previous Crash Log") },
                        text = { Text(trace.take(1500), fontSize = 11.sp) },
                        confirmButton = {
                            TextButton(onClick = { crashText = null }) { Text("OK") }
                        }
                    )
                }
            }
        }
    }
}
