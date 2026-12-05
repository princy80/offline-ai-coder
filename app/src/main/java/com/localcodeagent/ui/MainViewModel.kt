package com.localcodeagent.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.localcodeagent.LocalCodeAgentApp
import com.localcodeagent.agent.AgentEvent
import com.localcodeagent.agent.ErrorAnalyzer
import com.localcodeagent.agent.ParsedCodeError
import com.localcodeagent.inference.DeviceTelemetry
import com.localcodeagent.inference.DownloadState
import com.localcodeagent.inference.LocalModelInfo
import com.localcodeagent.inference.ModelCatalog
import com.localcodeagent.inference.ModelConfig
import com.localcodeagent.inference.RecommendedModel
import com.localcodeagent.storage.ChatMessageEntity
import com.localcodeagent.storage.ConversationEntity
import com.localcodeagent.storage.FileSnapshotEntity
import com.localcodeagent.storage.IndexedFile
import com.localcodeagent.storage.ProjectEntity
import com.localcodeagent.storage.SearchMatch
import com.localcodeagent.terminal.TerminalLine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class AppTab(val label: String) {
    CHAT("Chat"),
    PROJECTS("Projects"),
    EDITOR("Editor"),
    TERMINAL("Terminal"),
    MODELS("Models")
}

data class PendingCommandApproval(
    val command: String,
    val deferred: CompletableDeferred<Boolean>
)

data class MainUiState(
    val activeTab: AppTab = AppTab.CHAT,
    // Project & Files
    val currentProject: File? = null,
    val projects: List<ProjectEntity> = emptyList(),
    val projectFiles: List<IndexedFile> = emptyList(),
    val searchQuery: String = "",
    val searchMatches: List<SearchMatch> = emptyList(),
    // Code Editor
    val editorFilePath: String? = null,
    val editorContent: String = "",
    val editorDirty: Boolean = false,
    val snapshots: List<FileSnapshotEntity> = emptyList(),
    // Chat & Agent
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: Long? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val streamingBuffer: String = "",
    val agentPhase: String? = null,
    val isGenerating: Boolean = false,
    val pendingApproval: PendingCommandApproval? = null,
    // Terminal & Git
    val terminalOutput: List<String> = emptyList(),
    val isCommandRunning: Boolean = false,
    val lastDetectedError: ParsedCodeError? = null,
    val gitStatusText: String = "",
    // Models & Telemetry
    val installedModels: List<LocalModelInfo> = emptyList(),
    val loadedModelPath: String? = null,
    val isModelLoading: Boolean = false,
    val modelConfig: ModelConfig = ModelConfig(),
    val downloadProgress: Pair<String, Float>? = null,
    val telemetry: DeviceTelemetry? = null,
    val totalModelsMb: Long = 0L,
    val gpuSupported: Boolean = false,
    val statusBanner: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LocalCodeAgentApp
    private val db = app.database
    private val fileManager = app.fileManager
    private val modelManager = app.modelManager
    private val engine = app.inferenceEngine
    private val agent = app.agentEngine
    private val terminal = app.terminalExecutor
    private val git = app.gitManager
    private val perf = app.performanceMonitor

    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    private val prefs = app.getSharedPreferences("local_code_agent_prefs", Application.MODE_PRIVATE)
    private var generationJob: Job? = null
    private var idleUnloadJob: Job? = null

    init {
        viewModelScope.launch {
            runCatching {
                refreshTelemetry()
                refreshModels()
                refreshProjects()
                refreshConversations()

                // Ensure at least one starter project & conversation exists for immediate usability
                if (_state.value.projects.isEmpty()) {
                    val starter = fileManager.createStarterProject("hello_agent")
                    openProject(starter)
                } else {
                    val latest = File(_state.value.projects.first().rootPath)
                    if (latest.exists()) openProject(latest)
                }

                if (_state.value.conversations.isEmpty()) {
                    createNewConversation("New Session")
                } else {
                    selectConversation(_state.value.conversations.first().id)
                }

                // Auto-reload last used model if device has sufficient RAM
                val savedModel = prefs.getString("last_model_path", null)
                val isLowMem = _state.value.telemetry?.isLowMemory == true
                if (!savedModel.isNullOrBlank() && File(savedModel).exists() && !isLowMem) {
                    loadModel(savedModel)
                }
            }.onFailure { err ->
                _state.update { it.copy(statusBanner = "Init error: ${err.message}") }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _state.update { it.copy(activeTab = tab, statusBanner = null) }
        if (tab == AppTab.MODELS) {
            refreshTelemetry()
            refreshModels()
        }
    }

    fun clearBanner() {
        _state.update { it.copy(statusBanner = null) }
    }

    // --- Projects & Files ---

    fun refreshProjects() {
        _state.update { it.copy(projects = db.listProjects()) }
    }

    fun openProject(dir: File) {
        viewModelScope.launch {
            val files = fileManager.indexProject(dir, forceRefresh = true)
            val snapshots = db.listSnapshots(dir.canonicalPath)
            val gitStat = git.status(dir)
            db.upsertProject(dir.name, dir.canonicalPath)
            _state.update {
                it.copy(
                    currentProject = dir,
                    projects = db.listProjects(),
                    projectFiles = files,
                    snapshots = snapshots,
                    gitStatusText = gitStat
                )
            }
        }
    }

    fun createProject(name: String) {
        viewModelScope.launch {
            val dir = fileManager.createStarterProject(name)
            openProject(dir)
            _state.update { it.copy(statusBanner = "Created project ${dir.name}") }
        }
    }

    fun importSafProject(uri: Uri) {
        viewModelScope.launch {
            val res = fileManager.importSafTree(uri)
            res.onSuccess { dir ->
                openProject(dir)
                _state.update { it.copy(statusBanner = "Imported ${dir.name}") }
            }.onFailure { err ->
                _state.update { it.copy(statusBanner = "Import failed: ${err.message}") }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
        val proj = _state.value.currentProject ?: return
        if (query.isBlank()) {
            _state.update { it.copy(searchMatches = emptyList()) }
            return
        }
        viewModelScope.launch {
            val matches = fileManager.searchFiles(proj, query)
            _state.update { it.copy(searchMatches = matches) }
        }
    }

    // --- Code Editor & Rollback ---

    fun openFileInEditor(relativePath: String) {
        val proj = _state.value.currentProject ?: return
        viewModelScope.launch {
            val file = fileManager.resolveSafePath(proj, relativePath)
            if (file.exists() && file.isFile) {
                val content = file.readText()
                _state.update {
                    it.copy(
                        activeTab = AppTab.EDITOR,
                        editorFilePath = relativePath,
                        editorContent = content,
                        editorDirty = false,
                        snapshots = db.listSnapshots(proj.canonicalPath)
                    )
                }
            }
        }
    }

    fun updateEditorContent(newContent: String) {
        _state.update { it.copy(editorContent = newContent, editorDirty = true) }
    }

    fun saveEditorFile() {
        val proj = _state.value.currentProject ?: return
        val path = _state.value.editorFilePath ?: return
        val content = _state.value.editorContent
        viewModelScope.launch {
            val res = fileManager.writeFileWithSnapshot(proj, path, content, "Manual edit $path")
            if (res.isSuccess) {
                _state.update {
                    it.copy(
                        editorDirty = false,
                        snapshots = db.listSnapshots(proj.canonicalPath),
                        projectFiles = fileManager.indexProject(proj, forceRefresh = true),
                        statusBanner = "Saved $path"
                    )
                }
            }
        }
    }

    fun rollbackSnapshot(snapshot: FileSnapshotEntity) {
        val proj = _state.value.currentProject ?: return
        viewModelScope.launch {
            val res = fileManager.rollbackSnapshot(proj, snapshot)
            if (res.isSuccess) {
                val refreshedFiles = fileManager.indexProject(proj, forceRefresh = true)
                _state.update {
                    it.copy(
                        projectFiles = refreshedFiles,
                        snapshots = db.listSnapshots(proj.canonicalPath),
                        statusBanner = "Rolled back ${snapshot.relativePath}"
                    )
                }
                if (_state.value.editorFilePath == snapshot.relativePath) {
                    openFileInEditor(snapshot.relativePath)
                }
            }
        }
    }

    // --- Conversations & AI Agent ---

    fun refreshConversations() {
        _state.update { it.copy(conversations = db.listConversations()) }
    }

    fun createNewConversation(title: String = "Session ${_state.value.conversations.size + 1}") {
        val projPath = _state.value.currentProject?.canonicalPath
        val id = db.createConversation(title, projPath)
        refreshConversations()
        selectConversation(id)
    }

    fun selectConversation(id: Long) {
        val msgs = db.getMessages(id)
        _state.update {
            it.copy(
                activeConversationId = id,
                messages = msgs,
                streamingBuffer = ""
            )
        }
    }

    fun deleteConversation(id: Long) {
        db.deleteConversation(id)
        refreshConversations()
        val remaining = _state.value.conversations
        if (remaining.isNotEmpty()) {
            selectConversation(remaining.first().id)
        } else {
            createNewConversation("New Session")
        }
    }

    fun sendPrompt(prompt: String) {
        if (prompt.isBlank() || _state.value.isGenerating) return
        val convId = _state.value.activeConversationId ?: return
        val proj = _state.value.currentProject

        resetIdleUnloadTimer()

        generationJob = viewModelScope.launch {
            // Load model on demand if user has one selected/installed
            if (!engine.isModelLoaded) {
                val targetModel = _state.value.loadedModelPath
                    ?: prefs.getString("last_model_path", null)?.takeIf { File(it).exists() }
                    ?: _state.value.installedModels.firstOrNull()?.path
                if (targetModel != null) {
                    _state.update { it.copy(isModelLoading = true, agentPhase = "Loading model…") }
                    val loadRes = modelManager.loadModelOnDemand(targetModel, _state.value.modelConfig)
                    _state.update {
                        it.copy(
                            isModelLoading = false,
                            loadedModelPath = if (loadRes.isSuccess) targetModel else null
                        )
                    }
                    if (loadRes.isFailure) {
                        _state.update {
                            it.copy(
                                agentPhase = null,
                                statusBanner = loadRes.exceptionOrNull()?.message ?: "Failed to load model"
                            )
                        }
                        return@launch
                    }
                }
            }

            _state.update {
                it.copy(
                    isGenerating = true,
                    streamingBuffer = "",
                    agentPhase = "Thinking…",
                    messages = db.getMessages(convId)
                )
            }

            agent.runTask(convId, prompt, proj, _state.value.modelConfig).collect { event ->
                when (event) {
                    is AgentEvent.Phase -> _state.update { it.copy(agentPhase = event.label) }
                    is AgentEvent.Token -> _state.update { it.copy(streamingBuffer = it.streamingBuffer + event.text) }
                    is AgentEvent.ToolStarted -> _state.update {
                        it.copy(
                            agentPhase = "Running ${event.toolName}…",
                            streamingBuffer = ""
                        )
                    }
                    is AgentEvent.ToolFinished -> {
                        val updatedFiles = if (proj != null) fileManager.indexProject(proj, true) else emptyList()
                        val updatedSnaps = if (proj != null) db.listSnapshots(proj.canonicalPath) else emptyList()
                        val openPath = _state.value.editorFilePath
                        val refreshedEditor = if (proj != null && openPath != null && !_state.value.editorDirty) {
                            runCatching {
                                val f = fileManager.resolveSafePath(proj, openPath)
                                if (f.exists() && f.isFile) f.readText() else null
                            }.getOrNull()
                        } else null
                        _state.update {
                            it.copy(
                                messages = db.getMessages(convId),
                                projectFiles = updatedFiles,
                                snapshots = updatedSnaps,
                                editorContent = refreshedEditor ?: it.editorContent
                            )
                        }
                    }
                    is AgentEvent.ApprovalRequired -> {
                        _state.update {
                            it.copy(pendingApproval = PendingCommandApproval(event.command, event.deferred))
                        }
                    }
                    is AgentEvent.Completed -> {
                        _state.update {
                            it.copy(
                                isGenerating = false,
                                agentPhase = null,
                                streamingBuffer = "",
                                messages = db.getMessages(convId),
                                conversations = db.listConversations()
                            )
                        }
                    }
                    is AgentEvent.Error -> {
                        _state.update {
                            it.copy(
                                isGenerating = false,
                                agentPhase = null,
                                streamingBuffer = "",
                                statusBanner = event.message
                            )
                        }
                    }
                }
            }
            resetIdleUnloadTimer()
        }
    }

    fun resolveCommandApproval(approved: Boolean) {
        val pending = _state.value.pendingApproval ?: return
        pending.deferred.complete(approved)
        _state.update { it.copy(pendingApproval = null) }
    }

    fun cancelGeneration() {
        agent.cancel()
        generationJob?.cancel()
        _state.update {
            it.copy(
                isGenerating = false,
                agentPhase = null,
                streamingBuffer = ""
            )
        }
    }

    // --- Terminal & Auto-Debugging ---

    fun runTerminalCommand(command: String, bypassApproval: Boolean = false) {
        val proj = _state.value.currentProject ?: return
        if (command.isBlank()) return

        if (!bypassApproval && terminal.requiresApproval(command)) {
            val deferred = CompletableDeferred<Boolean>()
            _state.update { it.copy(pendingApproval = PendingCommandApproval(command, deferred)) }
            viewModelScope.launch {
                val ok = deferred.await()
                if (ok) runTerminalCommand(command, bypassApproval = true)
            }
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(
                    isCommandRunning = true,
                    lastDetectedError = null,
                    terminalOutput = it.terminalOutput + "$ $command"
                )
            }
            terminal.executeStreaming(command, proj).collect { line ->
                when (line) {
                    is TerminalLine.Output -> _state.update {
                        it.copy(terminalOutput = (it.terminalOutput + line.text).takeLast(300))
                    }
                    is TerminalLine.Completed -> {
                        val parsedErr = if (line.result.exitCode != 0) {
                            ErrorAnalyzer.extractFirstError(line.result.output)
                        } else null
                        _state.update {
                            it.copy(
                                isCommandRunning = false,
                                lastDetectedError = parsedErr,
                                terminalOutput = (it.terminalOutput + "[exit ${line.result.exitCode} in ${line.result.durationMs}ms]").takeLast(300),
                                gitStatusText = git.status(proj)
                            )
                        }
                    }
                }
            }
        }
    }

    fun debugLastErrorWithAi() {
        val err = _state.value.lastDetectedError ?: return
        selectTab(AppTab.CHAT)
        val prompt = "Debug and fix this error:\nFile: ${err.filePath}\nLine: ${err.lineNumber}\nError: ${err.message}\nRead the relevant lines around line ${err.lineNumber} and apply a fix."
        sendPrompt(prompt)
    }

    fun runGitAction(action: String) {
        val proj = _state.value.currentProject ?: return
        viewModelScope.launch {
            val out = when (action) {
                "status" -> git.status(proj)
                "diff" -> git.diff(proj)
                "log" -> git.log(proj)
                else -> ""
            }
            _state.update {
                it.copy(
                    terminalOutput = (it.terminalOutput + "$ git $action" + out.lines()).takeLast(300),
                    gitStatusText = git.status(proj)
                )
            }
        }
    }

    // --- Models & Performance ---

    fun refreshTelemetry() {
        _state.update {
            it.copy(
                telemetry = perf.snapshot(),
                gpuSupported = engine.isGpuSupported()
            )
        }
    }

    fun refreshModels() {
        _state.update {
            it.copy(
                installedModels = modelManager.listInstalledModels(),
                loadedModelPath = engine.loadedModelPath,
                totalModelsMb = modelManager.getTotalModelsStorageBytes() / (1024 * 1024)
            )
        }
    }

    fun importModelUri(uri: Uri) {
        viewModelScope.launch {
            val res = modelManager.importModelFromUri(uri)
            res.onSuccess { model ->
                refreshModels()
                _state.update { it.copy(statusBanner = "Imported ${model.name}") }
            }.onFailure { err ->
                _state.update { it.copy(statusBanner = err.message ?: "Import failed") }
            }
        }
    }

    fun downloadRecommendedModel(model: RecommendedModel) {
        viewModelScope.launch {
            modelManager.downloadModel(model).collect { state ->
                when (state) {
                    is DownloadState.Progress -> {
                        val frac = if (state.totalBytes > 0) {
                            state.bytesRead.toFloat() / state.totalBytes.toFloat()
                        } else 0f
                        _state.update { it.copy(downloadProgress = model.displayName to frac) }
                    }
                    is DownloadState.Completed -> {
                        refreshModels()
                        _state.update {
                            it.copy(
                                downloadProgress = null,
                                statusBanner = "Downloaded ${state.model.name}"
                            )
                        }
                    }
                    is DownloadState.Error -> {
                        _state.update {
                            it.copy(
                                downloadProgress = null,
                                statusBanner = state.message
                            )
                        }
                    }
                }
            }
        }
    }

    fun loadModel(path: String) {
        viewModelScope.launch {
            _state.update { it.copy(isModelLoading = true) }
            val res = modelManager.loadModelOnDemand(path, _state.value.modelConfig)
            res.onSuccess { adapted ->
                prefs.edit().putString("last_model_path", path).apply()
                _state.update {
                    it.copy(
                        isModelLoading = false,
                        loadedModelPath = path,
                        modelConfig = adapted,
                        statusBanner = "Model loaded (ctx=${adapted.contextSize}, threads=${adapted.threads})"
                    )
                }
                resetIdleUnloadTimer()
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isModelLoading = false,
                        statusBanner = err.message ?: "Failed to load model"
                    )
                }
            }
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            prefs.edit().remove("last_model_path").apply()
            modelManager.releaseModelMemory()
            _state.update { it.copy(loadedModelPath = null, statusBanner = "Model memory released") }
        }
    }

    fun deleteModel(path: String) {
        viewModelScope.launch {
            modelManager.deleteModel(path)
            refreshModels()
            _state.update { it.copy(statusBanner = "Deleted model") }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            val freed = modelManager.clearTemporaryCaches()
            _state.update { it.copy(statusBanner = "Cleared ${freed / 1024} KB cache") }
        }
    }

    fun updateModelConfig(transform: (ModelConfig) -> ModelConfig) {
        _state.update { it.copy(modelConfig = transform(it.modelConfig)) }
    }

    private fun resetIdleUnloadTimer() {
        idleUnloadJob?.cancel()
        val minutes = _state.value.modelConfig.autoUnloadMinutes
        if (minutes <= 0) return
        idleUnloadJob = viewModelScope.launch {
            delay(minutes * 60_000L)
            if (!_state.value.isGenerating && engine.isModelLoaded) {
                modelManager.releaseModelMemory()
                _state.update { it.copy(loadedModelPath = null) }
            }
        }
    }

    fun getRecommendedCatalog(): List<RecommendedModel> = ModelCatalog.recommended
}
