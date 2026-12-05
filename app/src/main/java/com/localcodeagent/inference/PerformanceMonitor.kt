package com.localcodeagent.inference

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlin.math.max
import kotlin.math.min

data class DeviceTelemetry(
    val availableRamMb: Long,
    val totalRamMb: Long,
    val isLowMemory: Boolean,
    val thermalStatusLabel: String,
    val isThermalThrottling: Boolean,
    val cpuCores: Int
)

class PerformanceMonitor(private val context: Context) {

    fun snapshot(): DeviceTelemetry {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val availMb = memInfo.availMem / (1024 * 1024)
        val totalMb = memInfo.totalMem / (1024 * 1024)

        val (thermalLabel, throttling) = readThermalStatus()

        return DeviceTelemetry(
            availableRamMb = availMb,
            totalRamMb = totalMb,
            isLowMemory = memInfo.lowMemory || availMb < 600,
            thermalStatusLabel = thermalLabel,
            isThermalThrottling = throttling,
            cpuCores = Runtime.getRuntime().availableProcessors()
        )
    }

    /**
     * Dynamically adapts threads and context window to available RAM and thermal state.
     */
    fun adaptConfig(requested: ModelConfig): ModelConfig {
        val telemetry = snapshot()
        val maxSafeThreads = max(2, min(requested.threads, telemetry.cpuCores))
        val adaptedThreads = if (telemetry.isThermalThrottling) {
            max(2, maxSafeThreads / 2)
        } else {
            maxSafeThreads
        }

        val adaptedContext = when {
            telemetry.isLowMemory -> min(requested.contextSize, 1024)
            telemetry.availableRamMb < 1200 -> min(requested.contextSize, 2048)
            else -> requested.contextSize
        }

        return requested.copy(
            threads = adaptedThreads,
            contextSize = adaptedContext
        )
    }

    private fun readThermalStatus(): Pair<String, Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return "Normal" to false
        }
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE,
            PowerManager.THERMAL_STATUS_LIGHT -> "Normal" to false
            PowerManager.THERMAL_STATUS_MODERATE -> "Warm" to false
            PowerManager.THERMAL_STATUS_SEVERE -> "Hot (Throttling)" to true
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Critical (Throttling)" to true
            else -> "Unknown" to false
        }
    }
}
