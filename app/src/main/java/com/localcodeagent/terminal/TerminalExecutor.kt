package com.localcodeagent.terminal

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

data class CommandResult(
    val command: String,
    val exitCode: Int,
    val output: String,
    val durationMs: Long,
    val timedOut: Boolean = false
)

sealed class TerminalLine {
    data class Output(val text: String) : TerminalLine()
    data class Completed(val result: CommandResult) : TerminalLine()
}

class TerminalExecutor(private val context: Context? = null) {

    private val destructivePatterns = listOf(
        Regex("""\brm\b"""),
        Regex("""\brmdir\b"""),
        Regex("""\bmv\b"""),
        Regex("""\bdd\b"""),
        Regex("""\bmkfs\b"""),
        Regex("""\bchmod\b"""),
        Regex("""\bchown\b"""),
        Regex("""\btruncate\b"""),
        Regex("""\bgit\s+(reset|clean|push|rebase|branch\s+-D|checkout\s+--)"""),
        Regex("""\b(curl|wget|nc|ncat|ssh|scp|ftp)\b"""),
        Regex("""\b(kill|pkill|killall)\b""")
    )

    fun requiresApproval(command: String): Boolean {
        val normalized = command.trim().lowercase()
        return destructivePatterns.any { it.containsMatchIn(normalized) }
    }

    fun executeStreaming(
        command: String,
        workingDir: File,
        timeoutSeconds: Long = 30
    ): Flow<TerminalLine> = flow {
        val start = System.currentTimeMillis()
        val combined = StringBuilder()

        val process = ProcessBuilder("/system/bin/sh", "-c", command)
            .directory(workingDir)
            .redirectErrorStream(true)
            .apply {
                environment()["HOME"] = workingDir.absolutePath
                environment()["PWD"] = workingDir.absolutePath
            }
            .start()

        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val text = line ?: ""
                combined.appendLine(text)
                emit(TerminalLine.Output(text))
            }
        }

        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
        }
        val exitCode = if (finished) process.exitValue() else -1
        val duration = System.currentTimeMillis() - start

        val initialResult = CommandResult(
            command = command,
            exitCode = exitCode,
            output = combined.toString().trimEnd(),
            durationMs = duration,
            timedOut = !finished
        )

        // If binary is missing in /system/bin/sh (exit 127), automatically forward to Termux when installed
        if (exitCode == 127 && context != null && TermuxBridge.isTermuxInstalled(context)) {
            emit(TerminalLine.Output("[Forwarding to Termux…]"))
            val termuxRes = TermuxBridge.executeInTermux(context, command, workingDir)
            if (termuxRes.output.isNotBlank()) {
                termuxRes.output.lines().forEach { emit(TerminalLine.Output(it)) }
            }
            emit(TerminalLine.Completed(termuxRes))
            return@flow
        }

        emit(TerminalLine.Completed(initialResult))
    }.flowOn(Dispatchers.IO)

    suspend fun execute(
        command: String,
        workingDir: File,
        timeoutSeconds: Long = 30
    ): CommandResult = withContext(Dispatchers.IO) {
        var finalResult: CommandResult? = null
        executeStreaming(command, workingDir, timeoutSeconds).collect { event ->
            if (event is TerminalLine.Completed) {
                finalResult = event.result
            }
        }
        finalResult ?: CommandResult(command, -1, "No output", 0L)
    }
}
