package com.example.ui.screens

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsSuggest
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.LocalPreferences
import com.example.ui.theme.Amber500
import com.example.ui.theme.Emerald500
import com.example.ui.theme.Teal600

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiuiGuideScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }

    val cameraGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }
    val micGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val notifGranted = remember(refreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val ignoringBatteryOpt = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tối ưu Xiaomi / MIUI", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("miui_back_button")) {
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Device detection card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SettingsSuggest,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = LocalPreferences.defaultDeviceName(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = if (LocalPreferences.isXiaomiDevice()) {
                                    "Phát hiện thiết bị Xiaomi/MIUI — hãy thực hiện đủ các bước pin & chạy nền bên dưới để tránh bị tắt camera."
                                } else {
                                    "Hướng dẫn tối ưu dưới đây dành cho điện thoại đặt camera Xiaomi Mi 11 Lite (MIUI / HyperOS)."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                Text("1. Kiểm tra quyền trên máy", style = MaterialTheme.typography.titleMedium)

                PermissionCheckCard(
                    icon = Icons.Rounded.Videocam,
                    title = "Quyền Camera (bắt buộc)",
                    description = "Dùng để ghi nhận hình ảnh khi bạn chủ động bật chế độ Camera phòng.",
                    granted = cameraGranted,
                    actionLabel = if (cameraGranted) "Đã cấp" else "Cấp quyền",
                    onAction = { permLauncher.launch(Manifest.permission.CAMERA) }
                )

                PermissionCheckCard(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "Quyền Thông báo (Android 13+)",
                    description = "Bắt buộc để hiển thị thông báo thường trực và nút Dừng chia sẻ nhanh.",
                    granted = notifGranted,
                    actionLabel = if (notifGranted) "Đã cấp" else "Cấp quyền",
                    onAction = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                )

                PermissionCheckCard(
                    icon = Icons.Rounded.Mic,
                    title = "Quyền Micro (tùy chọn)",
                    description = "Chỉ xin và chỉ thu âm khi chính bạn bật nút micro trên màn hình Camera phòng.",
                    granted = micGranted,
                    actionLabel = if (micGranted) "Đã cấp" else "Cấp khi cần",
                    onAction = { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                )

                PermissionCheckCard(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "Bỏ tối ưu pin hệ thống",
                    description = "Giúp MIUI/Android giữ kết nối Internet ổn định khi chạy Foreground Service.",
                    granted = ignoringBatteryOpt,
                    actionLabel = if (ignoringBatteryOpt) "Đã tối ưu" else "Mở cài đặt",
                    onAction = { openBatterySettings(context) }
                )

                Text(
                    "2. Cấu hình riêng cho Xiaomi Mi 11 Lite (MIUI)",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 6.dp)
                )

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MiuiStepItem(
                            number = "1",
                            title = "Cho phép Khởi chạy tự động (Autostart)",
                            detail = "Cài đặt → Ứng dụng → Quản lý ứng dụng → Family Camera → Bật Khởi chạy tự động."
                        )
                        MiuiStepItem(
                            number = "2",
                            title = "Chọn Pin → Không hạn chế",
                            detail = "Mở Thông tin ứng dụng Family Camera → Trình tiết kiệm pin → chọn \"Không hạn chế\"."
                        )
                        MiuiStepItem(
                            number = "3",
                            title = "Khóa ứng dụng trong Đa nhiệm",
                            detail = "Vuốt mở màn hình ứng dụng gần đây, nhấn giữ Family Camera → bấm biểu tượng Ổ khóa."
                        )
                        MiuiStepItem(
                            number = "4",
                            title = "Cắm sạc liên tục & giữ Wi-Fi ổn định",
                            detail = "Đặt Xiaomi Mi 11 Lite ở nơi thoáng mát khi giám sát dài giờ để giảm nóng máy và tránh rớt mạng."
                        )
                        MiuiStepItem(
                            number = "5",
                            title = "Khi khởi động lại điện thoại",
                            detail = "Vì tuân thủ bảo mật Android, app sẽ KHÔNG tự bật camera bí mật. App gửi thông báo nhắc để bạn chạm mở lại thủ công."
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { openMiuiAutostartOrAppInfo(context) },
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("open_miui_autostart_button")
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Mở MIUI Autostart")
                    }
                    OutlinedButton(
                        onClick = { openAppDetailsSettings(context) },
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("open_app_settings_button")
                    ) {
                        Text("Thông tin ứng dụng")
                    }
                }

                // Compliance pledge
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Emerald500.copy(alpha = 0.1f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = Emerald500,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Family Camera cam kết tuân thủ quy định Android: không bao giờ ẩn thông báo Foreground Service, không vô hiệu hóa đèn/chỉ báo camera hệ thống và không tự ý ghi hình hoặc thu âm.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                OutlinedButton(
                    onClick = { refreshTick++ },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kiểm tra lại trạng thái quyền")
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun PermissionCheckCard(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background((if (granted) Emerald500 else Amber500).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (granted) Emerald500 else Amber500,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (granted) Emerald500 else Color.Gray,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(title, style = MaterialTheme.typography.titleSmall)
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onAction,
                enabled = !granted || actionLabel == "Mở cài đặt"
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun MiuiStepItem(
    number: String,
    title: String,
    detail: String
) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(Teal600),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun openBatterySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    } catch (_: Exception) {
        openAppDetailsSettings(context)
    }
}

private fun openMiuiAutostartOrAppInfo(context: Context) {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
        ),
        Intent().setComponent(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.permissions.PermissionsEditorActivity"
            )
        ).putExtra("extra_pkgname", context.packageName)
    )
    for (intent in candidates) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        } catch (_: Exception) {
        }
    }
    openAppDetailsSettings(context)
}

private fun openAppDetailsSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
    }
}
