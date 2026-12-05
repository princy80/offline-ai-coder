package com.localcodeagent.agent

import org.junit.Assert.*
import org.junit.Test

class ErrorAnalyzerTest {

    @Test
    fun extractsPythonError() {
        val output = """
            Traceback (most recent call last):
              File "main.py", line 14, in <module>
                print(greet())
            TypeError: greet() missing 1 required positional argument: 'name'
        """.trimIndent()

        val err = ErrorAnalyzer.extractFirstError(output)
        assertNotNull(err)
        assertEquals("main.py", err?.filePath)
        assertEquals(14, err?.lineNumber)
    }

    @Test
    fun extractsKotlinCompilerError() {
        val output = "e: file:///src/Main.kt:42:9: unresolved reference: foo"
        val err = ErrorAnalyzer.extractFirstError(output)
        assertNotNull(err)
        assertEquals("/src/Main.kt", err?.filePath)
        assertEquals(42, err?.lineNumber)
        assertTrue(err?.message?.contains("unresolved reference") == true)
    }
}
