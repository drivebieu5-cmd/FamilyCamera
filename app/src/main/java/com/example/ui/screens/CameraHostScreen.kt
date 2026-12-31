package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsSuggest
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.CameraFacing
import com.example.data.LocalDeviceSettings
import com.example.data.StreamConnectionState
import com.example.data.VideoQuality
import com.example.service.CameraHostSnapshot
import com.example.service.CameraStreamService
import com.example.ui.components.InfoChip
import com.example.ui.components.StatusPill
import com.example.ui.components.WebRtcVideoView
import com.example.ui.theme.Amber500
import com.example.ui.theme.Crimson500
import com.example.ui.theme.Emerald500
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.ui.theme.Teal400
import com.example.ui.theme.Teal600

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraHostScreen(
    localSettings: LocalDeviceSettings,
    hostSnapshot: CameraHostSnapshot,
    onBack: () -> Unit,
    onOpenMiuiGuide: () -> Unit,
    onRegenerateCode: () -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionMessage by remember { mutableStateOf<String?>(null) }

    val startCameraPermsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        hasCameraPermission = camGranted
        if (camGranted) {
            CameraStreamService.start(context)
        } else {
            permissionMessage = "Cần cấp quyền Camera để bật chế độ Camera phòng."
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            CameraStreamService.setAudio(context, true)
        } else {
            permissionMessage = "Bạn chưa cấp quyền Micro. Video vẫn phát bình thường không kèm âm thanh."
        }
    }

    LaunchedEffect(permissionMessage) {
        permissionMessage?.let {
            snackbarHostState.showSnackbar(it)
            permissionMessage = null
        }
    }

    LaunchedEffect(hostSnapshot.lastError) {
        hostSnapshot.lastError?.let {
            snackbarHostState.showSnackbar(it)
        }
    }

    val statusDotColor = when (hostSnapshot.connectionState) {
        StreamConnectionState.CONNECTED -> Emerald500
        StreamConnectionState.WAITING_VIEWER, StreamConnectionState.CONNECTING -> Teal400
        StreamConnectionState.RECONNECTING -> Amber500
        StreamConnectionState.OFFLINE, StreamConnectionState.ERROR -> Crimson500
        StreamConnectionState.IDLE, StreamConnectionState.STARTING -> Color.Gray
    }

    val pairingCode = hostSnapshot.pairingCode.ifBlank { localSettings.pairingCode }.ifBlank { "------" }

    Scaffold(
        containerColor = Slate950,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "CAMERA PHÒNG",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = localSettings.deviceName,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("camera_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenMiuiGuide,
                        modifier = Modifier.testTag("camera_miui_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SettingsSuggest,
                            contentDescription = stringResource(R.string.menu_miui_guide),
                            tint = Teal400
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Slate950)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Live Video Preview Window
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Slate900)
            ) {
                val eglCtx = hostSnapshot.eglBaseContext
                val localTrack = hostSnapshot.localVideoTrack
                if (hostSnapshot.isRunning && eglCtx != null && localTrack != null) {
                    WebRtcVideoView(
                        eglBaseContext = eglCtx,
                        videoTrack = localTrack,
                        mirror = hostSnapshot.facing == CameraFacing.FRONT,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(Teal600.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Videocam,
                                contentDescription = null,
                                tint = Teal400,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Sẵn sàng chia sẻ camera phòng",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Sau khi bật, ứng dụng chạy Foreground Service và luôn hiển thị thông báo camera theo đúng quy định Android.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Top status overlay
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Slate950.copy(alpha = 0.72f), Color.Transparent)
                            )
                        )
                        .padding(12.dp)
                        .align(Alignment.TopCenter)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            label = hostSnapshot.connectionState.labelVi,
                            dotColor = statusDotColor,
                            containerColor = Slate950.copy(alpha = 0.78f),
                            contentColor = Color.White
                        )
                        hostSnapshot.batteryPercent?.let { pct ->
                            InfoChip(
                                icon = Icons.Rounded.BatteryStd,
                                label = if (hostSnapshot.isCharging) "$pct% ⚡" else "$pct%",
                                containerColor = Slate950.copy(alpha = 0.78f),
                                contentColor = Color.White
                            )
                        }
                    }
                }

                // Viewer indicator overlay at bottom-left
                if (!hostSnapshot.activeViewerName.isNullOrBlank()) {
                    InfoChip(
                        icon = Icons.Rounded.Visibility,
                        label = "Đang xem: ${hostSnapshot.activeViewerName}",
                        containerColor = Emerald500.copy(alpha = 0.9f),
                        contentColor = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp)
                    )
                }

                // 24/7 Watchdog & WakeLock indicator at bottom-right
                if (hostSnapshot.isRunning) {
                    val watchdogLabel = buildString {
                        append(if (hostSnapshot.wakeLockActive) "Giữ thức" else "Đang thức lại")
                        if (hostSnapshot.wakeLockRenewCount > 0) {
                            append(" • ${hostSnapshot.wakeLockRenewCount}x")
                        }
                        if (hostSnapshot.recoveryCount > 0) {
                            append(" • Phục hồi ${hostSnapshot.recoveryCount}")
                        }
                    }
                    InfoChip(
                        icon = Icons.Rounded.Refresh,
                        label = watchdogLabel,
                        containerColor = Slate950.copy(alpha = 0.78f),
                        contentColor = Teal400,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                    )
                }
            }

            // Pairing Code Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Slate900,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mã xác nhận ghép nối",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                        Text(
                            text = pairingCode,
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                            letterSpacing = 3.sp,
                            color = Teal400
                        )
                    }
                    IconButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("pairing_code", pairingCode))
                            permissionMessage = "Đã sao chép mã ghép nối: $pairingCode"
                        },
                        modifier = Modifier.testTag("copy_pairing_code_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.cd_copy_code),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = onRegenerateCode,
                        enabled = !hostSnapshot.isRunning,
                        modifier = Modifier.testTag("regen_pairing_code_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Tạo mã mới",
                            tint = if (!hostSnapshot.isRunning) Teal400 else Color.Gray
                        )
                    }
                }
            }

            // Quality Selector
            if (hostSnapshot.isRunning) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chất lượng:",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.75f)
                    )
                    VideoQuality.entries.forEach { q ->
                        FilterChip(
                            selected = hostSnapshot.quality == q,
                            onClick = { CameraStreamService.setQuality(context, q) },
                            label = { Text(q.shortLabel) },
                            modifier = Modifier.testTag("host_quality_${q.name.lowercase()}")
                        )
                    }
                }
            }

            // Primary action controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hostSnapshot.isRunning) {
                    IconButton(
                        onClick = { CameraStreamService.switchCamera(context) },
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Slate900)
                            .testTag("host_switch_camera_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cameraswitch,
                            contentDescription = stringResource(R.string.cd_switch_camera),
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            if (hostSnapshot.audioEnabled) {
                                CameraStreamService.setAudio(context, false)
                            } else {
                                if (hasMicPermission) {
                                    CameraStreamService.setAudio(context, true)
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (hostSnapshot.audioEnabled) Teal600 else Slate900
                            )
                            .testTag("host_toggle_mic_button")
                    ) {
                        Icon(
                            imageVector = if (hostSnapshot.audioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                            contentDescription = stringResource(R.string.cd_toggle_mic),
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Button(
                        onClick = { CameraStreamService.stop(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Crimson500,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("stop_camera_button")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "DỪNG CHIA SẺ",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            val needed = mutableListOf(Manifest.permission.CAMERA)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                needed.add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            if (hasCameraPermission && (
                                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                                        ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) == PackageManager.PERMISSION_GRANTED
                                    )
                            ) {
                                CameraStreamService.start(context)
                            } else {
                                startCameraPermsLauncher.launch(needed.toTypedArray())
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Teal600,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("start_camera_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_start_camera).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
