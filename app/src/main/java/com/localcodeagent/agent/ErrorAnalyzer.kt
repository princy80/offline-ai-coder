package com.localcodeagent.agent

data class ParsedCodeError(
    val filePath: String,
    val lineNumber: Int,
    val message: String
)

object ErrorAnalyzer {
    private val patterns = listOf(
        // Python: File "main.py", line 12
        Regex("""File "([^"]+)", line (\d+)"""),
        // Kotlin/Java/Gradle: e: file:///.../Foo.kt:12:5: error msg OR Foo.kt:12: error
        Regex("""(?:e:\s*)?(?:file://)?([^\s:]+\.(?:kt|java|c|cpp|h|rs|go|ts|js)):(\d+)(?::\d+)?:\s*(.+)"""),
        // Generic line error: path:line
        Regex("""([a-zA-Z0-9_./\\-]+\.[a-zA-Z0-9]+):(\d+)""")
    )

    fun extractFirstError(terminalOutput: String): ParsedCodeError? {
        val lines = terminalOutput.lines()
        for ((idx, line) in lines.withIndex()) {
            for (pattern in patterns) {
                val match = pattern.find(line) ?: continue
                val file = match.groupValues[1].trim()
                val lineNum = match.groupValues[2].toIntOrNull() ?: 1
                val msg = if (match.groupValues.size > 3 && match.groupValues[3].isNotBlank()) {
                    match.groupValues[3].trim()
                } else {
                    lines.drop(idx).take(3).joinToString(" | ").trim()
                }
                return ParsedCodeError(filePath = file, lineNumber = lineNum, message = msg)
            }
        }
        return null
    }
}
