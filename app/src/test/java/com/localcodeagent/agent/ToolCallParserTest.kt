package com.localcodeagent.agent

import org.junit.Assert.*
import org.junit.Test

class ToolCallParserTest {

    @Test
    fun parsesXmlToolCall() {
        val raw = """
            Let me inspect the file.
            <tool_call>{"name": "read_file", "args": {"path": "main.py", "start_line": 1, "end_line": 50}}</tool_call>
        """.trimIndent()

        val call = ToolCallParser.parse(raw)
        assertNotNull(call)
        assertEquals("read_file", call?.name)
        assertEquals("main.py", call?.args?.optString("path"))
        assertEquals(1, call?.args?.optInt("start_line"))
    }

    @Test
    fun parsesFencedJsonFallback() {
        val raw = """
            ```json
            {"name": "search_files", "args": {"query": "greet"}}
            ```
        """.trimIndent()

        val call = ToolCallParser.parse(raw)
        assertNotNull(call)
        assertEquals("search_files", call?.name)
        assertEquals("greet", call?.args?.optString("query"))
    }

    @Test
    fun returnsNullForPlainText() {
        assertNull(ToolCallParser.parse("Here is the explanation of your function."))
    }
}
