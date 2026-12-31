package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class DeviceRole {
    CAMERA,
    VIEWER;

    companion object {
        fun safeValueOf(raw: String?): DeviceRole =
            entries.firstOrNull { it.name == raw } ?: CAMERA
    }
}

enum class CameraFacing(val labelVi: String) {
    BACK("Camera sau"),
    FRONT("Camera trước");

    fun toggled(): CameraFacing = if (this == BACK) FRONT else BACK

    companion object {
        fun safeValueOf(raw: String?): CameraFacing =
            entries.firstOrNull { it.name == raw } ?: BACK
    }
}

enum class VideoQuality(
    val labelVi: String,
    val shortLabel: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val maxBitrateBps: Int
) {
    LOW("Tiết kiệm", "360p", 640, 360, 15, 450_000),
    MEDIUM("Cân bằng", "480p", 854, 480, 24, 900_000),
    HIGH("Rõ nét", "720p", 1280, 720, 30, 1_800_000);

    companion object {
        fun safeValueOf(raw: String?): VideoQuality =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class SessionStatus {
    WAITING,
    OFFERING,
    ANSWERED,
    CONNECTED,
    ENDED;

    companion object {
        fun safeValueOf(raw: String?): SessionStatus =
            entries.firstOrNull { it.name == raw } ?: ENDED
    }
}

enum class AccessEventType(val labelVi: String, val category: LogCategory) {
    CAMERA_STARTED("Bật camera phòng", LogCategory.SESSION),
    CAMERA_STOPPED("Dừng camera phòng", LogCategory.SESSION),
    VIEW_STARTED("Bắt đầu xem từ xa", LogCategory.SESSION),
    VIEW_ENDED("Kết thúc phiên xem", LogCategory.SESSION),
    CAMERA_SWITCHED("Chuyển camera trước/sau", LogCategory.CONTROL),
    QUALITY_CHANGED("Đổi chất lượng video", LogCategory.CONTROL),
    REMOTE_DISCONNECT("Ngắt kết nối từ xa", LogCategory.CONTROL),
    DEVICE_REVOKED("Thu hồi quyền thiết bị", LogCategory.SECURITY),
    DEVICE_AUTHORIZED("Cấp lại quyền thiết bị", LogCategory.SECURITY),
    RECONNECTED("Tự kết nối lại mạng", LogCategory.SESSION);

    companion object {
        fun safeValueOf(raw: String?): AccessEventType =
            entries.firstOrNull { it.name == raw } ?: VIEW_STARTED
    }
}

enum class LogCategory(val labelVi: String) {
    ALL("Tất cả"),
    SESSION("Phát / Xem"),
    CONTROL("Điều khiển"),
    SECURITY("Bảo mật")
}

enum class StreamConnectionState(val labelVi: String) {
    IDLE("Chưa bật"),
    STARTING("Đang khởi động camera..."),
    WAITING_VIEWER("Đang chờ kết nối xem"),
    CONNECTING("Đang thiết lập kết nối mã hóa..."),
    CONNECTED("Đang truyền trực tiếp"),
    RECONNECTING("Đang tự kết nối lại..."),
    OFFLINE("Mất kết nối mạng"),
    ERROR("Lỗi kết nối")
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PairedDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val role: String = DeviceRole.CAMERA.name,
    val online: Boolean = false,
    val authorized: Boolean = true,
    val pairingCode: String = "",
    val facing: String = CameraFacing.BACK.name,
    val quality: String = VideoQuality.MEDIUM.name,
    val audioEnabled: Boolean = false,
    val batteryPercent: Long? = null,
    val charging: Boolean? = null,
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedRole: DeviceRole get() = DeviceRole.safeValueOf(role)
    val parsedFacing: CameraFacing get() = CameraFacing.safeValueOf(facing)
    val parsedQuality: VideoQuality get() = VideoQuality.safeValueOf(quality)

    fun isRecentlyOnline(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!online) return false
        val seen = lastSeenAt?.toDate()?.time ?: return online
        return (nowMillis - seen) < 90_000L
    }
}

@Keep
@IgnoreExtraProperties
data class SignalingSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val cameraDeviceId: String = "",
    val viewerDeviceId: String = "",
    val viewerName: String = "",
    val status: String = SessionStatus.WAITING.name,
    val requestedFacing: String = CameraFacing.BACK.name,
    val requestedQuality: String = VideoQuality.MEDIUM.name,
    val requestedAudio: Boolean = false,
    val offerSdp: String? = null,
    val answerSdp: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedStatus: SessionStatus get() = SessionStatus.safeValueOf(status)
    val parsedFacing: CameraFacing get() = CameraFacing.safeValueOf(requestedFacing)
    val parsedQuality: VideoQuality get() = VideoQuality.safeValueOf(requestedQuality)
}

@Keep
@IgnoreExtraProperties
data class IceCandidateModel(
    @DocumentId val id: String = "",
    val userId: String = "",
    val senderRole: String = DeviceRole.CAMERA.name,
    val sdpMid: String = "",
    val sdpMLineIndex: Long = 0L,
    val candidate: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val parsedSenderRole: DeviceRole get() = DeviceRole.safeValueOf(senderRole)
}

@Keep
@IgnoreExtraProperties
data class AccessLogEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val cameraDeviceId: String = "",
    val cameraName: String = "",
    val viewerDeviceId: String? = null,
    val viewerName: String? = null,
    val eventType: String = AccessEventType.CAMERA_STARTED.name,
    val detail: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val parsedEventType: AccessEventType get() = AccessEventType.safeValueOf(eventType)
}
