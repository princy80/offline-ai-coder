package com.localcodeagent.agent

import com.localcodeagent.inference.InferenceEngine
import com.localcodeagent.inference.ModelConfig
import com.localcodeagent.storage.LocalDatabase
import com.localcodeagent.storage.WorkspaceFileManager
import com.localcodeagent.terminal.GitManager
import com.localcodeagent.terminal.TerminalExecutor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import java.io.File

sealed class AgentEvent {
    data class Phase(val label: String) : AgentEvent()
    data class Token(val text: String) : AgentEvent()
    data class ToolStarted(val toolName: String, val argsSummary: String) : AgentEvent()
    data class ToolFinished(val result: ToolExecutionResult) : AgentEvent()
    data class ApprovalRequired(
        val command: String,
        val deferred: CompletableDeferred<Boolean>
    ) : AgentEvent()
    data class Completed(val finalMessage: String) : AgentEvent()
    data class Error(val message: String) : AgentEvent()
}

class AgentEngine(
    private val engine: InferenceEngine,
    private val fileManager: WorkspaceFileManager,
    private val terminal: TerminalExecutor,
    private val git: GitManager,
    private val db: LocalDatabase
) {
    private val maxSteps = 8
    private val maxToolOutputChars = 1600

    fun runTask(
        conversationId: Long,
        userPrompt: String,
        projectRoot: File?,
        config: ModelConfig
    ): Flow<AgentEvent> = channelFlow {
        if (!engine.isModelLoaded) {
            send(AgentEvent.Error("No GGUF model loaded. Load a 1B–3B model in Model Settings first."))
            return@channelFlow
        }

        db.appendMessage(conversationId, "user", userPrompt)

        val projectSummary = if (projectRoot != null && projectRoot.exists()) {
            fileManager.buildCompactProjectSummary(projectRoot, maxEntries = 40)
        } else {
            "No project folder currently open."
        }

        val scratchpad = StringBuilder()
        var finalReply = ""
        var missingBinaryCount = 0
        var hasModifiedFiles = false

        for (step in 1..maxSteps) {
            send(AgentEvent.Phase("Planning (step $step/$maxSteps)…"))

            val prompt = buildPrompt(
                projectSummary = projectSummary,
                userPrompt = userPrompt,
                scratchpad = scratchpad.toString(),
                contextBudgetChars = (config.contextSize * 3).coerceAtLeast(2400)
            )

            val responseBuffer = StringBuilder()
            try {
                engine.generateStream(
                    prompt = prompt,
                    maxTokens = config.maxTokens,
                    temperature = config.temperature,
                    topP = config.topP,
                    stopSequences = listOf("</tool_call>", "<|im_end|>", "<|eot_id|>")
                ).collect { token ->
                    responseBuffer.append(token)
                    send(AgentEvent.Token(token))
                }
            } catch (t: Throwable) {
                send(AgentEvent.Error(t.message ?: "Inference failed"))
                return@channelFlow
            }

            // Re-append stop tag if model stopped right before closing tag
            var rawResponse = responseBuffer.toString()
            if (rawResponse.contains("<tool_call>") && !rawResponse.contains("</tool_call>")) {
                rawResponse += "</tool_call>"
            }

            val toolCall = ToolCallParser.parse(rawResponse)
            if (toolCall == null) {
                finalReply = rawResponse.trim()
                db.appendMessage(conversationId, "assistant", finalReply)
                send(AgentEvent.Completed(finalReply))
                return@channelFlow
            }

            val argsSummary = toolCall.args.toString().take(120)
            send(AgentEvent.ToolStarted(toolCall.name, argsSummary))

            // Security gate for destructive shell commands
            if (toolCall.name == "run_command") {
                val cmd = toolCall.args.optString("command", "")
                val firstBin = cmd.trim().split(Regex("""\s+""")).firstOrNull().orEmpty()
                if (hasModifiedFiles && firstBin in setOf("python", "python3", "python2", "node", "npm", "pytest")) {
                    val check = terminal.execute("command -v $firstBin", projectRoot ?: File("."))
                    if (check.exitCode != 0) {
                        val doneMsg = "Updated the file(s) successfully. (Note: '$firstBin' is not installed on this Android device to execute it.)"
                        db.appendMessage(conversationId, "assistant", doneMsg)
                        send(AgentEvent.Completed(doneMsg))
                        return@channelFlow
                    }
                }
                if (terminal.requiresApproval(cmd)) {
                    val approval = CompletableDeferred<Boolean>()
                    send(AgentEvent.ApprovalRequired(cmd, approval))
                    val approved = approval.await()
                    if (!approved) {
                        val denied = ToolExecutionResult(
                            toolName = "run_command",
                            success = false,
                            output = "Command denied by user: $cmd"
                        )
                        send(AgentEvent.ToolFinished(denied))
                        scratchpad.append("\n$rawResponse<|im_end|>\n<|im_start|>user\n<tool_result>${denied.output}</tool_result><|im_end|>\n<|im_start|>assistant\n")
                        continue
                    }
                }
            }

            val result = executeTool(toolCall, projectRoot)
            val truncatedOutput = if (result.output.length > maxToolOutputChars) {
                result.output.take(maxToolOutputChars) + "\n... [truncated]"
            } else {
                result.output
            }
            val finalResult = result.copy(output = truncatedOutput)

            db.appendMessage(
                conversationId = conversationId,
                role = "tool",
                content = finalResult.output,
                toolName = finalResult.toolName
            )
            send(AgentEvent.ToolFinished(finalResult))

            scratchpad.append("\n$rawResponse<|im_end|>\n<|im_start|>user\n<tool_result>${finalResult.output}</tool_result><|im_end|>\n<|im_start|>assistant\n")

            if ((finalResult.toolName == "write_file" || finalResult.toolName == "edit_file") && finalResult.success) {
                hasModifiedFiles = true
            }

            if (finalResult.toolName == "run_command" && !finalResult.success &&
                finalResult.output.contains("not installed on this Android device")
            ) {
                missingBinaryCount++
                if (hasModifiedFiles || missingBinaryCount >= 2) {
                    val doneMsg = "Completed file operations. (Skipped running the script because that runtime is not installed on this Android device.)"
                    db.appendMessage(conversationId, "assistant", doneMsg)
                    send(AgentEvent.Completed(doneMsg))
                    return@channelFlow
                }
            }
        }

        val fallback = finalReply.ifBlank { "Reached maximum agent steps ($maxSteps). Review the tool outputs above." }
        db.appendMessage(conversationId, "assistant", fallback)
        send(AgentEvent.Completed(fallback))
    }

    fun cancel() {
        engine.cancelGeneration()
    }

    private suspend fun executeTool(call: AgentToolCall, projectRoot: File?): ToolExecutionResult {
        if (projectRoot == null) {
            return ToolExecutionResult(call.name, false, "No project folder is open.")
        }

        return when (call.name) {
            "list_files" -> {
                val summary = fileManager.buildCompactProjectSummary(projectRoot, maxEntries = 80)
                ToolExecutionResult("list_files", true, summary)
            }
            "read_file" -> {
                val path = call.args.optString("path", "")
                val start = call.args.optInt("start_line", 1)
                val end = call.args.optInt("end_line", start + 119)
                val res = fileManager.readFile(projectRoot, path, start, end)
                ToolExecutionResult("read_file", res.isSuccess, res.getOrElse { it.message ?: "Read failed" })
            }
            "search_files" -> {
                val query = call.args.optString("query", "")
                val matches = fileManager.searchFiles(projectRoot, query)
                val text = if (matches.isEmpty()) {
                    "No matches found for '$query'."
                } else {
                    matches.joinToString("\n") { "${it.relativePath}:${it.lineNumber}: ${it.lineText}" }
                }
                ToolExecutionResult("search_files", true, text)
            }
            "write_file" -> {
                val path = call.args.optString("path", "")
                val content = call.args.optString("content", "")
                val res = fileManager.writeFileWithSnapshot(projectRoot, path, content, "AI wrote $path")
                ToolExecutionResult(
                    "write_file",
                    res.isSuccess,
                    if (res.isSuccess) "Wrote $path successfully." else (res.exceptionOrNull()?.message ?: "Write failed")
                )
            }
            "edit_file" -> {
                val path = call.args.optString("path", "")
                val target = call.args.optString("target", "")
                val replacement = call.args.optString("replacement", "")
                val res = fileManager.editFileSection(projectRoot, path, target, replacement)
                ToolExecutionResult(
                    "edit_file",
                    res.isSuccess,
                    if (res.isSuccess) "Edited $path successfully." else (res.exceptionOrNull()?.message ?: "Edit failed")
                )
            }
            "run_command" -> {
                val cmd = call.args.optString("command", "")
                if (cmd.isBlank()) {
                    ToolExecutionResult("run_command", false, "Empty command")
                } else {
                    val res = terminal.execute(cmd, projectRoot)
                    val hint = if (res.exitCode == 127 || res.output.contains("not found", ignoreCase = true)) {
                        "\n[Note: This tool/binary is not installed on this Android device. Do not retry it; summarize your completed work instead.]"
                    } else ""
                    ToolExecutionResult(
                        "run_command",
                        res.exitCode == 0,
                        "Exit ${res.exitCode} (${res.durationMs}ms):\n${res.output}$hint"
                    )
                }
            }
            "git_status" -> ToolExecutionResult("git_status", true, git.status(projectRoot))
            "git_diff" -> ToolExecutionResult("git_diff", true, git.diff(projectRoot))
            "git_log" -> ToolExecutionResult("git_log", true, git.log(projectRoot))
            else -> ToolExecutionResult(call.name, false, "Unknown tool: ${call.name}")
        }
    }

    private fun buildPrompt(
        projectSummary: String,
        userPrompt: String,
        scratchpad: String,
        contextBudgetChars: Int
    ): String {
        val trimmedScratchpad = if (scratchpad.length > contextBudgetChars / 2) {
            "...\n" + scratchpad.takeLast(contextBudgetChars / 2)
        } else {
            scratchpad
        }

        return buildString {
            append("<|im_start|>system\n")
            append(ToolRegistry.systemPrompt).append("\n\n")
            append("Active Project Context:\n").append(projectSummary)
            append("<|im_end|>\n")
            append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
            if (trimmedScratchpad.isNotBlank()) {
                append(trimmedScratchpad)
            }
        }
    }
}
