package com.example.data

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.UUID

private val Context.familyCamDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "family_camera_prefs"
)

data class LocalDeviceSettings(
    val deviceId: String,
    val deviceName: String,
    val pairingCode: String,
    val wasCameraModeActive: Boolean,
    val preferredFacing: CameraFacing,
    val preferredQuality: VideoQuality,
    val micOptIn: Boolean,
    val trustedCameraPairs: Map<String, String> = emptyMap()
)

class LocalPreferences(private val context: Context) {
    private val appContext = context.applicationContext

    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val PAIRING_CODE = stringPreferencesKey("pairing_code")
        val WAS_CAMERA_ACTIVE = booleanPreferencesKey("was_camera_active")
        val PREFERRED_FACING = stringPreferencesKey("preferred_facing")
        val PREFERRED_QUALITY = stringPreferencesKey("preferred_quality")
        val MIC_OPT_IN = booleanPreferencesKey("mic_opt_in")
        val TRUSTED_CAMERAS = stringSetPreferencesKey("trusted_camera_pairs")
    }

    val settingsFlow: Flow<LocalDeviceSettings> = appContext.familyCamDataStore.data.map { prefs ->
        val rawTrusted = prefs[Keys.TRUSTED_CAMERAS].orEmpty()
        val parsedTrusted = rawTrusted.mapNotNull { entry ->
            val sep = entry.indexOf(':')
            if (sep <= 0 || sep >= entry.lastIndex) null
            else entry.substring(0, sep) to entry.substring(sep + 1)
        }.toMap()
        LocalDeviceSettings(
            deviceId = prefs[Keys.DEVICE_ID] ?: "",
            deviceName = prefs[Keys.DEVICE_NAME] ?: defaultDeviceName(),
            pairingCode = prefs[Keys.PAIRING_CODE] ?: "",
            wasCameraModeActive = prefs[Keys.WAS_CAMERA_ACTIVE] ?: false,
            preferredFacing = CameraFacing.safeValueOf(prefs[Keys.PREFERRED_FACING]),
            preferredQuality = VideoQuality.safeValueOf(prefs[Keys.PREFERRED_QUALITY]),
            micOptIn = prefs[Keys.MIC_OPT_IN] ?: false,
            trustedCameraPairs = parsedTrusted
        )
    }

    suspend fun ensureInitialized(): LocalDeviceSettings {
        val current = settingsFlow.first()
        if (current.deviceId.isNotBlank() && current.pairingCode.isNotBlank()) {
            return current
        }
        val newId = current.deviceId.ifBlank {
            "dev_" + UUID.randomUUID().toString().replace("-", "").take(12)
        }
        val newCode = current.pairingCode.ifBlank { generatePairingCode() }
        val newName = current.deviceName.ifBlank { defaultDeviceName() }
        appContext.familyCamDataStore.edit { prefs ->
            prefs[Keys.DEVICE_ID] = newId
            prefs[Keys.DEVICE_NAME] = newName
            prefs[Keys.PAIRING_CODE] = newCode
        }
        return current.copy(
            deviceId = newId,
            deviceName = newName,
            pairingCode = newCode
        )
    }

    suspend fun updateDeviceName(name: String) {
        val trimmed = name.trim().take(80)
        if (trimmed.isEmpty()) return
        appContext.familyCamDataStore.edit { it[Keys.DEVICE_NAME] = trimmed }
    }

    suspend fun regeneratePairingCode(): String {
        val code = generatePairingCode()
        appContext.familyCamDataStore.edit { it[Keys.PAIRING_CODE] = code }
        return code
    }

    suspend fun setWasCameraModeActive(active: Boolean) {
        appContext.familyCamDataStore.edit { it[Keys.WAS_CAMERA_ACTIVE] = active }
    }

    suspend fun setPreferredFacing(facing: CameraFacing) {
        appContext.familyCamDataStore.edit { it[Keys.PREFERRED_FACING] = facing.name }
    }

    suspend fun setPreferredQuality(quality: VideoQuality) {
        appContext.familyCamDataStore.edit { it[Keys.PREFERRED_QUALITY] = quality.name }
    }

    suspend fun setMicOptIn(enabled: Boolean) {
        appContext.familyCamDataStore.edit { it[Keys.MIC_OPT_IN] = enabled }
    }

    suspend fun trustCamera(cameraId: String, pairingCode: String) {
        val cleanId = cameraId.trim()
        val cleanCode = pairingCode.trim().uppercase()
        if (cleanId.isEmpty() || cleanCode.isEmpty()) return
        appContext.familyCamDataStore.edit { prefs ->
            val updated = prefs[Keys.TRUSTED_CAMERAS]
                .orEmpty()
                .filterNot { it.startsWith("$cleanId:") }
                .toMutableSet()
            updated.add("$cleanId:$cleanCode")
            prefs[Keys.TRUSTED_CAMERAS] = updated
        }
    }

    suspend fun untrustCamera(cameraId: String) {
        val cleanId = cameraId.trim()
        if (cleanId.isEmpty()) return
        appContext.familyCamDataStore.edit { prefs ->
            val updated = prefs[Keys.TRUSTED_CAMERAS]
                .orEmpty()
                .filterNot { it.startsWith("$cleanId:") }
                .toSet()
            prefs[Keys.TRUSTED_CAMERAS] = updated
        }
    }

    suspend fun clearTrustedCameras() {
        appContext.familyCamDataStore.edit { it.remove(Keys.TRUSTED_CAMERAS) }
    }

    companion object {
        private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()

        fun generatePairingCode(): String = buildString {
            repeat(6) {
                append(CODE_CHARS[random.nextInt(CODE_CHARS.length)])
            }
        }

        fun defaultDeviceName(): String {
            val manufacturer = Build.MANUFACTURER.orEmpty().trim()
            val model = Build.MODEL.orEmpty().trim()
            if (model.isBlank()) return "Thiết bị Android"
            return if (model.startsWith(manufacturer, ignoreCase = true)) {
                model
            } else {
                "$manufacturer $model".trim()
            }.take(80)
        }

        fun isXiaomiDevice(): Boolean {
            val m = Build.MANUFACTURER.orEmpty().lowercase()
            val b = Build.BRAND.orEmpty().lowercase()
            return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ||
                b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")
        }
    }
}
