package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.CameraFacing
import com.example.data.StreamConnectionState
import com.example.data.VideoQuality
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
import com.example.viewmodel.ViewerSessionViewModel
import org.webrtc.RendererCommon

@Composable
fun ViewerPlayerScreen(
    viewModel: ViewerSessionViewModel,
    onExit: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var showControls by remember { mutableStateOf(true) }

    BackHandler {
        viewModel.disconnect(onDone = onExit)
    }

    val statusDotColor = when (uiState.connectionState) {
        StreamConnectionState.CONNECTED -> Emerald500
        StreamConnectionState.CONNECTING -> Teal400
        StreamConnectionState.RECONNECTING -> Amber500
        StreamConnectionState.OFFLINE, StreamConnectionState.ERROR -> Crimson500
        else -> Color.Gray
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Slate950)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = {
                        if (zoomScale > 1.2f) {
                            zoomScale = 1f
                            panOffset = Offset.Zero
                        } else {
                            zoomScale = 2.2f
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (zoomScale * zoom).coerceIn(1f, 4f)
                    zoomScale = newScale
                    if (newScale <= 1.02f) {
                        panOffset = Offset.Zero
                    } else {
                        val maxX = (size.width * (newScale - 1f)) / 2f
                        val maxY = (size.height * (newScale - 1f)) / 2f
                        panOffset = Offset(
                            x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                            y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                        )
                    }
                }
            }
    ) {
        // Remote Live Video Stream with Pinch-to-Zoom & Pan
        val eglCtx = uiState.eglBaseContext
        val remoteTrack = uiState.remoteVideoTrack
        if (eglCtx != null && remoteTrack != null) {
            WebRtcVideoView(
                eglBaseContext = eglCtx,
                videoTrack = remoteTrack,
                mirror = uiState.facing == CameraFacing.FRONT,
                scalingType = RendererCommon.ScalingType.SCALE_ASPECT_FIT,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panOffset.x,
                        translationY = panOffset.y
                    )
            )
        }

        // Loading / Error overlay when no active frame yet
        if (remoteTrack == null || uiState.connectionState != StreamConnectionState.CONNECTED) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (uiState.connectionState == StreamConnectionState.CONNECTING ||
                    uiState.connectionState == StreamConnectionState.RECONNECTING
                ) {
                    CircularProgressIndicator(color = Teal400)
                    Spacer(modifier = Modifier.height(14.dp))
                }
                Text(
                    text = uiState.errorMessage ?: uiState.connectionState.labelVi,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                if (uiState.connectionState == StreamConnectionState.ERROR ||
                    uiState.connectionState == StreamConnectionState.OFFLINE
                ) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = { viewModel.retryConnection() },
                        colors = ButtonDefaults.buttonColors(containerColor = Teal600),
                        modifier = Modifier.testTag("viewer_retry_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Thử kết nối lại")
                    }
                }
            }
        }

        // Top HUD Bar
        if (showControls) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Slate950.copy(alpha = 0.82f), Color.Transparent)
                        )
                    )
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.disconnect(onDone = onExit) },
                        modifier = Modifier.testTag("viewer_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiState.cameraDevice?.deviceName ?: "Camera phòng",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                        Text(
                            text = if (uiState.isCameraOnline) {
                                "${uiState.facing.labelVi} • ${uiState.quality.shortLabel} • WebRTC E2E"
                            } else {
                                "Thiết bị đang offline"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                    }
                    StatusPill(
                        label = if (uiState.connectionState == StreamConnectionState.CONNECTED) {
                            "LIVE"
                        } else if (uiState.isCameraOnline) {
                            "ONLINE"
                        } else {
                            "OFFLINE"
                        },
                        dotColor = statusDotColor,
                        containerColor = Slate900.copy(alpha = 0.82f),
                        contentColor = Color.White
                    )
                }
            }
        }

        // Bottom Controls HUD
        if (showControls) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Slate950.copy(alpha = 0.9f))
                        )
                    )
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Quality selector + Zoom badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VideoQuality.entries.forEach { q ->
                            FilterChip(
                                selected = uiState.quality == q,
                                onClick = { viewModel.changeQuality(q) },
                                label = { Text(q.shortLabel) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Teal600,
                                    selectedLabelColor = Color.White,
                                    labelColor = Color.White.copy(alpha = 0.85f),
                                    containerColor = Slate900.copy(alpha = 0.75f)
                                ),
                                modifier = Modifier.testTag("viewer_quality_${q.name.lowercase()}")
                            )
                        }
                    }
                    if (zoomScale > 1.05f) {
                        InfoChip(
                            icon = Icons.Rounded.ZoomOutMap,
                            label = String.format("%.1fx", zoomScale),
                            containerColor = Teal600.copy(alpha = 0.85f),
                            contentColor = Color.White
                        )
                    }
                }

                // Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.switchCamera() },
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Slate900)
                            .testTag("viewer_switch_camera_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cameraswitch,
                            contentDescription = stringResource(R.string.cd_switch_camera),
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(
                        onClick = { viewModel.toggleAudioMute() },
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (!uiState.isAudioMuted) Teal600 else Slate900)
                            .testTag("viewer_toggle_audio_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.isAudioMuted) {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeUp
                            },
                            contentDescription = "Bật/tắt âm thanh",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            zoomScale = 1f
                            panOffset = Offset.Zero
                        },
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Slate900)
                            .testTag("viewer_reset_zoom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ZoomOutMap,
                            contentDescription = stringResource(R.string.cd_reset_zoom),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Button(
                        onClick = { viewModel.disconnect(onDone = onExit) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Crimson500,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("viewer_disconnect_button")
                    ) {
                        Icon(Icons.Rounded.CallEnd, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "NGẮT",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "Chạm 2 lần hoặc chụm 2 ngón tay để phóng to (1x – 4x)",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.6f),
                    fontFamily = JetBrainsMono,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
