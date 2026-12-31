package com.example.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccessEventType
import com.example.data.CameraFacing
import com.example.data.DeviceRole
import com.example.data.FamilyCameraRepository
import com.example.data.LocalPreferences
import com.example.data.PairedDevice
import com.example.data.SessionStatus
import com.example.data.SignalingSession
import com.example.data.StreamConnectionState
import com.example.data.VideoQuality
import com.example.data.toFriendlyVietnameseMessage
import com.example.webrtc.WebRtcCallbacks
import com.example.webrtc.WebRtcEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.VideoTrack

data class ViewerUiState(
    val cameraDevice: PairedDevice? = null,
    val connectionState: StreamConnectionState = StreamConnectionState.CONNECTING,
    val facing: CameraFacing = CameraFacing.BACK,
    val quality: VideoQuality = VideoQuality.MEDIUM,
    val isAudioMuted: Boolean = true,
    val isCameraOnline: Boolean = true,
    val errorMessage: String? = null,
    val eglBaseContext: EglBase.Context? = null,
    val remoteVideoTrack: VideoTrack? = null
)

class ViewerSessionViewModel(
    appContext: Context,
    private val repository: FamilyCameraRepository,
    private val localPrefs: LocalPreferences,
    private val currentUserId: String,
    private val cameraDeviceId: String
) : ViewModel(), WebRtcCallbacks {

    private val context = appContext.applicationContext
    private val _uiState = MutableStateFlow(ViewerUiState())
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private var webRtcEngine: WebRtcEngine? = null
    private var deviceJob: Job? = null
    private var sessionJob: Job? = null
    private var candidateJob: Job? = null

    private var activeSessionId: String? = null
    private var viewerDeviceId: String = ""
    private var viewerDeviceName: String = ""
    private var cameraDeviceName: String = "Camera phòng"
    private var appliedOfferSdp: String? = null
    private val addedCandidateIds = mutableSetOf<String>()
    private var sessionEndedByUser = false

    init {
        startSession()
    }

    private fun startSession() {
        viewModelScope.launch {
            try {
                val settings = localPrefs.ensureInitialized()
                viewerDeviceId = settings.deviceId
                viewerDeviceName = settings.deviceName

                val engine = WebRtcEngine(context, this@ViewerSessionViewModel)
                webRtcEngine = engine
                _uiState.update {
                    it.copy(
                        eglBaseContext = engine.eglBase.eglBaseContext,
                        connectionState = StreamConnectionState.CONNECTING,
                        errorMessage = null
                    )
                }

                // Observe target camera status (online/offline, facing, quality, authorized)
                deviceJob?.cancel()
                deviceJob = launch {
                    repository.observeDevice(currentUserId, cameraDeviceId)
                        .catch { err ->
                            val isPureCancel = err is CancellationException &&
                                generateSequence(err.cause) { it.cause }.none { it !is CancellationException }
                            if (isPureCancel) throw err
                            _uiState.update { it.copy(errorMessage = err.toFriendlyVietnameseMessage()) }
                        }
                        .collect { device ->
                            if (device == null) {
                                _uiState.update {
                                    it.copy(
                                        isCameraOnline = false,
                                        connectionState = StreamConnectionState.OFFLINE,
                                        errorMessage = "Camera không còn tồn tại trong tài khoản."
                                    )
                                }
                                return@collect
                            }
                            if (!device.authorized) {
                                _uiState.update {
                                    it.copy(
                                        isCameraOnline = false,
                                        connectionState = StreamConnectionState.ERROR,
                                        errorMessage = "Thiết bị camera này đã bị thu hồi quyền truy cập."
                                    )
                                }
                                return@collect
                            }
                            cameraDeviceName = device.deviceName
                            val online = device.isRecentlyOnline()
                            _uiState.update {
                                it.copy(
                                    cameraDevice = device,
                                    isCameraOnline = online,
                                    facing = device.parsedFacing,
                                    quality = device.parsedQuality,
                                    connectionState = if (!online && it.connectionState == StreamConnectionState.CONNECTING) {
                                        StreamConnectionState.OFFLINE
                                    } else {
                                        it.connectionState
                                    }
                                )
                            }
                        }
                }

                // Create/reset WebRTC signaling session
                val result = repository.createOrResetSignalingSession(
                    cameraDeviceId = cameraDeviceId,
                    viewerDeviceId = viewerDeviceId,
                    viewerName = viewerDeviceName,
                    requestedFacing = _uiState.value.facing,
                    requestedQuality = _uiState.value.quality,
                    requestedAudio = !_uiState.value.isAudioMuted
                )

                val sessionId = result.getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            connectionState = StreamConnectionState.ERROR,
                            errorMessage = err.toFriendlyVietnameseMessage()
                        )
                    }
                    return@launch
                }
                activeSessionId = sessionId

                listenToSignalingSession(sessionId)
                listenToCameraCandidates(sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        connectionState = StreamConnectionState.ERROR,
                        errorMessage = e.localizedMessage ?: "Không thể kết nối tới camera."
                    )
                }
            }
        }
    }

    private fun listenToSignalingSession(sessionId: String) {
        sessionJob?.cancel()
        sessionJob = viewModelScope.launch {
            repository.observeSignalingSession(currentUserId, sessionId)
                .catch { err ->
                    val isPureCancel = err is CancellationException &&
                        generateSequence(err.cause) { it.cause }.none { it !is CancellationException }
                    if (isPureCancel) throw err
                    _uiState.update { it.copy(errorMessage = err.toFriendlyVietnameseMessage()) }
                }
                .collect { session ->
                    if (session == null) return@collect
                    handleSessionUpdate(session)
                }
        }
    }

    private fun handleSessionUpdate(session: SignalingSession) {
        if (session.parsedStatus == SessionStatus.ENDED && !sessionEndedByUser) {
            _uiState.update {
                it.copy(
                    connectionState = StreamConnectionState.OFFLINE,
                    errorMessage = "Camera phòng đã ngắt chia sẻ."
                )
            }
            return
        }

        val offer = session.offerSdp
        if (!offer.isNullOrBlank() && offer != appliedOfferSdp) {
            appliedOfferSdp = offer
            addedCandidateIds.clear()
            val engine = webRtcEngine ?: return
            _uiState.update { it.copy(connectionState = StreamConnectionState.CONNECTING, errorMessage = null) }
            engine.createPeerConnection(attachLocalTracks = false)
            listenToCameraCandidates(session.id)
            engine.setRemoteOfferAndCreateAnswer(offer) { answer ->
                viewModelScope.launch {
                    repository.publishAnswer(session.id, answer.description)
                }
            }
        }
    }

    private fun listenToCameraCandidates(sessionId: String) {
        candidateJob?.cancel()
        candidateJob = viewModelScope.launch {
            repository.observeIceCandidates(currentUserId, sessionId)
                .catch { err ->
                    val isPureCancel = err is CancellationException &&
                        generateSequence(err.cause) { it.cause }.none { it !is CancellationException }
                    if (isPureCancel) throw err
                }
                .collect { list ->
                    list.filter { it.parsedSenderRole == DeviceRole.CAMERA && addedCandidateIds.add(it.id) }
                        .forEach { cand ->
                            webRtcEngine?.addRemoteIceCandidate(
                                IceCandidate(cand.sdpMid, cand.sdpMLineIndex.toInt(), cand.candidate)
                            )
                        }
                }
        }
    }

    fun switchCamera() {
        val sid = activeSessionId ?: return
        val nextFacing = _uiState.value.facing.toggled()
        _uiState.update { it.copy(facing = nextFacing) }
        viewModelScope.launch {
            repository.sendRemoteControls(
                sessionId = sid,
                facing = nextFacing,
                quality = _uiState.value.quality,
                audioRequested = !_uiState.value.isAudioMuted
            ).onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.toFriendlyVietnameseMessage()) }
            }
        }
    }

    fun changeQuality(quality: VideoQuality) {
        val sid = activeSessionId ?: return
        _uiState.update { it.copy(quality = quality) }
        viewModelScope.launch {
            repository.sendRemoteControls(
                sessionId = sid,
                facing = _uiState.value.facing,
                quality = quality,
                audioRequested = !_uiState.value.isAudioMuted
            ).onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.toFriendlyVietnameseMessage()) }
            }
        }
    }

    fun toggleAudioMute() {
        val nextMuted = !_uiState.value.isAudioMuted
        _uiState.update { it.copy(isAudioMuted = nextMuted) }
        val sid = activeSessionId ?: return
        viewModelScope.launch {
            repository.sendRemoteControls(
                sessionId = sid,
                facing = _uiState.value.facing,
                quality = _uiState.value.quality,
                audioRequested = !nextMuted
            )
        }
    }

    fun retryConnection() {
        appliedOfferSdp = null
        addedCandidateIds.clear()
        sessionEndedByUser = false
        webRtcEngine?.closePeerConnection()
        val sid = activeSessionId
        if (sid != null) {
            _uiState.update {
                it.copy(
                    connectionState = StreamConnectionState.CONNECTING,
                    errorMessage = null
                )
            }
            viewModelScope.launch {
                repository.createOrResetSignalingSession(
                    cameraDeviceId = cameraDeviceId,
                    viewerDeviceId = viewerDeviceId,
                    viewerName = viewerDeviceName,
                    requestedFacing = _uiState.value.facing,
                    requestedQuality = _uiState.value.quality,
                    requestedAudio = !_uiState.value.isAudioMuted
                )
            }
        } else {
            startSession()
        }
    }

    fun disconnect(onDone: () -> Unit) {
        sessionEndedByUser = true
        val sid = activeSessionId
        viewModelScope.launch {
            if (sid != null) {
                repository.updateSessionStatus(sid, SessionStatus.ENDED)
                repository.logAccessEvent(
                    cameraDeviceId = cameraDeviceId,
                    cameraName = cameraDeviceName,
                    viewerDeviceId = viewerDeviceId,
                    viewerName = viewerDeviceName,
                    eventType = AccessEventType.REMOTE_DISCONNECT,
                    detail = "Ngắt kết nối chủ động từ điện thoại xem"
                )
            }
            cleanupWebRtc()
            onDone()
        }
    }

    override fun onLocalIceCandidate(candidate: IceCandidate) {
        val sid = activeSessionId ?: return
        viewModelScope.launch {
            repository.addIceCandidate(
                sessionId = sid,
                senderRole = DeviceRole.VIEWER,
                sdpMid = candidate.sdpMid ?: "0",
                sdpMLineIndex = candidate.sdpMLineIndex,
                candidate = candidate.sdp
            )
        }
    }

    override fun onIceConnectionStateChange(state: PeerConnection.IceConnectionState) {
        viewModelScope.launch {
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    _uiState.update {
                        it.copy(
                            connectionState = StreamConnectionState.CONNECTED,
                            errorMessage = null
                        )
                    }
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    _uiState.update {
                        it.copy(connectionState = StreamConnectionState.RECONNECTING)
                    }
                }
                PeerConnection.IceConnectionState.FAILED -> {
                    _uiState.update {
                        it.copy(
                            connectionState = StreamConnectionState.ERROR,
                            errorMessage = "Không thể xuyên NAT trực tiếp giữa 2 mạng. Hãy thử kết nối lại hoặc dùng mạng Wi-Fi ổn định."
                        )
                    }
                }
                else -> {}
            }
        }
    }

    override fun onRemoteVideoTrack(track: VideoTrack) {
        track.setEnabled(true)
        _uiState.update { it.copy(remoteVideoTrack = track) }
    }

    override fun onError(message: String) {
        _uiState.update {
            it.copy(
                connectionState = StreamConnectionState.ERROR,
                errorMessage = message
            )
        }
    }

    private fun cleanupWebRtc() {
        deviceJob?.cancel()
        sessionJob?.cancel()
        candidateJob?.cancel()
        webRtcEngine?.release()
        webRtcEngine = null
    }

    override fun onCleared() {
        super.onCleared()
        if (!sessionEndedByUser) {
            val sid = activeSessionId
            if (sid != null) {
                // Best-effort mark ended without blocking teardown
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    repository.updateSessionStatus(sid, SessionStatus.ENDED)
                }
            }
        }
        cleanupWebRtc()
    }
}
