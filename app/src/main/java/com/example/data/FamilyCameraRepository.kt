package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FamilyCameraRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("Vui lòng đăng nhập Google trước khi truy cập dữ liệu.")
        }
        return uid
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)
    private fun devicesCol(uid: String) = userDoc(uid).collection("devices")
    private fun signalingCol(uid: String) = userDoc(uid).collection("signaling")
    private fun candidatesCol(uid: String, sessionId: String) =
        signalingCol(uid).document(sessionId).collection("candidates")
    private fun logsCol(uid: String) = userDoc(uid).collection("access_logs")

    suspend fun upsertUserProfile(): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Chưa đăng nhập"))
        val path = "users/$uid"
        return try {
            val user = auth.currentUser ?: error("Chưa đăng nhập")
            val ref = userDoc(uid)
            val snap = ref.get().await()
            val name = user.displayName?.trim()?.take(100)?.ifEmpty { null }
                ?: user.email?.substringBefore("@")?.take(100)
                ?: "Gia đình"
            val email = user.email?.trim()?.take(200)
            if (snap.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "displayName" to name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!email.isNullOrBlank()) updates["email"] = email
                ref.update(updates).await()
            } else {
                val payload = mutableMapOf<String, Any>(
                    "userId" to uid,
                    "displayName" to name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!email.isNullOrBlank()) payload["email"] = email
                ref.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeDevices(userId: String): Flow<List<PairedDevice>> = flow {
        val path = "users/$userId/devices"
        emitAll(
            devicesCol(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PairedDevice::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<PairedDevice> { it.isRecentlyOnline() }
                            .thenBy { it.deviceName.lowercase() }
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeDevice(userId: String, deviceId: String): Flow<PairedDevice?> = flow {
        val path = "users/$userId/devices/$deviceId"
        emitAll(
            devicesCol(userId).document(deviceId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            PairedDevice::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.GET, path)
                    throw error
                }
        )
    }

    fun observeAccessLogs(userId: String, limitCount: Long = 80L): Flow<List<AccessLogEntry>> = flow {
        val path = "users/$userId/access_logs"
        emitAll(
            logsCol(userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(limitCount)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AccessLogEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeIncomingSessionsForCamera(
        userId: String,
        cameraDeviceId: String
    ): Flow<List<SignalingSession>> = flow {
        val path = "users/$userId/signaling"
        emitAll(
            signalingCol(userId)
                .whereEqualTo("cameraDeviceId", cameraDeviceId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SignalingSession::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeSignalingSession(
        userId: String,
        sessionId: String
    ): Flow<SignalingSession?> = flow {
        val path = "users/$userId/signaling/$sessionId"
        emitAll(
            signalingCol(userId).document(sessionId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            SignalingSession::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.GET, path)
                    throw error
                }
        )
    }

    fun observeIceCandidates(
        userId: String,
        sessionId: String
    ): Flow<List<IceCandidateModel>> = flow {
        val path = "users/$userId/signaling/$sessionId/candidates"
        emitAll(
            candidatesCol(userId, sessionId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        IceCandidateModel::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, userId, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun upsertDevice(
        deviceId: String,
        deviceName: String,
        role: DeviceRole,
        online: Boolean,
        pairingCode: String,
        facing: CameraFacing,
        quality: VideoQuality,
        audioEnabled: Boolean,
        batteryPercent: Int? = null,
        charging: Boolean? = null
    ): Result<Unit> {
        var path = "users/unknown/devices/$deviceId"
        return try {
            val uid = requireUserId()
            require(deviceId.isNotBlank()) { "Mã thiết bị không hợp lệ" }
            val ref = devicesCol(uid).document(deviceId)
            path = ref.path
            val existingSnap = ref.get().await()
            val safeName = deviceName.trim().take(80).ifEmpty { "Thiết bị Android" }
            val safeCode = pairingCode.trim().uppercase().take(12).ifEmpty {
                LocalPreferences.generatePairingCode()
            }
            val safeBattery = batteryPercent?.coerceIn(0, 100)?.toLong()

            if (existingSnap.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "deviceName" to safeName,
                    "role" to role.name,
                    "online" to online,
                    "pairingCode" to safeCode,
                    "facing" to facing.name,
                    "quality" to quality.name,
                    "audioEnabled" to audioEnabled,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (safeBattery != null) updates["batteryPercent"] = safeBattery
                if (charging != null) updates["charging"] = charging
                ref.update(updates).await()
            } else {
                val payload = mutableMapOf<String, Any>(
                    "userId" to uid,
                    "deviceName" to safeName,
                    "role" to role.name,
                    "online" to online,
                    "authorized" to true,
                    "pairingCode" to safeCode,
                    "facing" to facing.name,
                    "quality" to quality.name,
                    "audioEnabled" to audioEnabled,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (safeBattery != null) payload["batteryPercent"] = safeBattery
                if (charging != null) payload["charging"] = charging
                ref.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateDeviceHeartbeat(
        deviceId: String,
        online: Boolean,
        facing: CameraFacing,
        quality: VideoQuality,
        audioEnabled: Boolean,
        batteryPercent: Int? = null,
        charging: Boolean? = null
    ): Result<Unit> {
        var path = "users/unknown/devices/$deviceId"
        return try {
            val uid = requireUserId()
            val ref = devicesCol(uid).document(deviceId)
            path = ref.path
            val updates = mutableMapOf<String, Any>(
                "online" to online,
                "facing" to facing.name,
                "quality" to quality.name,
                "audioEnabled" to audioEnabled,
                "lastSeenAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            batteryPercent?.coerceIn(0, 100)?.let { updates["batteryPercent"] = it.toLong() }
            charging?.let { updates["charging"] = it }
            ref.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateDeviceAuthorization(
        device: PairedDevice,
        authorized: Boolean
    ): Result<Unit> {
        var path = "users/unknown/devices/${device.id}"
        return try {
            val uid = requireUserId()
            val ref = devicesCol(uid).document(device.id)
            path = ref.path
            ref.update(
                mapOf(
                    "authorized" to authorized,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            logAccessEvent(
                cameraDeviceId = device.id,
                cameraName = device.deviceName,
                eventType = if (authorized) AccessEventType.DEVICE_AUTHORIZED else AccessEventType.DEVICE_REVOKED,
                detail = if (authorized) "Đã cấp lại quyền truy cập cho thiết bị" else "Đã thu hồi quyền truy cập thiết bị"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateDeviceName(deviceId: String, newName: String): Result<Unit> {
        var path = "users/unknown/devices/$deviceId"
        return try {
            val uid = requireUserId()
            val safeName = newName.trim().take(80)
            require(safeName.isNotEmpty()) { "Tên thiết bị không được để trống" }
            val ref = devicesCol(uid).document(deviceId)
            path = ref.path
            ref.update(
                mapOf(
                    "deviceName" to safeName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteDevice(deviceId: String): Result<Unit> {
        var path = "users/unknown/devices/$deviceId"
        return try {
            val uid = requireUserId()
            val ref = devicesCol(uid).document(deviceId)
            path = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun createOrResetSignalingSession(
        cameraDeviceId: String,
        viewerDeviceId: String,
        viewerName: String,
        requestedFacing: CameraFacing,
        requestedQuality: VideoQuality,
        requestedAudio: Boolean
    ): Result<String> {
        val sessionId = buildSessionId(cameraDeviceId, viewerDeviceId)
        var path = "users/unknown/signaling/$sessionId"
        return try {
            val uid = requireUserId()
            // Clear old ICE candidates before starting a fresh WebRTC handshake
            clearCandidates(uid, sessionId)

            val ref = signalingCol(uid).document(sessionId)
            path = ref.path
            val existingSnap = ref.get().await()
            val safeViewerName = viewerName.trim().take(80).ifEmpty { "Điện thoại xem" }

            if (existingSnap.exists()) {
                ref.update(
                    mapOf(
                        "viewerName" to safeViewerName,
                        "status" to SessionStatus.WAITING.name,
                        "requestedFacing" to requestedFacing.name,
                        "requestedQuality" to requestedQuality.name,
                        "requestedAudio" to requestedAudio,
                        "offerSdp" to FieldValue.delete(),
                        "answerSdp" to FieldValue.delete(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "userId" to uid,
                        "cameraDeviceId" to cameraDeviceId,
                        "viewerDeviceId" to viewerDeviceId,
                        "viewerName" to safeViewerName,
                        "status" to SessionStatus.WAITING.name,
                        "requestedFacing" to requestedFacing.name,
                        "requestedQuality" to requestedQuality.name,
                        "requestedAudio" to requestedAudio,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun publishOffer(sessionId: String, offerSdp: String): Result<Unit> =
        updateSignalingFields(
            sessionId = sessionId,
            fields = mapOf(
                "status" to SessionStatus.OFFERING.name,
                "offerSdp" to offerSdp.take(30_000),
                "answerSdp" to FieldValue.delete(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )

    suspend fun publishAnswer(sessionId: String, answerSdp: String): Result<Unit> =
        updateSignalingFields(
            sessionId = sessionId,
            fields = mapOf(
                "status" to SessionStatus.ANSWERED.name,
                "answerSdp" to answerSdp.take(30_000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )

    suspend fun updateSessionStatus(sessionId: String, status: SessionStatus): Result<Unit> =
        updateSignalingFields(
            sessionId = sessionId,
            fields = mapOf(
                "status" to status.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )

    suspend fun sendRemoteControls(
        sessionId: String,
        facing: CameraFacing,
        quality: VideoQuality,
        audioRequested: Boolean
    ): Result<Unit> =
        updateSignalingFields(
            sessionId = sessionId,
            fields = mapOf(
                "requestedFacing" to facing.name,
                "requestedQuality" to quality.name,
                "requestedAudio" to audioRequested,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )

    private suspend fun updateSignalingFields(
        sessionId: String,
        fields: Map<String, Any>
    ): Result<Unit> {
        var path = "users/unknown/signaling/$sessionId"
        return try {
            val uid = requireUserId()
            val ref = signalingCol(uid).document(sessionId)
            path = ref.path
            ref.update(fields).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addIceCandidate(
        sessionId: String,
        senderRole: DeviceRole,
        sdpMid: String,
        sdpMLineIndex: Int,
        candidate: String
    ): Result<Unit> {
        var path = "users/unknown/signaling/$sessionId/candidates"
        return try {
            val uid = requireUserId()
            val col = candidatesCol(uid, sessionId)
            path = col.path
            col.add(
                mapOf(
                    "userId" to uid,
                    "senderRole" to senderRole.name,
                    "sdpMid" to sdpMid.take(64),
                    "sdpMLineIndex" to sdpMLineIndex.coerceIn(0, 32).toLong(),
                    "candidate" to candidate.take(2048),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun clearCandidates(userId: String, sessionId: String) {
        val path = "users/$userId/signaling/$sessionId/candidates"
        try {
            val snapshot = candidatesCol(userId, sessionId).get().await()
            if (snapshot.isEmpty) return
            val batch = db.batch()
            snapshot.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
        }
    }

    suspend fun logAccessEvent(
        cameraDeviceId: String,
        cameraName: String,
        eventType: AccessEventType,
        detail: String,
        viewerDeviceId: String? = null,
        viewerName: String? = null
    ): Result<Unit> {
        var path = "users/unknown/access_logs"
        return try {
            val uid = requireUserId()
            val col = logsCol(uid)
            path = col.path
            val payload = mapOf(
                "userId" to uid,
                "cameraDeviceId" to cameraDeviceId.take(128),
                "cameraName" to cameraName.trim().take(80).ifEmpty { "Camera phòng" },
                "viewerDeviceId" to viewerDeviceId?.take(128)?.ifBlank { null },
                "viewerName" to viewerName?.trim()?.take(80)?.ifBlank { null },
                "eventType" to eventType.name,
                "detail" to detail.trim().take(200).ifEmpty { eventType.labelVi },
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>
            col.add(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun clearAccessLogs(): Result<Unit> {
        var path = "users/unknown/access_logs"
        return try {
            val uid = requireUserId()
            val col = logsCol(uid)
            path = col.path
            val snap = col.limit(200).get().await()
            if (snap.isEmpty) return Result.success(Unit)
            val batch = db.batch()
            snap.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun logStreamErrorIfActive(
        error: Throwable,
        userId: String,
        operationType: OperationType,
        path: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val ex = firestoreError ?: (error as? Exception) ?: return
        if (auth.currentUser?.uid == userId) {
            handleFirestoreError(ex, operationType, path)
        }
    }

    companion object {
        fun buildSessionId(cameraDeviceId: String, viewerDeviceId: String): String {
            val cleanCam = cameraDeviceId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(50)
            val cleanViewer = viewerDeviceId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(50)
            return "${cleanCam}__${cleanViewer}"
        }
    }
}
