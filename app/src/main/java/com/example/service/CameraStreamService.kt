package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AccessEventType
import com.example.data.CameraFacing
import com.example.data.DeviceRole
import com.example.data.FamilyCameraRepository
import com.example.data.LocalPreferences
import com.example.data.SessionStatus
import com.example.data.SignalingSession
import com.example.data.StreamConnectionState
import com.example.data.VideoQuality
import com.example.webrtc.WebRtcCallbacks
import com.example.webrtc.WebRtcEngine
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.VideoTrack

private const val SERVICE_TAG = "CameraStreamService"

class CameraStreamService : Service(), WebRtcCallbacks {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var repository: FamilyCameraRepository
    private lateinit var localPrefs: LocalPreferences
    private lateinit var connectivityManager: ConnectivityManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var webRtcEngine: WebRtcEngine? = null

    private var heartbeatJob: Job? = null
    private var wakeLockRenewJob: Job? = null
    private var signalingListJob: Job? = null
    private var candidateListJob: Job? = null
    private var reconnectJob: Job? = null

    private var activeUserId: String = ""
    private var deviceId: String = ""
    private var deviceName: String = ""
    private var pairingCode: String = ""
    private var currentFacing: CameraFacing = CameraFacing.BACK
    private var currentQuality: VideoQuality = VideoQuality.MEDIUM
    private var audioEnabled: Boolean = false
    private var isNetworkAvailable: Boolean = true

    private var activeSessionId: String? = null
    private var activeViewerName: String? = null
    private var appliedAnswerSdp: String? = null
    private val addedCandidateIds = mutableSetOf<String>()

    private var lastWakeLockRenewMs: Long = 0L
    private var wakeLockRenewCount: Int = 0
    private var recoveryCount: Int = 0
    private var reconnectAttempt: Int = 0
    private var lastSessionHealthyMs: Long = 0L
    private var lastNetworkHandle: String = ""
    private var lastIpSignature: String = ""

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            serviceScope.launch {
                val handle = network.toString()
                val ipSig = readCurrentIpSignature(network)
                val wasOffline = !isNetworkAvailable
                val networkChanged = lastNetworkHandle.isNotEmpty() && lastNetworkHandle != handle
                val ipChanged = lastIpSignature.isNotEmpty() && ipSig.isNotEmpty() && lastIpSignature != ipSig

                isNetworkAvailable = true
                lastNetworkHandle = handle
                if (ipSig.isNotEmpty()) lastIpSignature = ipSig

                CameraServiceState.update {
                    it.copy(
                        isNetworkAvailable = true,
                        networkIpSignature = ipSig
                    )
                }

                if (webRtcEngine != null && (wasOffline || networkChanged || ipChanged)) {
                    val reason = when {
                        wasOffline -> "Đã có mạng trở lại"
                        ipChanged -> "Phát hiện đổi IP Wi-Fi/mạng"
                        else -> "Phát hiện chuyển đổi mạng"
                    }
                    handleNetworkRestored(reason = reason, forceRebuild = networkChanged || ipChanged)
                }
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            serviceScope.launch {
                val newSig = extractIpSignature(linkProperties)
                if (newSig.isBlank()) return@launch
                val ipChanged = lastIpSignature.isNotEmpty() && lastIpSignature != newSig
                lastIpSignature = newSig
                lastNetworkHandle = network.toString()
                CameraServiceState.update { it.copy(networkIpSignature = newSig) }

                if (ipChanged && webRtcEngine != null) {
                    handleNetworkRestored(
                        reason = "Phát hiện đổi IP Wi-Fi ($newSig)",
                        forceRebuild = true
                    )
                }
            }
        }

        override fun onLost(network: Network) {
            serviceScope.launch {
                isNetworkAvailable = checkCurrentNetwork()
                if (!isNetworkAvailable) {
                    reconnectJob?.cancel()
                    CameraServiceState.update {
                        it.copy(
                            isNetworkAvailable = false,
                            connectionState = StreamConnectionState.OFFLINE
                        )
                    }
                    updateNotification("Mất kết nối mạng — đang chờ tự kết nối lại")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = FamilyCameraRepository(applicationContext)
        localPrefs = LocalPreferences(applicationContext)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        createNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSharingAndSelf()
                return START_NOT_STICKY
            }
            ACTION_SWITCH_CAMERA -> {
                switchCamera()
                return START_STICKY
            }
            ACTION_SET_QUALITY -> {
                val q = VideoQuality.safeValueOf(intent.getStringExtra(EXTRA_QUALITY))
                setQuality(q)
                return START_STICKY
            }
            ACTION_SET_AUDIO -> {
                val enable = intent.getBooleanExtra(EXTRA_AUDIO, false)
                setAudioEnabled(enable)
                return START_STICKY
            }
            ACTION_START, null -> {
                startSharing()
                return START_STICKY
            }
        }
        return START_STICKY
    }

    private fun startSharing() {
        if (webRtcEngine != null) return

        val hasCameraPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCameraPerm) {
            CameraServiceState.update {
                it.copy(
                    isRunning = false,
                    connectionState = StreamConnectionState.ERROR,
                    lastError = "Chưa có quyền truy cập Camera. Vui lòng cấp quyền trước khi bật."
                )
            }
            stopSelf()
            return
        }

        val user = Firebase.auth.currentUser
        if (user == null) {
            CameraServiceState.update {
                it.copy(
                    isRunning = false,
                    connectionState = StreamConnectionState.ERROR,
                    lastError = "Chưa đăng nhập tài khoản Google."
                )
            }
            stopSelf()
            return
        }
        activeUserId = user.uid

        // Start foreground immediately with compliant CAMERA type so Android always shows active indicator
        promoteToForeground(includeMic = false, statusText = "Đang khởi động camera phòng...")

        serviceScope.launch {
            try {
                val settings = localPrefs.ensureInitialized()
                deviceId = settings.deviceId
                deviceName = settings.deviceName
                pairingCode = settings.pairingCode
                currentFacing = settings.preferredFacing
                currentQuality = settings.preferredQuality

                val hasMicPerm = ContextCompat.checkSelfPermission(
                    this@CameraStreamService,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                audioEnabled = settings.micOptIn && hasMicPerm
                if (audioEnabled) {
                    promoteToForeground(includeMic = true, statusText = "Đang chờ kết nối xem...")
                }

                isNetworkAvailable = checkCurrentNetwork()
                lastNetworkHandle = connectivityManager.activeNetwork?.toString().orEmpty()
                lastIpSignature = readCurrentIpSignature(connectivityManager.activeNetwork)
                val (battery, charging) = readBatteryStatus()

                renewWakeLock(isInitial = true)
                startWakeLockRenewalLoop()
                registerNetworkMonitor()

                val engine = WebRtcEngine(this@CameraStreamService, this@CameraStreamService)
                webRtcEngine = engine
                val localTrack = engine.startLocalCapture(currentFacing, currentQuality, audioEnabled)

                localPrefs.setWasCameraModeActive(true)

                CameraServiceState.update {
                    it.copy(
                        isRunning = true,
                        connectionState = if (isNetworkAvailable) {
                            StreamConnectionState.WAITING_VIEWER
                        } else {
                            StreamConnectionState.OFFLINE
                        },
                        facing = currentFacing,
                        quality = currentQuality,
                        audioEnabled = audioEnabled,
                        isNetworkAvailable = isNetworkAvailable,
                        batteryPercent = battery,
                        isCharging = charging,
                        deviceId = deviceId,
                        deviceName = deviceName,
                        pairingCode = pairingCode,
                        lastError = null,
                        wakeLockActive = wakeLock?.isHeld == true,
                        wakeLockRenewCount = wakeLockRenewCount,
                        recoveryCount = recoveryCount,
                        networkIpSignature = lastIpSignature,
                        eglBaseContext = engine.eglBase.eglBaseContext,
                        localVideoTrack = localTrack
                    )
                }

                updateNotification("Đang chờ kết nối từ điện thoại xem • Mã: $pairingCode")

                repository.upsertDevice(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    role = DeviceRole.CAMERA,
                    online = true,
                    pairingCode = pairingCode,
                    facing = currentFacing,
                    quality = currentQuality,
                    audioEnabled = audioEnabled,
                    batteryPercent = battery,
                    charging = charging
                )
                repository.logAccessEvent(
                    cameraDeviceId = deviceId,
                    cameraName = deviceName,
                    eventType = AccessEventType.CAMERA_STARTED,
                    detail = "Bắt đầu chia sẻ ${currentFacing.labelVi} (${currentQuality.shortLabel})"
                )

                startHeartbeatLoop()
                startListeningForSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(SERVICE_TAG, "Error starting CameraStreamService", e)
                CameraServiceState.update {
                    it.copy(
                        isRunning = false,
                        connectionState = StreamConnectionState.ERROR,
                        lastError = e.localizedMessage ?: "Không thể khởi động dịch vụ camera."
                    )
                }
                stopSharingAndSelf()
            }
        }
    }

    private fun startListeningForSessions() {
        signalingListJob?.cancel()
        signalingListJob = serviceScope.launch {
            repository.observeIncomingSessionsForCamera(activeUserId, deviceId)
                .catch { error ->
                    val isPureCancel = error is CancellationException &&
                        generateSequence(error.cause) { it.cause }.none { it !is CancellationException }
                    if (isPureCancel) throw error
                    Log.w(SERVICE_TAG, "Signaling listener error: ${error.message}")
                    CameraServiceState.update { it.copy(lastError = "Lỗi đồng bộ tín hiệu WebRTC") }
                }
                .collect { sessions ->
                    handleSignalingUpdates(sessions)
                }
        }
    }

    private fun handleSignalingUpdates(sessions: List<SignalingSession>) {
        val activeOrWaiting = sessions
            .filter { it.parsedStatus != SessionStatus.ENDED }
            .maxByOrNull { it.updatedAt?.toDate()?.time ?: 0L }

        if (activeOrWaiting == null) {
            if (activeSessionId != null) {
                closeCurrentViewerSession(logDisconnect = false)
            }
            return
        }

        // Start a brand-new WebRTC Offer when a viewer requests a WAITING session
        if (activeOrWaiting.parsedStatus == SessionStatus.WAITING &&
            (activeSessionId != activeOrWaiting.id || activeOrWaiting.offerSdp.isNullOrBlank())
        ) {
            startOfferForSession(activeOrWaiting)
            return
        }

        if (activeOrWaiting.id == activeSessionId) {
            // Apply remote Answer SDP once received
            val answer = activeOrWaiting.answerSdp
            if (!answer.isNullOrBlank() && answer != appliedAnswerSdp) {
                appliedAnswerSdp = answer
                webRtcEngine?.setRemoteAnswer(answer)
            }

            // Apply remote control requests (switch front/back, change quality)
            if (activeOrWaiting.parsedFacing != currentFacing) {
                switchCamera(notifyByViewer = true)
            }
            if (activeOrWaiting.parsedQuality != currentQuality) {
                setQuality(activeOrWaiting.parsedQuality, notifyByViewer = true)
            }
        }
    }

    private fun startOfferForSession(session: SignalingSession) {
        val engine = webRtcEngine ?: return
        candidateListJob?.cancel()
        addedCandidateIds.clear()
        appliedAnswerSdp = null

        activeSessionId = session.id
        activeViewerName = session.viewerName
        lastSessionHealthyMs = System.currentTimeMillis()
        reconnectAttempt = 0

        // Align initial quality if viewer asked for something specific
        if (session.parsedQuality != currentQuality) {
            currentQuality = session.parsedQuality
            engine.applyVideoQuality(currentQuality)
        }

        CameraServiceState.update {
            it.copy(
                activeSessionId = session.id,
                activeViewerName = session.viewerName,
                quality = currentQuality,
                connectionState = StreamConnectionState.CONNECTING
            )
        }
        updateNotification("Đang kết nối với ${session.viewerName}...")

        engine.createPeerConnection(attachLocalTracks = true)
        listenForViewerCandidates(session.id)

        engine.createOffer(includeAudio = audioEnabled) { sdp ->
            serviceScope.launch {
                repository.publishOffer(session.id, sdp.description)
                repository.logAccessEvent(
                    cameraDeviceId = deviceId,
                    cameraName = deviceName,
                    viewerDeviceId = session.viewerDeviceId,
                    viewerName = session.viewerName,
                    eventType = AccessEventType.VIEW_STARTED,
                    detail = "Kết nối xem trực tiếp mã hóa WebRTC"
                )
            }
        }
    }

    private fun listenForViewerCandidates(sessionId: String) {
        candidateListJob?.cancel()
        candidateListJob = serviceScope.launch {
            repository.observeIceCandidates(activeUserId, sessionId)
                .catch { error ->
                    val isPureCancel = error is CancellationException &&
                        generateSequence(error.cause) { it.cause }.none { it !is CancellationException }
                    if (isPureCancel) throw error
                    Log.w(SERVICE_TAG, "ICE listener error: ${error.message}")
                }
                .collect { candidates ->
                    candidates
                        .filter { it.parsedSenderRole == DeviceRole.VIEWER && addedCandidateIds.add(it.id) }
                        .forEach { model ->
                            webRtcEngine?.addRemoteIceCandidate(
                                IceCandidate(model.sdpMid, model.sdpMLineIndex.toInt(), model.candidate)
                            )
                        }
                }
        }
    }

    private fun closeCurrentViewerSession(logDisconnect: Boolean) {
        val endedViewer = activeViewerName
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        candidateListJob?.cancel()
        candidateListJob = null
        addedCandidateIds.clear()
        appliedAnswerSdp = null
        activeSessionId = null
        activeViewerName = null

        webRtcEngine?.closePeerConnection()
        CameraServiceState.update {
            it.copy(
                activeSessionId = null,
                activeViewerName = null,
                connectionState = if (isNetworkAvailable) {
                    StreamConnectionState.WAITING_VIEWER
                } else {
                    StreamConnectionState.OFFLINE
                }
            )
        }
        updateNotification("Đang chờ kết nối từ điện thoại xem • Mã: $pairingCode")

        if (logDisconnect && !endedViewer.isNullOrBlank()) {
            serviceScope.launch {
                repository.logAccessEvent(
                    cameraDeviceId = deviceId,
                    cameraName = deviceName,
                    viewerName = endedViewer,
                    eventType = AccessEventType.VIEW_ENDED,
                    detail = "Đã kết thúc phiên xem từ xa"
                )
            }
        }
    }

    private fun handleNetworkRestored(reason: String, forceRebuild: Boolean) {
        updateNotification("$reason — đang tự khôi phục kết nối...")
        ensureWakeLockFresh()
        // Refresh signaling listener so Firestore re-syncs immediately after IP/Wi-Fi drop
        if (activeUserId.isNotBlank() && deviceId.isNotBlank()) {
            startListeningForSessions()
        }

        val sessionId = activeSessionId
        if (sessionId != null) {
            if (forceRebuild) {
                rebuildWebRtcSessionForRecovery(sessionId, reason)
            } else {
                scheduleRecovery(reason = reason, forceRebuildNext = false)
            }
        } else {
            CameraServiceState.update {
                it.copy(connectionState = StreamConnectionState.WAITING_VIEWER)
            }
            updateNotification("Đang chờ kết nối từ điện thoại xem • Mã: $pairingCode")
        }

        serviceScope.launch {
            val (battery, charging) = readBatteryStatus()
            repository.updateDeviceHeartbeat(
                deviceId = deviceId,
                online = true,
                facing = currentFacing,
                quality = currentQuality,
                audioEnabled = audioEnabled,
                batteryPercent = battery,
                charging = charging
            )
        }
    }

    private fun rebuildWebRtcSessionForRecovery(sessionId: String, reason: String) {
        val engine = webRtcEngine ?: return
        if (!isNetworkAvailable || activeUserId.isBlank()) return

        serviceScope.launch {
            try {
                recoveryCount++
                lastSessionHealthyMs = System.currentTimeMillis()
                CameraServiceState.update {
                    it.copy(
                        connectionState = StreamConnectionState.RECONNECTING,
                        recoveryCount = recoveryCount
                    )
                }
                updateNotification("Đang tạo lại phiên WebRTC (lần #$recoveryCount)...")

                candidateListJob?.cancel()
                addedCandidateIds.clear()
                appliedAnswerSdp = null
                repository.clearCandidates(activeUserId, sessionId)

                engine.createPeerConnection(attachLocalTracks = true)
                listenForViewerCandidates(sessionId)

                engine.createOffer(includeAudio = audioEnabled, iceRestart = true) { sdp ->
                    serviceScope.launch {
                        repository.publishOffer(sessionId, sdp.description)
                        repository.logAccessEvent(
                            cameraDeviceId = deviceId,
                            cameraName = deviceName,
                            viewerName = activeViewerName,
                            eventType = AccessEventType.RECONNECTED,
                            detail = "$reason — đã tạo phiên WebRTC mới"
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SERVICE_TAG, "Full WebRTC rebuild failed: ${e.message}")
                scheduleRecovery(reason = "Thử lại sau lỗi phục hồi", forceRebuildNext = true)
            }
        }
    }

    private fun switchCamera(notifyByViewer: Boolean = false) {
        val engine = webRtcEngine ?: return
        engine.switchCamera { newFacing ->
            serviceScope.launch {
                currentFacing = newFacing
                localPrefs.setPreferredFacing(newFacing)
                CameraServiceState.update { it.copy(facing = newFacing) }
                val (battery, charging) = readBatteryStatus()
                repository.updateDeviceHeartbeat(
                    deviceId = deviceId,
                    online = true,
                    facing = newFacing,
                    quality = currentQuality,
                    audioEnabled = audioEnabled,
                    batteryPercent = battery,
                    charging = charging
                )
                repository.logAccessEvent(
                    cameraDeviceId = deviceId,
                    cameraName = deviceName,
                    viewerName = if (notifyByViewer) activeViewerName else null,
                    eventType = AccessEventType.CAMERA_SWITCHED,
                    detail = if (notifyByViewer) {
                        "Chuyển sang ${newFacing.labelVi} (từ điện thoại xem)"
                    } else {
                        "Chuyển sang ${newFacing.labelVi}"
                    }
                )
            }
        }
    }

    private fun setQuality(quality: VideoQuality, notifyByViewer: Boolean = false) {
        if (currentQuality == quality) return
        currentQuality = quality
        webRtcEngine?.applyVideoQuality(quality)
        CameraServiceState.update { it.copy(quality = quality) }
        serviceScope.launch {
            localPrefs.setPreferredQuality(quality)
            val (battery, charging) = readBatteryStatus()
            repository.updateDeviceHeartbeat(
                deviceId = deviceId,
                online = true,
                facing = currentFacing,
                quality = quality,
                audioEnabled = audioEnabled,
                batteryPercent = battery,
                charging = charging
            )
            repository.logAccessEvent(
                cameraDeviceId = deviceId,
                cameraName = deviceName,
                viewerName = if (notifyByViewer) activeViewerName else null,
                eventType = AccessEventType.QUALITY_CHANGED,
                detail = "Chất lượng video đổi sang ${quality.labelVi} (${quality.shortLabel})"
            )
        }
    }

    private fun setAudioEnabled(enable: Boolean) {
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (enable && !hasMicPerm) {
            CameraServiceState.update {
                it.copy(lastError = "Chưa có quyền Micro. Chỉ bật micro khi bạn cho phép.")
            }
            return
        }
        audioEnabled = enable
        if (enable) {
            promoteToForeground(includeMic = true, statusText = currentNotificationText())
        } else {
            promoteToForeground(includeMic = false, statusText = currentNotificationText())
        }
        webRtcEngine?.enableLocalAudio(enable)
        CameraServiceState.update { it.copy(audioEnabled = enable) }
        serviceScope.launch {
            localPrefs.setMicOptIn(enable)
            val (battery, charging) = readBatteryStatus()
            repository.updateDeviceHeartbeat(
                deviceId = deviceId,
                online = true,
                facing = currentFacing,
                quality = currentQuality,
                audioEnabled = audioEnabled,
                batteryPercent = battery,
                charging = charging
            )
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = serviceScope.launch {
            while (isActive) {
                delay(25_000L)
                // Watchdog 1: verify WakeLock is still held and renew proactively
                ensureWakeLockFresh()

                // Watchdog 2: detect silent Wi-Fi IP changes even without callback
                val currentNet = connectivityManager.activeNetwork
                val netAvailable = checkCurrentNetwork()
                val ipSig = readCurrentIpSignature(currentNet)
                if (netAvailable && !isNetworkAvailable) {
                    isNetworkAvailable = true
                    lastNetworkHandle = currentNet?.toString().orEmpty()
                    if (ipSig.isNotEmpty()) lastIpSignature = ipSig
                    CameraServiceState.update {
                        it.copy(isNetworkAvailable = true, networkIpSignature = ipSig)
                    }
                    handleNetworkRestored(reason = "Watchdog phát hiện mạng trở lại", forceRebuild = true)
                } else if (netAvailable && ipSig.isNotEmpty() && lastIpSignature.isNotEmpty() && ipSig != lastIpSignature) {
                    lastIpSignature = ipSig
                    CameraServiceState.update { it.copy(networkIpSignature = ipSig) }
                    handleNetworkRestored(reason = "Watchdog phát hiện đổi IP Wi-Fi", forceRebuild = true)
                }

                // Watchdog 3: recover stuck CONNECTING / RECONNECTING sessions after 45 seconds
                val sid = activeSessionId
                val snapState = CameraServiceState.state.value.connectionState
                val stuckDurationMs = System.currentTimeMillis() - lastSessionHealthyMs
                if (sid != null && netAvailable &&
                    (snapState == StreamConnectionState.CONNECTING || snapState == StreamConnectionState.RECONNECTING) &&
                    stuckDurationMs > STUCK_SESSION_TIMEOUT_MS
                ) {
                    rebuildWebRtcSessionForRecovery(sid, "Tự tạo lại phiên WebRTC bị treo")
                }

                if (activeUserId.isNotBlank() && deviceId.isNotBlank()) {
                    val (battery, charging) = readBatteryStatus()
                    CameraServiceState.update {
                        it.copy(
                            batteryPercent = battery,
                            isCharging = charging,
                            wakeLockActive = wakeLock?.isHeld == true,
                            wakeLockRenewCount = wakeLockRenewCount,
                            recoveryCount = recoveryCount
                        )
                    }
                    repository.updateDeviceHeartbeat(
                        deviceId = deviceId,
                        online = true,
                        facing = currentFacing,
                        quality = currentQuality,
                        audioEnabled = audioEnabled,
                        batteryPercent = battery,
                        charging = charging
                    )
                }
            }
        }
    }

    private fun startWakeLockRenewalLoop() {
        wakeLockRenewJob?.cancel()
        wakeLockRenewJob = serviceScope.launch {
            while (isActive) {
                delay(WAKELOCK_RENEW_INTERVAL_MS)
                renewWakeLock(isInitial = false)
            }
        }
    }

    override fun onLocalIceCandidate(candidate: IceCandidate) {
        val sessionId = activeSessionId ?: return
        serviceScope.launch {
            repository.addIceCandidate(
                sessionId = sessionId,
                senderRole = DeviceRole.CAMERA,
                sdpMid = candidate.sdpMid ?: "0",
                sdpMLineIndex = candidate.sdpMLineIndex,
                candidate = candidate.sdp
            )
        }
    }

    override fun onIceConnectionStateChange(state: PeerConnection.IceConnectionState) {
        serviceScope.launch {
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    reconnectJob?.cancel()
                    reconnectAttempt = 0
                    lastSessionHealthyMs = System.currentTimeMillis()
                    CameraServiceState.update {
                        it.copy(connectionState = StreamConnectionState.CONNECTED, lastError = null)
                    }
                    updateNotification("Đang phát cho ${activeViewerName ?: "người xem"}")
                    activeSessionId?.let { sid ->
                        repository.updateSessionStatus(sid, SessionStatus.CONNECTED)
                    }
                }
                PeerConnection.IceConnectionState.DISCONNECTED,
                PeerConnection.IceConnectionState.FAILED -> {
                    CameraServiceState.update {
                        it.copy(connectionState = StreamConnectionState.RECONNECTING)
                    }
                    updateNotification("Kết nối yếu — đang tự kết nối lại...")
                    val forceFullRebuild = state == PeerConnection.IceConnectionState.FAILED
                    scheduleRecovery(
                        reason = "Mạng gián đoạn (ICE ${state.name})",
                        forceRebuildNext = forceFullRebuild
                    )
                }
                PeerConnection.IceConnectionState.CLOSED -> {
                    if (activeSessionId != null) {
                        closeCurrentViewerSession(logDisconnect = true)
                    }
                }
                else -> {}
            }
        }
    }

    private fun scheduleRecovery(reason: String, forceRebuildNext: Boolean) {
        reconnectJob?.cancel()
        reconnectJob = serviceScope.launch {
            val attempt = ++reconnectAttempt
            val backoffMs = computeBackoffMillis(attempt)
            Log.i(SERVICE_TAG, "Scheduling recovery #$attempt in ${backoffMs}ms ($reason)")
            delay(backoffMs)
            val sid = activeSessionId ?: return@launch
            if (!isNetworkAvailable) return@launch

            if (forceRebuildNext || attempt >= 3) {
                rebuildWebRtcSessionForRecovery(sid, "$reason (lần thử #$attempt)")
            } else {
                recoveryCount++
                CameraServiceState.update { it.copy(recoveryCount = recoveryCount) }
                webRtcEngine?.createOffer(includeAudio = audioEnabled, iceRestart = true) { sdp ->
                    serviceScope.launch {
                        repository.publishOffer(sid, sdp.description)
                    }
                }
            }
        }
    }

    private fun computeBackoffMillis(attempt: Int): Long = when (attempt) {
        1 -> 3_000L
        2 -> 6_000L
        3 -> 12_000L
        4 -> 25_000L
        5 -> 45_000L
        else -> 60_000L
    }

    override fun onRemoteVideoTrack(track: VideoTrack) {
        // Camera host only publishes video
    }

    override fun onError(message: String) {
        serviceScope.launch {
            CameraServiceState.update { it.copy(lastError = message) }
        }
    }

    private fun stopSharingAndSelf() {
        val lastSession = activeSessionId
        val lastDeviceId = deviceId
        val lastDeviceName = deviceName
        val lastUid = activeUserId

        heartbeatJob?.cancel()
        wakeLockRenewJob?.cancel()
        signalingListJob?.cancel()
        candidateListJob?.cancel()
        reconnectJob?.cancel()

        unregisterNetworkMonitor()
        releaseWakeLock()

        webRtcEngine?.release()
        webRtcEngine = null
        CameraServiceState.reset()

        serviceScope.launch {
            try {
                localPrefs.setWasCameraModeActive(false)
                if (lastUid.isNotBlank() && lastDeviceId.isNotBlank()) {
                    if (lastSession != null) {
                        repository.updateSessionStatus(lastSession, SessionStatus.ENDED)
                    }
                    val (battery, charging) = readBatteryStatus()
                    repository.updateDeviceHeartbeat(
                        deviceId = lastDeviceId,
                        online = false,
                        facing = currentFacing,
                        quality = currentQuality,
                        audioEnabled = false,
                        batteryPercent = battery,
                        charging = charging
                    )
                    repository.logAccessEvent(
                        cameraDeviceId = lastDeviceId,
                        cameraName = lastDeviceName.ifBlank { "Camera phòng" },
                        eventType = AccessEventType.CAMERA_STOPPED,
                        detail = "Người dùng đã dừng chia sẻ camera"
                    )
                }
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun promoteToForeground(includeMic: Boolean, statusText: String) {
        val notification = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && includeMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun currentNotificationText(): String =
        if (!activeViewerName.isNullOrBlank()) {
            "Đang phát cho $activeViewerName"
        } else {
            "Đang chờ kết nối từ điện thoại xem • Mã: $pairingCode"
        }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, CameraStreamService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val switchIntent = Intent(this, CameraStreamService::class.java).apply {
            action = ACTION_SWITCH_CAMERA
        }
        val switchPending = PendingIntent.getService(
            this,
            2,
            switchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Family Camera đang hoạt động")
            .setContentText(statusText)
            .setSubText("Đã mã hóa WebRTC")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_rotate,
                getString(R.string.action_switch_camera),
                switchPending
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_stop_camera),
                stopPending
            )
            .build()
    }

    private fun readBatteryStatus(): Pair<Int?, Boolean> {
        return try {
            val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else null
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            pct to isCharging
        } catch (_: Exception) {
            null to false
        }
    }

    private fun checkCurrentNetwork(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun readCurrentIpSignature(network: Network?): String {
        val target = network ?: return ""
        return try {
            val lp = connectivityManager.getLinkProperties(target) ?: return ""
            extractIpSignature(lp)
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractIpSignature(linkProperties: LinkProperties): String =
        linkProperties.linkAddresses
            .mapNotNull { it.address }
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            .mapNotNull { it.hostAddress }
            .sorted()
            .joinToString(",")

    private fun registerNetworkMonitor() {
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
        } catch (e: Exception) {
            Log.w(SERVICE_TAG, "registerNetworkCallback failed: ${e.message}")
        }
    }

    private fun unregisterNetworkMonitor() {
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
    }

    private fun ensureWakeLockFresh() {
        val held = wakeLock?.isHeld == true
        val elapsed = System.currentTimeMillis() - lastWakeLockRenewMs
        if (!held || elapsed >= WAKELOCK_RENEW_INTERVAL_MS) {
            renewWakeLock(isInitial = false)
        }
    }

    private fun renewWakeLock(isInitial: Boolean) {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val lock = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "FamilyCamera::StreamWakeLock"
            ).apply {
                setReferenceCounted(false)
            }.also { wakeLock = it }

            // Bounded 2-hour lease, renewed automatically every 45 minutes for multi-month stability
            lock.acquire(WAKELOCK_LEASE_MS)
            lastWakeLockRenewMs = System.currentTimeMillis()
            if (!isInitial) {
                wakeLockRenewCount++
                Log.i(SERVICE_TAG, "WakeLock renewed (#$wakeLockRenewCount)")
            }
            CameraServiceState.update {
                it.copy(
                    wakeLockActive = lock.isHeld,
                    wakeLockRenewCount = wakeLockRenewCount
                )
            }
        } catch (e: Exception) {
            Log.w(SERVICE_TAG, "renewWakeLock failed: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        lastWakeLockRenewMs = 0L
    }

    override fun onDestroy() {
        super.onDestroy()
        heartbeatJob?.cancel()
        wakeLockRenewJob?.cancel()
        signalingListJob?.cancel()
        candidateListJob?.cancel()
        reconnectJob?.cancel()
        unregisterNetworkMonitor()
        releaseWakeLock()
        webRtcEngine?.release()
        webRtcEngine = null
        CameraServiceState.reset()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "family_camera_foreground"
        const val NOTIFICATION_ID = 1001

        private const val WAKELOCK_LEASE_MS = 2 * 60 * 60 * 1000L // 2-hour bounded lease
        private const val WAKELOCK_RENEW_INTERVAL_MS = 45 * 60 * 1000L // renew every 45 minutes
        private const val STUCK_SESSION_TIMEOUT_MS = 45_000L // rebuild stuck WebRTC session after 45s

        const val ACTION_START = "com.example.action.START_CAMERA"
        const val ACTION_STOP = "com.example.action.STOP_CAMERA"
        const val ACTION_SWITCH_CAMERA = "com.example.action.SWITCH_CAMERA"
        const val ACTION_SET_QUALITY = "com.example.action.SET_QUALITY"
        const val ACTION_SET_AUDIO = "com.example.action.SET_AUDIO"

        const val EXTRA_QUALITY = "extra_quality"
        const val EXTRA_AUDIO = "extra_audio"

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_channel_camera),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_channel_camera_desc)
                    setShowBadge(true)
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, CameraStreamService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CameraStreamService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun switchCamera(context: Context) {
            val intent = Intent(context, CameraStreamService::class.java).apply {
                action = ACTION_SWITCH_CAMERA
            }
            context.startService(intent)
        }

        fun setQuality(context: Context, quality: VideoQuality) {
            val intent = Intent(context, CameraStreamService::class.java).apply {
                action = ACTION_SET_QUALITY
                putExtra(EXTRA_QUALITY, quality.name)
            }
            context.startService(intent)
        }

        fun setAudio(context: Context, enabled: Boolean) {
            val intent = Intent(context, CameraStreamService::class.java).apply {
                action = ACTION_SET_AUDIO
                putExtra(EXTRA_AUDIO, enabled)
            }
            context.startService(intent)
        }
    }
}
