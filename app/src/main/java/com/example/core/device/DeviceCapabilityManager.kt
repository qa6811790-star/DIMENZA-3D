package com.example.core.device

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import com.example.core.geometry.QualityProfile
import java.io.File

enum class ThermalStateLabel(val label: String, val shouldThrottle: Boolean) {
    NOMINAL("Nominal", false),
    LIGHT("Warm", false),
    MODERATE("Moderate", false),
    SEVERE("Throttled", true),
    CRITICAL("Critical", true),
    UNAVAILABLE("Unknown", false),
}

data class DeviceCapabilities(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val maxHeapMb: Long,
    val cpuCores: Int,
    val primaryAbi: String,
    val supportsVulkan: Boolean,
    val supportsOpenGlEs3: Boolean,
    val supportsNnapi: Boolean,
    val thermalState: ThermalStateLabel,
    val recommendedProfile: QualityProfile,
    val recommendedBackend: String,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val isPowerSaveMode: Boolean = false,
    val isLowMemoryWarning: Boolean = false,
) {
    val shouldThrottleWorkload: Boolean
        get() = thermalState.shouldThrottle || isPowerSaveMode || isLowMemoryWarning || (!isCharging && batteryPercent in 1..15)

    fun recommendedMaxImageDimension(requested: QualityProfile): Int {
        return when {
            isLowMemoryWarning || thermalState.shouldThrottle -> minOf(requested.maxImageDimension, 512)
            isPowerSaveMode || (!isCharging && batteryPercent in 1..20) -> minOf(requested.maxImageDimension, 640)
            else -> requested.maxImageDimension
        }
    }
}

class DeviceCapabilityManager(private val context: Context) {

    fun inspect(): DeviceCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(512L)
        val availRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(128L)
        val maxHeapMb = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).coerceAtLeast(64L)
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

        val pm = context.packageManager
        val supportsVulkan = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val cfgInfo = am?.deviceConfigurationInfo
        val supportsGlEs3 = (cfgInfo?.reqGlEsVersion ?: 0) >= 0x00030000
        val supportsNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && primaryAbi.contains("arm")

        val thermal = readThermalState()
        val powerMgr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isPowerSave = powerMgr?.isPowerSaveMode ?: false

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        val batteryPct = (bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100)
            .let { if (it in 1..100) it else 100 }
        val isCharging = bm?.isCharging ?: false

        val isLowMem = memInfo.lowMemory || availRamMb < 420L

        val profile = when {
            thermal.shouldThrottle || isPowerSave || isLowMem || (!isCharging && batteryPct <= 15) -> QualityProfile.ECO
            totalRamMb >= 7500 && cpuCores >= 8 && availRamMb >= 2500 -> QualityProfile.HIGH
            totalRamMb >= 3800 && cpuCores >= 4 -> QualityProfile.BALANCED
            else -> QualityProfile.ECO
        }

        val backend = when {
            supportsNnapi -> "NNAPI / CPU NEON (Pure Kotlin Fallback Active)"
            supportsVulkan -> "Vulkan Cap Detected / CPU Fallback Active"
            else -> "CPU Multi-Thread Fallback"
        }

        return DeviceCapabilities(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            maxHeapMb = maxHeapMb,
            cpuCores = cpuCores,
            primaryAbi = primaryAbi,
            supportsVulkan = supportsVulkan,
            supportsOpenGlEs3 = supportsGlEs3,
            supportsNnapi = supportsNnapi,
            thermalState = thermal,
            recommendedProfile = profile,
            recommendedBackend = backend,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            isPowerSaveMode = isPowerSave,
            isLowMemoryWarning = isLowMem,
        )
    }

    fun readThermalState(): ThermalStateLabel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalStateLabel.UNAVAILABLE
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            when (pm?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> ThermalStateLabel.NOMINAL
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalStateLabel.LIGHT
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalStateLabel.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalStateLabel.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalStateLabel.CRITICAL
                else -> ThermalStateLabel.NOMINAL
            }
        } catch (_: Throwable) {
            ThermalStateLabel.UNAVAILABLE
        }
    }

    fun computeFolderBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { if (it.isFile) sum += it.length() }
        return sum
    }

    companion object {
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format("%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format("%.2f MB", mb)
            return String.format("%.2f GB", mb / 1024.0)
        }
    }
}
