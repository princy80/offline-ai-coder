package com.localcodeagent.terminal

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

object TermuxBridge {

    private const val TERMUX_PACKAGE = "com.termux"
    private const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"

    fun isTermuxInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    suspend fun executeInTermux(
        context: Context,
        command: String,
        workingDir: File,
        timeoutMs: Long = 30_000L
    ): CommandResult {
        val start = System.currentTimeMillis()
        if (!isTermuxInstalled(context)) {
            return CommandResult(
                command = command,
                exitCode = 127,
                output = "Termux is not installed.",
                durationMs = System.currentTimeMillis() - start
            )
        }

        if (context.checkSelfPermission("com.termux.permission.RUN_COMMAND") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return CommandResult(
                command = command,
                exitCode = -1,
                output = "Termux permission not granted. Allow 'Run commands in Termux environment' in Phone Settings -> Apps -> LocalCodeAgent -> Permissions.",
                durationMs = System.currentTimeMillis() - start
            )
        }

        val actionResult = "com.localcodeagent.TERMUX_RESULT_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<CommandResult>()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val bundle = intent?.getBundleExtra("result")
                val stdout = bundle?.getString("stdout").orEmpty()
                val stderr = bundle?.getString("stderr").orEmpty()
                val exitCode = bundle?.getInt("exitCode", -1) ?: -1
                val errMsg = bundle?.getString("errmsg").orEmpty()

                val combined = buildString {
                    if (stdout.isNotBlank()) appendLine(stdout.trimEnd())
                    if (stderr.isNotBlank()) appendLine(stderr.trimEnd())
                    if (errMsg.isNotBlank()) {
                        appendLine(errMsg.trimEnd())
                        if (errMsg.contains("allow-external-apps", ignoreCase = true)) {
                            appendLine("\n[Fix in Termux: run `echo \"allow-external-apps = true\" >> ~/.termux/termux.properties && termux-reload-settings`]")
                        }
                    }
                }.trimEnd().ifBlank { "(no output)" }

                deferred.complete(
                    CommandResult(
                        command = command,
                        exitCode = exitCode,
                        output = combined,
                        durationMs = System.currentTimeMillis() - start
                    )
                )
            }
        }

        val filter = IntentFilter(actionResult)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }

        try {
            val wrappedScript = buildStageAndRunScript(workingDir, command)
            val resultIntent = Intent(actionResult).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE
            val pendingIntent = PendingIntent.getBroadcast(context, 0, resultIntent, flags)

            val serviceIntent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE, RUN_COMMAND_SERVICE)
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", wrappedScript))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { context.startForegroundService(serviceIntent) }
                    .onFailure { context.startService(serviceIntent) }
            } else {
                context.startService(serviceIntent)
            }

            return withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: CommandResult(
                    command = command,
                    exitCode = -1,
                    output = "Termux execution timed out. Make sure Termux has 'allow-external-apps = true' in ~/.termux/termux.properties and the RUN_COMMAND permission is granted in Android App Settings.",
                    durationMs = System.currentTimeMillis() - start,
                    timedOut = true
                )
        } catch (t: Throwable) {
            return CommandResult(
                command = command,
                exitCode = -1,
                output = "Failed to invoke Termux: ${t.message}",
                durationMs = System.currentTimeMillis() - start
            )
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    /**
     * Stages project source files into Termux's temp workspace so Termux can run
     * python/node/gcc/etc. even when the project lives inside LocalCodeAgent's private filesDir.
     */
    private fun buildStageAndRunScript(workingDir: File, command: String): String {
        val sb = StringBuilder()
        sb.append("TMPDIR=~/.localcodeagent_ws && rm -rf \"\$TMPDIR\" && mkdir -p \"\$TMPDIR\" && cd \"\$TMPDIR\"\n")

        var totalBytes = 0
        val maxTotalBytes = 256 * 1024
        val ignored = setOf(".git", "build", ".gradle", "node_modules", "__pycache__")

        fun collect(dir: File) {
            val files = dir.listFiles() ?: return
            for (f in files) {
                if (totalBytes >= maxTotalBytes) return
                if (f.isDirectory) {
                    if (f.name !in ignored) collect(f)
                } else if (f.isFile && f.length() <= 64 * 1024) {
                    val rel = f.relativeTo(workingDir).path.replace('\\', '/')
                    val parent = File(rel).parent
                    if (!parent.isNullOrEmpty()) {
                        sb.append("mkdir -p '").append(parent.replace("'", "'\\''")).append("'\n")
                    }
                    val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                    sb.append("printf '%s' '").append(b64).append("' | base64 -d > '")
                        .append(rel.replace("'", "'\\''")).append("'\n")
                    totalBytes += f.length().toInt()
                }
            }
        }

        if (workingDir.exists() && workingDir.isDirectory) {
            collect(workingDir)
        }
        sb.append(command)
        return sb.toString()
    }
}
