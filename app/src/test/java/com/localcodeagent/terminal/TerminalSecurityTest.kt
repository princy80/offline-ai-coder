package com.localcodeagent.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalSecurityTest {

    private val executor = TerminalExecutor()

    @Test
    fun flagsDestructiveAndNetworkCommands() {
        assertTrue(executor.requiresApproval("rm -rf src/"))
        assertTrue(executor.requiresApproval("git reset --hard HEAD~1"))
        assertTrue(executor.requiresApproval("curl https://example.com"))
    }

    @Test
    fun allowsSafeReadAndBuildCommands() {
        assertFalse(executor.requiresApproval("ls -la"))
        assertFalse(executor.requiresApproval("python3 main.py"))
        assertFalse(executor.requiresApproval("git status --short"))
    }
}
