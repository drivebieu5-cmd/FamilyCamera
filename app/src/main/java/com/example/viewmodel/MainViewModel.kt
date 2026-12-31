package com.example.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccessLogEntry
import com.example.data.DeviceRole
import com.example.data.FamilyCameraRepository
import com.example.data.LocalDeviceSettings
import com.example.data.LocalPreferences
import com.example.data.PairedDevice
import com.example.data.UiState
import com.example.data.toFriendlyVietnameseMessage
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(
    private val repository: FamilyCameraRepository,
    private val localPrefs: LocalPreferences,
    val currentUserId: String
) : ViewModel() {

    private val _localSettings = MutableStateFlow(
        LocalDeviceSettings(
            deviceId = "",
            deviceName = LocalPreferences.defaultDeviceName(),
            pairingCode = "",
            wasCameraModeActive = false,
            preferredFacing = com.example.data.CameraFacing.BACK,
            preferredQuality = com.example.data.VideoQuality.MEDIUM,
            micOptIn = false
        )
    )
    val localSettings: StateFlow<LocalDeviceSettings> = _localSettings.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    val devicesState: StateFlow<UiState<List<PairedDevice>>> =
        repository.observeDevices(currentUserId)
            .map<List<PairedDevice>, UiState<List<PairedDevice>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(UiState.Error((firestoreError ?: error).toFriendlyVietnameseMessage()))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    val accessLogsState: StateFlow<UiState<List<AccessLogEntry>>> =
        repository.observeAccessLogs(currentUserId)
            .map<List<AccessLogEntry>, UiState<List<AccessLogEntry>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(UiState.Error((firestoreError ?: error).toFriendlyVietnameseMessage()))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    init {
        viewModelScope.launch {
            val initialized = localPrefs.ensureInitialized()
            _localSettings.value = initialized
            repository.upsertUserProfile()
        }
        viewModelScope.launch {
            localPrefs.settingsFlow.collect { settings ->
                if (settings.deviceId.isNotBlank()) {
                    _localSettings.value = settings
                }
            }
        }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    fun registerAsViewer() {
        viewModelScope.launch {
            val settings = localPrefs.ensureInitialized()
            val result = repository.upsertDevice(
                deviceId = settings.deviceId,
                deviceName = settings.deviceName,
                role = DeviceRole.VIEWER,
                online = true,
                pairingCode = settings.pairingCode,
                facing = settings.preferredFacing,
                quality = settings.preferredQuality,
                audioEnabled = false
            )
            result.onFailure { _feedbackMessage.value = it.toFriendlyVietnameseMessage() }
        }
    }

    fun renameLocalDevice(newName: String) {
        val trimmed = newName.trim().take(80)
        if (trimmed.isEmpty()) {
            _feedbackMessage.value = "Tên thiết bị không được để trống."
            return
        }
        viewModelScope.launch {
            localPrefs.updateDeviceName(trimmed)
            val deviceId = localPrefs.ensureInitialized().deviceId
            val result = repository.updateDeviceName(deviceId, trimmed)
            result.onSuccess {
                _feedbackMessage.value = "Đã cập nhật tên thiết bị thành \"$trimmed\"."
            }.onFailure {
                _feedbackMessage.value = "Đã lưu tên thiết bị trên máy này."
            }
        }
    }

    fun regeneratePairingCode() {
        viewModelScope.launch {
            val code = localPrefs.regeneratePairingCode()
            val settings = localPrefs.ensureInitialized()
            repository.upsertDevice(
                deviceId = settings.deviceId,
                deviceName = settings.deviceName,
                role = DeviceRole.CAMERA,
                online = false,
                pairingCode = code,
                facing = settings.preferredFacing,
                quality = settings.preferredQuality,
                audioEnabled = settings.micOptIn
            ).onSuccess {
                _feedbackMessage.value = "Đã tạo mã ghép nối mới: $code"
            }.onFailure {
                _feedbackMessage.value = it.toFriendlyVietnameseMessage()
            }
        }
    }

    fun trustCamera(device: PairedDevice) {
        if (device.pairingCode.isBlank()) return
        viewModelScope.launch {
            localPrefs.trustCamera(device.id, device.pairingCode)
            _feedbackMessage.value = "Đã ghi nhớ ${device.deviceName} để kết nối nhanh lần sau."
        }
    }

    fun untrustCamera(device: PairedDevice) {
        viewModelScope.launch {
            localPrefs.untrustCamera(device.id)
            _feedbackMessage.value = "Đã quên mã ghép nối của ${device.deviceName}."
        }
    }

    fun toggleDeviceAuthorization(device: PairedDevice) {
        viewModelScope.launch {
            val next = !device.authorized
            if (!next) {
                localPrefs.untrustCamera(device.id)
            }
            repository.updateDeviceAuthorization(device, next)
                .onSuccess {
                    _feedbackMessage.value = if (next) {
                        "Đã cấp lại quyền cho ${device.deviceName}."
                    } else {
                        "Đã thu hồi quyền của ${device.deviceName}."
                    }
                }
                .onFailure { _feedbackMessage.value = it.toFriendlyVietnameseMessage() }
        }
    }

    fun deleteDevice(device: PairedDevice) {
        viewModelScope.launch {
            localPrefs.untrustCamera(device.id)
            repository.deleteDevice(device.id)
                .onSuccess { _feedbackMessage.value = "Đã gỡ ${device.deviceName} khỏi tài khoản." }
                .onFailure { _feedbackMessage.value = it.toFriendlyVietnameseMessage() }
        }
    }

    fun clearAccessHistory() {
        viewModelScope.launch {
            repository.clearAccessLogs()
                .onSuccess { _feedbackMessage.value = "Đã xóa lịch sử truy cập." }
                .onFailure { _feedbackMessage.value = it.toFriendlyVietnameseMessage() }
        }
    }

    suspend fun prepareForSignOut() {
        localPrefs.clearTrustedCameras()
        val deviceId = _localSettings.value.deviceId
        if (deviceId.isNotBlank()) {
            repository.updateDeviceHeartbeat(
                deviceId = deviceId,
                online = false,
                facing = _localSettings.value.preferredFacing,
                quality = _localSettings.value.preferredQuality,
                audioEnabled = false
            )
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
