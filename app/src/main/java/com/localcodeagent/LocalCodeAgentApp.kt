package com.localcodeagent

import android.app.Application
import android.content.ComponentCallbacks2
import com.localcodeagent.agent.AgentEngine
import com.localcodeagent.inference.LlamaBridge
import com.localcodeagent.inference.ModelManager
import com.localcodeagent.inference.PerformanceMonitor
import com.localcodeagent.storage.LocalDatabase
import com.localcodeagent.storage.WorkspaceFileManager
import com.localcodeagent.terminal.GitManager
import com.localcodeagent.terminal.TerminalExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class LocalCodeAgentApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            val trace = throwable.stackTraceToString()
            runCatching {
                File(filesDir, "last_crash.txt").writeText(trace)
            }
            runCatching {
                val intent = android.content.Intent(this, com.localcodeagent.ui.CrashActivity::class.java).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("trace", trace)
                }
                startActivity(intent)
            }
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(10)
        }
    }

    val database by lazy { LocalDatabase(this) }
    val performanceMonitor by lazy { PerformanceMonitor(this) }
    val inferenceEngine by lazy { LlamaBridge() }
    val modelManager by lazy { ModelManager(this, inferenceEngine, performanceMonitor) }
    val fileManager by lazy { WorkspaceFileManager(this, database) }
    val terminalExecutor by lazy { TerminalExecutor(this) }
    val gitManager by lazy { GitManager(terminalExecutor) }
    val agentEngine by lazy {
        AgentEngine(
            engine = inferenceEngine,
            fileManager = fileManager,
            terminal = terminalExecutor,
            git = gitManager,
            db = database
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            appScope.launch {
                inferenceEngine.unloadModel()
            }
        }
    }
}
