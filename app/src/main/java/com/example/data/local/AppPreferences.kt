package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.geometry.ExportFormat
import com.example.core.geometry.QualityProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.polyforgeDataStore by preferencesDataStore(name = "polyforge_prefs")

data class UserSettings(
    val qualityProfile: QualityProfile = QualityProfile.BALANCED,
    val preferGpuWhenAvailable: Boolean = true,
    val thermalGuardEnabled: Boolean = true,
    val defaultExportFormat: ExportFormat = ExportFormat.GLB,
    val includeTextureOnExport: Boolean = true,
    val autoSmoothOnBuild: Boolean = true,
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val QUALITY = stringPreferencesKey("quality_profile")
        val PREFER_GPU = booleanPreferencesKey("prefer_gpu")
        val THERMAL_GUARD = booleanPreferencesKey("thermal_guard")
        val EXPORT_FORMAT = stringPreferencesKey("export_format")
        val INCLUDE_TEXTURE = booleanPreferencesKey("include_texture")
        val AUTO_SMOOTH = booleanPreferencesKey("auto_smooth")
    }

    val settingsFlow: Flow<UserSettings> = context.polyforgeDataStore.data.map { prefs ->
        UserSettings(
            qualityProfile = prefs[Keys.QUALITY]
                ?.let { name -> QualityProfile.entries.firstOrNull { it.name == name } }
                ?: QualityProfile.BALANCED,
            preferGpuWhenAvailable = prefs[Keys.PREFER_GPU] ?: true,
            thermalGuardEnabled = prefs[Keys.THERMAL_GUARD] ?: true,
            defaultExportFormat = prefs[Keys.EXPORT_FORMAT]
                ?.let { name -> ExportFormat.entries.firstOrNull { it.name == name } }
                ?: ExportFormat.GLB,
            includeTextureOnExport = prefs[Keys.INCLUDE_TEXTURE] ?: true,
            autoSmoothOnBuild = prefs[Keys.AUTO_SMOOTH] ?: true,
        )
    }

    suspend fun setQualityProfile(profile: QualityProfile) {
        context.polyforgeDataStore.edit { it[Keys.QUALITY] = profile.name }
    }

    suspend fun setPreferGpu(enabled: Boolean) {
        context.polyforgeDataStore.edit { it[Keys.PREFER_GPU] = enabled }
    }

    suspend fun setThermalGuard(enabled: Boolean) {
        context.polyforgeDataStore.edit { it[Keys.THERMAL_GUARD] = enabled }
    }

    suspend fun setDefaultExportFormat(format: ExportFormat) {
        context.polyforgeDataStore.edit { it[Keys.EXPORT_FORMAT] = format.name }
    }

    suspend fun setIncludeTexture(enabled: Boolean) {
        context.polyforgeDataStore.edit { it[Keys.INCLUDE_TEXTURE] = enabled }
    }

    suspend fun setAutoSmooth(enabled: Boolean) {
        context.polyforgeDataStore.edit { it[Keys.AUTO_SMOOTH] = enabled }
    }
}
