package com.localcodeagent.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class GitManager(private val terminal: TerminalExecutor) {

    private val candidateGitPaths = listOf(
        "/system/bin/git",
        "/system/xbin/git",
        "/data/data/com.termux/files/usr/bin/git"
    )

    fun findGitBinary(): String? {
        return candidateGitPaths.firstOrNull { File(it).canExecute() }
    }

    suspend fun status(projectDir: File): String = withContext(Dispatchers.IO) {
        val gitBin = findGitBinary()
        if (gitBin != null) {
            val res = terminal.execute("$gitBin status --short --branch", projectDir)
            return@withContext res.output.ifBlank { "Working tree clean" }
        }
        inspectLocalGitFallback(projectDir)
    }

    suspend fun diff(projectDir: File, maxChars: Int = 3500): String = withContext(Dispatchers.IO) {
        val gitBin = findGitBinary() ?: return@withContext "Native git binary not installed; diff unavailable."
        val res = terminal.execute("$gitBin diff --no-color", projectDir)
        val out = res.output.ifBlank { "No unstaged changes." }
        if (out.length > maxChars) out.take(maxChars) + "\n... [diff truncated]" else out
    }

    suspend fun log(projectDir: File, limit: Int = 10): String = withContext(Dispatchers.IO) {
        val gitBin = findGitBinary()
        if (gitBin != null) {
            val res = terminal.execute("$gitBin log -n $limit --oneline", projectDir)
            return@withContext res.output.ifBlank { "No commits yet." }
        }
        val logsHead = File(projectDir, ".git/logs/HEAD")
        if (!logsHead.exists()) return@withContext "No .git/logs/HEAD found."
        logsHead.readLines().takeLast(limit).reversed().joinToString("\n")
    }

    suspend fun commitAll(projectDir: File, message: String): CommandResult {
        val gitBin = findGitBinary()
            ?: return CommandResult("git commit", -1, "Native git binary not found on device.", 0L)
        val escaped = message.replace("\"", "\\\"")
        return terminal.execute("$gitBin add -A && $gitBin commit -m \"$escaped\"", projectDir)
    }

    private fun inspectLocalGitFallback(projectDir: File): String {
        val gitDir = File(projectDir, ".git")
        if (!gitDir.exists()) return "Not a git repository (no .git folder)."
        val headFile = File(gitDir, "HEAD")
        val head = if (headFile.exists()) headFile.readText().trim() else "unknown"
        val branch = if (head.startsWith("ref: ")) head.substringAfterLast('/') else head.take(8)
        return "Branch: $branch (read-only fallback; install git/Termux for full git CLI)"
    }
}
