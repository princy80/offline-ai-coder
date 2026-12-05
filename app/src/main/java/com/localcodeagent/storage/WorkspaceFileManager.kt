package com.localcodeagent.storage

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class IndexedFile(
    val relativePath: String,
    val sizeBytes: Long,
    val extension: String
)

data class SearchMatch(
    val relativePath: String,
    val lineNumber: Int,
    val lineText: String
)

class WorkspaceFileManager(
    private val context: Context,
    private val db: LocalDatabase
) {
    private val ignoredDirs = setOf(
        ".git", "build", ".gradle", "node_modules", "__pycache__", ".idea", "dist", "out", "target"
    )
    private val maxIndexFiles = 1500
    private val maxSearchFileBytes = 512 * 1024L

    @Volatile
    private var cachedIndexRoot: String? = null

    @Volatile
    private var cachedIndex: List<IndexedFile> = emptyList()

    fun getDefaultProjectsRoot(): File {
        val dir = File(context.filesDir, "projects")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Ensures [relativePath] resolves strictly inside [projectRoot] (prevents path traversal).
     */
    fun resolveSafePath(projectRoot: File, relativePath: String): File {
        val clean = relativePath.trim().removePrefix("/")
        val rootCanonical = projectRoot.canonicalFile
        val target = File(rootCanonical, clean).canonicalFile
        val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        require(target.path == rootCanonical.path || target.path.startsWith(rootPrefix)) {
            "Security violation: path '$relativePath' escapes authorized project root"
        }
        return target
    }

    suspend fun indexProject(projectRoot: File, forceRefresh: Boolean = false): List<IndexedFile> =
        withContext(Dispatchers.IO) {
            val rootPath = projectRoot.canonicalPath
            if (!forceRefresh && cachedIndexRoot == rootPath && cachedIndex.isNotEmpty()) {
                return@withContext cachedIndex
            }
            if (!projectRoot.exists() || !projectRoot.isDirectory) {
                return@withContext emptyList()
            }

            val result = mutableListOf<IndexedFile>()
            fun walk(dir: File) {
                if (result.size >= maxIndexFiles) return
                val children = dir.listFiles()?.sortedBy { it.name } ?: return
                for (child in children) {
                    if (result.size >= maxIndexFiles) break
                    if (child.isDirectory) {
                        if (child.name !in ignoredDirs) walk(child)
                    } else if (child.isFile) {
                        val rel = child.relativeTo(projectRoot).path.replace('\\', '/')
                        result.add(
                            IndexedFile(
                                relativePath = rel,
                                sizeBytes = child.length(),
                                extension = child.extension.lowercase()
                            )
                        )
                    }
                }
            }
            walk(projectRoot)
            cachedIndexRoot = rootPath
            cachedIndex = result
            result
        }

    fun invalidateIndex() {
        cachedIndex = emptyList()
    }

    suspend fun buildCompactProjectSummary(projectRoot: File, maxEntries: Int = 60): String {
        val files = indexProject(projectRoot)
        if (files.isEmpty()) return "Project is empty."
        val shown = files.take(maxEntries).joinToString("\n") { "- ${it.relativePath} (${it.sizeBytes}B)" }
        val extra = if (files.size > maxEntries) "\n... (+${files.size - maxEntries} more files)" else ""
        return "Project files (${files.size} total):\n$shown$extra"
    }

    suspend fun readFile(
        projectRoot: File,
        relativePath: String,
        startLine: Int = 1,
        endLine: Int = 200
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val file = resolveSafePath(projectRoot, relativePath)
            require(file.exists() && file.isFile) { "File not found: $relativePath" }
            val lines = file.readLines()
            val safeStart = startLine.coerceAtLeast(1)
            val safeEnd = endLine.coerceAtMost(lines.size)
            if (safeStart > safeEnd) return@runCatching ""
            buildString {
                for (i in safeStart..safeEnd) {
                    append(i).append(": ").append(lines[i - 1]).append('\n')
                }
            }.trimEnd()
        }
    }

    suspend fun writeFileWithSnapshot(
        projectRoot: File,
        relativePath: String,
        content: String,
        description: String = "Edit $relativePath"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = resolveSafePath(projectRoot, relativePath)
            val existed = file.exists()
            val previous = if (existed && file.length() <= maxSearchFileBytes) file.readText() else null

            db.saveFileSnapshot(
                projectPath = projectRoot.canonicalPath,
                relativePath = relativePath,
                previousContent = previous,
                existedBefore = existed,
                description = description
            )

            file.parentFile?.mkdirs()
            file.writeText(content)
            invalidateIndex()
        }
    }

    suspend fun editFileSection(
        projectRoot: File,
        relativePath: String,
        target: String,
        replacement: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = resolveSafePath(projectRoot, relativePath)
            require(file.exists() && file.isFile) { "File not found: $relativePath" }
            val original = file.readText().replace("\r\n", "\n")
            val cleanReplacement = stripLinePrefixes(replacement.replace("\r\n", "\n"))

            val updated = when {
                original.contains(target) -> original.replaceFirst(target, cleanReplacement)
                else -> {
                    val strippedTarget = stripLinePrefixes(target.replace("\r\n", "\n"))
                    when {
                        strippedTarget.isNotEmpty() && original.contains(strippedTarget) ->
                            original.replaceFirst(strippedTarget, cleanReplacement)
                        else -> replaceByNormalizedLines(original, strippedTarget, cleanReplacement)
                            ?: error("Target snippet not found in $relativePath. Use write_file with full content or exact lines without line numbers.")
                    }
                }
            }

            writeFileWithSnapshot(
                projectRoot = projectRoot,
                relativePath = relativePath,
                content = updated,
                description = "AI patch on $relativePath"
            ).getOrThrow()
        }
    }

    private fun stripLinePrefixes(text: String): String {
        val lines = text.lines()
        val hasLineNumbers = lines.count { it.matches(Regex("""^\s*\d+:\s.*""")) } >= (lines.size + 1) / 2
        if (!hasLineNumbers) return text
        return lines.joinToString("\n") { it.replaceFirst(Regex("""^\s*\d+:\s?"""), "") }
    }

    private fun replaceByNormalizedLines(original: String, target: String, replacement: String): String? {
        val origLines = original.lines()
        val targetLines = target.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (targetLines.isEmpty()) return null

        for (i in 0..origLines.size - targetLines.size) {
            var matched = true
            for (j in targetLines.indices) {
                if (origLines[i + j].trim() != targetLines[j]) {
                    matched = false
                    break
                }
            }
            if (matched) {
                val result = origLines.toMutableList()
                repeat(targetLines.size) { result.removeAt(i) }
                result.addAll(i, replacement.lines())
                return result.joinToString("\n")
            }
        }
        return null
    }

    suspend fun searchFiles(
        projectRoot: File,
        query: String,
        maxResults: Int = 30
    ): List<SearchMatch> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val files = indexProject(projectRoot)
        val matches = mutableListOf<SearchMatch>()
        for (entry in files) {
            if (matches.size >= maxResults) break
            if (entry.sizeBytes > maxSearchFileBytes) continue
            val file = resolveSafePath(projectRoot, entry.relativePath)
            if (!file.exists()) continue
            runCatching {
                file.bufferedReader().useLines { seq ->
                    seq.forEachIndexed { idx, line ->
                        if (matches.size < maxResults && line.contains(query, ignoreCase = true)) {
                            matches.add(
                                SearchMatch(
                                    relativePath = entry.relativePath,
                                    lineNumber = idx + 1,
                                    lineText = line.trim().take(160)
                                )
                            )
                        }
                    }
                }
            }
        }
        matches
    }

    suspend fun rollbackSnapshot(projectRoot: File, snapshot: FileSnapshotEntity): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = resolveSafePath(projectRoot, snapshot.relativePath)
                if (!snapshot.existedBefore) {
                    if (file.exists()) file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    file.writeText(snapshot.previousContent ?: "")
                }
                db.deleteSnapshot(snapshot.id)
                invalidateIndex()
            }
        }

    /**
     * Imports an authorized SAF folder tree into a local app-sandboxed project directory
     * so native terminal tools, git, and fast file indexing work seamlessly.
     */
    suspend fun importSafTree(treeUri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val docTree = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("Invalid folder URI")
            val projectName = (docTree.name ?: "project_${System.currentTimeMillis()}")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val destDir = File(getDefaultProjectsRoot(), projectName)
            if (!destDir.exists()) destDir.mkdirs()

            fun copyDoc(doc: DocumentFile, targetDir: File) {
                val name = doc.name ?: return
                if (name in ignoredDirs) return
                if (doc.isDirectory) {
                    val sub = File(targetDir, name)
                    if (!sub.exists()) sub.mkdirs()
                    doc.listFiles().forEach { child -> copyDoc(child, sub) }
                } else if (doc.isFile) {
                    val outFile = File(targetDir, name)
                    context.contentResolver.openInputStream(doc.uri)?.use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }

            docTree.listFiles().forEach { child -> copyDoc(child, destDir) }
            db.upsertProject(projectName, destDir.canonicalPath, treeUri.toString())
            invalidateIndex()
            destDir
        }
    }

    suspend fun createStarterProject(name: String): File = withContext(Dispatchers.IO) {
        val safeName = name.trim().ifEmpty { "hello_agent" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val dir = File(getDefaultProjectsRoot(), safeName)
        if (!dir.exists()) dir.mkdirs()
        val mainFile = File(dir, "main.py")
        if (!mainFile.exists()) {
            mainFile.writeText(
                """
                def greet(name: str) -> str:
                    return f"Hello, {name}!"

                if __name__ == "__main__":
                    print(greet("LocalCodeAgent"))
                """.trimIndent()
            )
        }
        db.upsertProject(safeName, dir.canonicalPath, null)
        invalidateIndex()
        dir
    }
}
