package com.example.webrtc

import android.content.Context
import android.util.Log
import com.example.data.CameraFacing
import com.example.data.VideoQuality
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

private const val WEBRTC_TAG = "WebRtcEngine"

interface WebRtcCallbacks {
    fun onLocalIceCandidate(candidate: IceCandidate)
    fun onIceConnectionStateChange(state: PeerConnection.IceConnectionState)
    fun onRemoteVideoTrack(track: VideoTrack)
    fun onError(message: String)
}

class WebRtcEngine(
    context: Context,
    private val callbacks: WebRtcCallbacks
) {
    private val appContext = context.applicationContext
    val eglBase: EglBase = EglBase.create()

    private val peerConnectionFactory: PeerConnectionFactory
    private var peerConnection: PeerConnection? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var videoSender: RtpSender? = null

    private var currentFacing: CameraFacing = CameraFacing.BACK
    private var currentQuality: VideoQuality = VideoQuality.MEDIUM
    private var remoteDescriptionSet = false
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()

    init {
        ensureFactoryInitialized(appContext)
        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)
        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    fun getLocalVideoTrack(): VideoTrack? = localVideoTrack

    fun startLocalCapture(
        facing: CameraFacing,
        quality: VideoQuality,
        enableAudio: Boolean
    ): VideoTrack? {
        currentFacing = facing
        currentQuality = quality
        stopLocalCapture()

        return try {
            val enumerator = Camera2Enumerator(appContext)
            val deviceName = pickCameraDevice(enumerator, facing)
                ?: run {
                    callbacks.onError("Không tìm thấy camera phù hợp trên thiết bị.")
                    return null
                }

            val capturer = enumerator.createCapturer(deviceName, null)
                ?: run {
                    callbacks.onError("Không thể mở camera.")
                    return null
                }

            val helper = SurfaceTextureHelper.create("FamilyCamCapture", eglBase.eglBaseContext)
            val source = peerConnectionFactory.createVideoSource(capturer.isScreencast)
            capturer.initialize(helper, appContext, source.capturerObserver)
            capturer.startCapture(quality.width, quality.height, quality.fps)

            val vTrack = peerConnectionFactory.createVideoTrack("FC_VIDEO_0", source)
            vTrack.setEnabled(true)

            videoCapturer = capturer
            surfaceTextureHelper = helper
            videoSource = source
            localVideoTrack = vTrack

            if (enableAudio) {
                enableLocalAudio(true)
            }
            vTrack
        } catch (e: Exception) {
            Log.e(WEBRTC_TAG, "Failed to start local camera capture", e)
            callbacks.onError("Không thể khởi động camera: ${e.localizedMessage ?: "Lỗi thiết bị"}")
            null
        }
    }

    fun enableLocalAudio(enable: Boolean) {
        if (!enable) {
            localAudioTrack?.setEnabled(false)
            return
        }
        try {
            if (localAudioTrack == null) {
                val aSource = peerConnectionFactory.createAudioSource(WebRtcConfig.audioConstraints())
                val aTrack = peerConnectionFactory.createAudioTrack("FC_AUDIO_0", aSource)
                audioSource = aSource
                localAudioTrack = aTrack
                peerConnection?.addTrack(aTrack, listOf("FC_STREAM"))
            }
            localAudioTrack?.setEnabled(true)
        } catch (e: Exception) {
            Log.e(WEBRTC_TAG, "Failed to enable audio track", e)
            callbacks.onError("Không thể bật micro: ${e.localizedMessage ?: "Thiếu quyền"}")
        }
    }

    fun switchCamera(onSwitched: (CameraFacing) -> Unit) {
        val capturer = videoCapturer ?: return
        val next = currentFacing.toggled()
        val enumerator = Camera2Enumerator(appContext)
        val targetName = pickCameraDevice(enumerator, next)
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                currentFacing = if (isFrontCamera) CameraFacing.FRONT else CameraFacing.BACK
                onSwitched(currentFacing)
            }

            override fun onCameraSwitchError(errorDescription: String?) {
                Log.w(WEBRTC_TAG, "Camera switch error: $errorDescription")
                callbacks.onError("Không thể đổi camera: ${errorDescription ?: "Lỗi phần cứng"}")
            }
        }, targetName)
    }

    fun applyVideoQuality(quality: VideoQuality) {
        currentQuality = quality
        try {
            videoCapturer?.changeCaptureFormat(quality.width, quality.height, quality.fps)
        } catch (e: Exception) {
            Log.w(WEBRTC_TAG, "changeCaptureFormat error: ${e.message}")
        }
        try {
            videoSender?.let { sender ->
                val params = sender.parameters
                params.encodings.forEach { encoding ->
                    encoding.maxBitrateBps = quality.maxBitrateBps
                    encoding.maxFramerate = quality.fps
                }
                sender.parameters = params
            }
        } catch (e: Exception) {
            Log.w(WEBRTC_TAG, "setParameters bitrate cap error: ${e.message}")
        }
    }

    fun createPeerConnection(attachLocalTracks: Boolean) {
        closePeerConnection()
        remoteDescriptionSet = false
        pendingRemoteCandidates.clear()

        val pc = peerConnectionFactory.createPeerConnection(
            WebRtcConfig.buildRtcConfig(),
            object : PeerConnection.Observer {
                override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}

                override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                    if (newState != null) {
                        callbacks.onIceConnectionStateChange(newState)
                    }
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) {}

                override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {}

                override fun onIceCandidate(candidate: IceCandidate?) {
                    if (candidate != null) {
                        callbacks.onLocalIceCandidate(candidate)
                    }
                }

                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}

                override fun onAddStream(stream: MediaStream?) {
                    stream?.videoTracks?.firstOrNull()?.let { callbacks.onRemoteVideoTrack(it) }
                }

                override fun onRemoveStream(stream: MediaStream?) {}

                override fun onDataChannel(channel: DataChannel?) {}

                override fun onRenegotiationNeeded() {}

                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                    val track = receiver?.track()
                    if (track is VideoTrack) {
                        callbacks.onRemoteVideoTrack(track)
                    }
                }

                override fun onTrack(transceiver: RtpTransceiver?) {
                    val track = transceiver?.receiver?.track()
                    if (track is VideoTrack) {
                        callbacks.onRemoteVideoTrack(track)
                    }
                }
            }
        ) ?: run {
            callbacks.onError("Không thể tạo kết nối WebRTC.")
            return
        }

        if (attachLocalTracks) {
            localVideoTrack?.let { vTrack ->
                videoSender = pc.addTrack(vTrack, listOf("FC_STREAM"))
                applyVideoQuality(currentQuality)
            }
            localAudioTrack?.let { aTrack ->
                pc.addTrack(aTrack, listOf("FC_STREAM"))
            }
        }
        peerConnection = pc
    }

    fun createOffer(
        includeAudio: Boolean,
        iceRestart: Boolean = false,
        onOfferCreated: (SessionDescription) -> Unit
    ) {
        val pc = peerConnection ?: return
        val constraints = WebRtcConfig.offerMediaConstraints(includeAudio).apply {
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(object : SdpObserverAdapter("createOffer") {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                pc.setLocalDescription(object : SdpObserverAdapter("setLocalOffer") {
                    override fun onSetSuccess() {
                        onOfferCreated(desc)
                    }

                    override fun onSetFailure(error: String?) {
                        callbacks.onError("Lỗi đặt SDP cục bộ: $error")
                    }
                }, desc)
            }

            override fun onCreateFailure(error: String?) {
                callbacks.onError("Lỗi tạo Offer WebRTC: $error")
            }
        }, constraints)
    }

    fun setRemoteOfferAndCreateAnswer(
        offerSdp: String,
        onAnswerCreated: (SessionDescription) -> Unit
    ) {
        val pc = peerConnection ?: return
        val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        pc.setRemoteDescription(object : SdpObserverAdapter("setRemoteOffer") {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                flushPendingRemoteCandidates()
                pc.createAnswer(object : SdpObserverAdapter("createAnswer") {
                    override fun onCreateSuccess(answer: SessionDescription?) {
                        if (answer == null) return
                        pc.setLocalDescription(object : SdpObserverAdapter("setLocalAnswer") {
                            override fun onSetSuccess() {
                                onAnswerCreated(answer)
                            }

                            override fun onSetFailure(error: String?) {
                                callbacks.onError("Lỗi đặt SDP trả lời: $error")
                            }
                        }, answer)
                    }

                    override fun onCreateFailure(error: String?) {
                        callbacks.onError("Lỗi tạo Answer WebRTC: $error")
                    }
                }, WebRtcConfig.offerMediaConstraints(includeAudio = true))
            }

            override fun onSetFailure(error: String?) {
                callbacks.onError("Lỗi nhận SDP Offer: $error")
            }
        }, offer)
    }

    fun setRemoteAnswer(answerSdp: String) {
        val pc = peerConnection ?: return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, answerSdp)
        pc.setRemoteDescription(object : SdpObserverAdapter("setRemoteAnswer") {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                flushPendingRemoteCandidates()
            }

            override fun onSetFailure(error: String?) {
                callbacks.onError("Lỗi nhận SDP Answer: $error")
            }
        }, answer)
    }

    fun addRemoteIceCandidate(candidate: IceCandidate) {
        val pc = peerConnection
        if (pc != null && remoteDescriptionSet) {
            pc.addIceCandidate(candidate)
        } else {
            pendingRemoteCandidates.add(candidate)
        }
    }

    private fun flushPendingRemoteCandidates() {
        val pc = peerConnection ?: return
        val copy = pendingRemoteCandidates.toList()
        pendingRemoteCandidates.clear()
        copy.forEach { pc.addIceCandidate(it) }
    }

    fun closePeerConnection() {
        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (e: Exception) {
            Log.w(WEBRTC_TAG, "Error closing peerConnection: ${e.message}")
        }
        peerConnection = null
        videoSender = null
        remoteDescriptionSet = false
        pendingRemoteCandidates.clear()
    }

    fun stopLocalCapture() {
        try {
            videoCapturer?.stopCapture()
        } catch (_: Exception) {
        }
        try {
            videoCapturer?.dispose()
        } catch (_: Exception) {
        }
        videoCapturer = null
        try {
            localVideoTrack?.dispose()
        } catch (_: Exception) {
        }
        localVideoTrack = null
        try {
            videoSource?.dispose()
        } catch (_: Exception) {
        }
        videoSource = null
        try {
            surfaceTextureHelper?.dispose()
        } catch (_: Exception) {
        }
        surfaceTextureHelper = null
        try {
            localAudioTrack?.dispose()
        } catch (_: Exception) {
        }
        localAudioTrack = null
        try {
            audioSource?.dispose()
        } catch (_: Exception) {
        }
        audioSource = null
    }

    fun release() {
        closePeerConnection()
        stopLocalCapture()
        try {
            peerConnectionFactory.dispose()
        } catch (_: Exception) {
        }
        try {
            eglBase.release()
        } catch (_: Exception) {
        }
    }

    private fun pickCameraDevice(
        enumerator: CameraEnumerator,
        facing: CameraFacing
    ): String? {
        val names = enumerator.deviceNames
        val targetIsFront = facing == CameraFacing.FRONT
        return names.firstOrNull { name ->
            if (targetIsFront) enumerator.isFrontFacing(name) else enumerator.isBackFacing(name)
        } ?: names.firstOrNull()
    }

    private open class SdpObserverAdapter(private val label: String) : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {
            Log.w(WEBRTC_TAG, "$label create failure: $error")
        }

        override fun onSetFailure(error: String?) {
            Log.w(WEBRTC_TAG, "$label set failure: $error")
        }
    }

    companion object {
        @Volatile
        private var initialized = false

        private fun ensureFactoryInitialized(context: Context) {
            if (initialized) return
            synchronized(this) {
                if (!initialized) {
                    val options = PeerConnectionFactory.InitializationOptions.builder(context)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                    PeerConnectionFactory.initialize(options)
                    initialized = true
                }
            }
        }
    }
}
