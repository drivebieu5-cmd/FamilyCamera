package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DeviceRole
import com.example.data.PairedDevice
import com.example.data.UiState
import com.example.ui.components.InfoChip
import com.example.ui.components.StatusPill
import com.example.ui.components.formatRelativeVietnamese
import com.example.ui.theme.Amber500
import com.example.ui.theme.Crimson500
import com.example.ui.theme.Emerald500
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.Slate500
import com.example.ui.theme.Teal600

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerListScreen(
    localDeviceId: String,
    trustedCameraPairs: Map<String, String>,
    devicesState: UiState<List<PairedDevice>>,
    feedbackMessage: String?,
    onClearFeedback: () -> Unit,
    onBack: () -> Unit,
    onWatchCamera: (String) -> Unit,
    onTrustCamera: (PairedDevice) -> Unit,
    onUntrustCamera: (PairedDevice) -> Unit,
    onToggleAuthorization: (PairedDevice) -> Unit,
    onDeleteDevice: (PairedDevice) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var verifyTarget by remember { mutableStateOf<PairedDevice?>(null) }
    var deleteTarget by remember { mutableStateOf<PairedDevice?>(null) }

    LaunchedEffect(feedbackMessage) {
        if (!feedbackMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(feedbackMessage)
            onClearFeedback()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ĐIỆN THOẠI XEM", fontWeight = FontWeight.Bold)
                        Text(
                            text = "Chọn camera đã ghép nối để xem trực tiếp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("viewer_list_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            when (devicesState) {
                UiState.Loading -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Đang tìm camera trong tài khoản...")
                    }
                }

                is UiState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VideocamOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = devicesState.message,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }

                is UiState.Success -> {
                    val cameras = devicesState.data.filter { it.parsedRole == DeviceRole.CAMERA }
                    val viewers = devicesState.data.filter { it.parsedRole == DeviceRole.VIEWER }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 600.dp),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Text(
                                text = "Camera phòng (${cameras.size})",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }

                        if (cameras.isEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 1.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Videocam,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Text(
                                            text = "Chưa có camera phòng nào",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "Mở Family Camera trên Xiaomi Mi 11 Lite, đăng nhập cùng tài khoản Google này rồi chọn CAMERA PHÒNG → Bật chia sẻ camera.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            items(cameras, key = { it.id }) { camera ->
                                val isTrusted = camera.authorized &&
                                    camera.pairingCode.isNotBlank() &&
                                    trustedCameraPairs[camera.id].equals(
                                        camera.pairingCode.trim(),
                                        ignoreCase = true
                                    )
                                CameraDeviceCard(
                                    device = camera,
                                    isThisDevice = camera.id == localDeviceId,
                                    isTrusted = isTrusted,
                                    onWatch = {
                                        if (camera.pairingCode.isBlank() || isTrusted) {
                                            onWatchCamera(camera.id)
                                        } else {
                                            verifyTarget = camera
                                        }
                                    },
                                    onForgetTrust = { onUntrustCamera(camera) },
                                    onToggleAuth = { onToggleAuthorization(camera) },
                                    onDelete = { deleteTarget = camera }
                                )
                            }
                        }

                        if (viewers.isNotEmpty()) {
                            item {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Thiết bị xem đã đăng nhập (${viewers.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            }
                            items(viewers, key = { it.id }) { viewer ->
                                ViewerDeviceRow(
                                    device = viewer,
                                    isThisDevice = viewer.id == localDeviceId,
                                    onToggleAuth = { onToggleAuthorization(viewer) },
                                    onDelete = { deleteTarget = viewer }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    verifyTarget?.let { camera ->
        var enteredCode by remember(camera.id) { mutableStateOf("") }
        var codeError by remember(camera.id) { mutableStateOf<String?>(null) }
        var rememberDevice by remember(camera.id) { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { verifyTarget = null },
            icon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
            title = { Text("Xác nhận mã ghép nối") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Nhập mã 6 ký tự đang hiển thị trên \"${camera.deviceName}\" để bắt đầu xem trực tiếp.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = enteredCode,
                        onValueChange = {
                            enteredCode = it.uppercase().take(12)
                            codeError = null
                        },
                        label = { Text("Mã ghép nối") },
                        placeholder = { Text("VD: AB12CD") },
                        singleLine = true,
                        isError = codeError != null,
                        supportingText = codeError?.let { { Text(it) } },
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pairing_code_input")
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { rememberDevice = !rememberDevice }
                            .padding(vertical = 4.dp)
                            .testTag("remember_camera_row"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = rememberDevice,
                            onCheckedChange = { rememberDevice = it },
                            modifier = Modifier.testTag("remember_camera_checkbox")
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Ghi nhớ thiết bị này để lần sau vào thẳng",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (enteredCode.trim().equals(camera.pairingCode.trim(), ignoreCase = true)) {
                            if (rememberDevice) {
                                onTrustCamera(camera)
                            }
                            verifyTarget = null
                            onWatchCamera(camera.id)
                        } else {
                            codeError = "Mã chưa khớp với mã trên camera phòng."
                        }
                    },
                    modifier = Modifier.testTag("confirm_pairing_button")
                ) {
                    Text("Xem trực tiếp")
                }
            },
            dismissButton = {
                TextButton(onClick = { verifyTarget = null }) { Text("Hủy") }
            }
        )
    }

    deleteTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Gỡ thiết bị khỏi tài khoản?") },
            text = { Text("Thiết bị \"${device.deviceName}\" sẽ bị xóa khỏi danh sách ghép nối.") },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        onDeleteDevice(device)
                    }
                ) { Text("Gỡ thiết bị") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun CameraDeviceCard(
    device: PairedDevice,
    isThisDevice: Boolean,
    isTrusted: Boolean,
    onWatch: () -> Unit,
    onForgetTrust: () -> Unit,
    onToggleAuth: () -> Unit,
    onDelete: () -> Unit
) {
    val online = device.isRecentlyOnline()
    val statusColor = when {
        !device.authorized -> Crimson500
        online -> Emerald500
        else -> Slate500
    }
    val statusLabel = when {
        !device.authorized -> "Đã thu hồi"
        online -> "Trực tuyến"
        else -> "Ngoại tuyến"
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = online && device.authorized && !isThisDevice, onClick = onWatch)
            .testTag("camera_card_${device.id}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(statusColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (online) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.deviceName + if (isThisDevice) " (Máy này)" else "",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Cập nhật: ${formatRelativeVietnamese(device.lastSeenAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(label = statusLabel, dotColor = statusColor)
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isTrusted) {
                    InfoChip(
                        icon = Icons.Rounded.VerifiedUser,
                        label = "Đã ghi nhớ",
                        containerColor = Teal600.copy(alpha = 0.14f),
                        contentColor = Teal600
                    )
                }
                InfoChip(
                    icon = Icons.Rounded.Cameraswitch,
                    label = device.parsedFacing.labelVi
                )
                InfoChip(
                    icon = Icons.Rounded.Videocam,
                    label = device.parsedQuality.shortLabel
                )
                device.batteryPercent?.let { pct ->
                    InfoChip(
                        icon = Icons.Rounded.BatteryStd,
                        label = if (device.charging == true) "$pct% ⚡" else "$pct%",
                        contentColor = if (pct <= 20) Amber500 else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onWatch,
                    enabled = online && device.authorized && !isThisDevice,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("watch_camera_${device.id}")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            !online -> "Đang offline"
                            isTrusted -> "Xem ngay"
                            else -> "Xem trực tiếp"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (isTrusted) {
                    IconButton(
                        onClick = onForgetTrust,
                        modifier = Modifier.testTag("forget_trust_${device.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Quên mã ghép nối đã lưu",
                            tint = Teal600
                        )
                    }
                }
                IconButton(
                    onClick = onToggleAuth,
                    modifier = Modifier.testTag("toggle_auth_${device.id}")
                ) {
                    Icon(
                        imageVector = if (device.authorized) Icons.Rounded.Block else Icons.Rounded.CheckCircle,
                        contentDescription = if (device.authorized) "Thu hồi quyền" else "Cấp lại quyền",
                        tint = if (device.authorized) Amber500 else Emerald500
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_device_${device.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Gỡ thiết bị",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerDeviceRow(
    device: PairedDevice,
    isThisDevice: Boolean,
    onToggleAuth: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Teal600.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Smartphone,
                    contentDescription = null,
                    tint = Teal600,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.deviceName + if (isThisDevice) " (Máy này)" else "",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (device.authorized) "Được phép xem" else "Đã thu hồi quyền",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (device.authorized) Emerald500 else Crimson500
                )
            }
            if (!isThisDevice) {
                OutlinedButton(
                    onClick = onToggleAuth,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(if (device.authorized) "Thu hồi" else "Cho phép")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Gỡ thiết bị",
                        tint = Color.Gray
                    )
                }
            }
        }
    }
}
