package com.example.service

import com.example.data.CameraFacing
import com.example.data.StreamConnectionState
import com.example.data.VideoQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.webrtc.EglBase
import org.webrtc.VideoTrack

data class CameraHostSnapshot(
    val isRunning: Boolean = false,
    val connectionState: StreamConnectionState = StreamConnectionState.IDLE,
    val facing: CameraFacing = CameraFacing.BACK,
    val quality: VideoQuality = VideoQuality.MEDIUM,
    val audioEnabled: Boolean = false,
    val isNetworkAvailable: Boolean = true,
    val activeViewerName: String? = null,
    val activeSessionId: String? = null,
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
    val deviceId: String = "",
    val deviceName: String = "",
    val pairingCode: String = "",
    val lastError: String? = null,
    val wakeLockActive: Boolean = false,
    val wakeLockRenewCount: Int = 0,
    val recoveryCount: Int = 0,
    val networkIpSignature: String = "",
    val eglBaseContext: EglBase.Context? = null,
    val localVideoTrack: VideoTrack? = null
)

object CameraServiceState {
    private val _state = MutableStateFlow(CameraHostSnapshot())
    val state: StateFlow<CameraHostSnapshot> = _state.asStateFlow()

    fun update(transform: (CameraHostSnapshot) -> CameraHostSnapshot) {
        _state.update(transform)
    }

    fun reset() {
        _state.value = CameraHostSnapshot()
    }
}
