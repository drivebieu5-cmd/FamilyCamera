package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.firebase.Timestamp
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StatusPill(
    label: String,
    dotColor: Color,
    containerColor: Color = dotColor.copy(alpha = 0.14f),
    contentColor: Color = dotColor,
    modifier: Modifier = Modifier
) {
    val animatedDot by animateColorAsState(dotColor, label = "status_dot")
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(animatedDot)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun InfoChip(
    icon: ImageVector,
    label: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun WebRtcVideoView(
    eglBaseContext: EglBase.Context,
    videoTrack: VideoTrack?,
    mirror: Boolean,
    scalingType: RendererCommon.ScalingType = RendererCommon.ScalingType.SCALE_ASPECT_FILL,
    modifier: Modifier = Modifier
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglBaseContext, null)
                setScalingType(scalingType)
                setMirror(mirror)
                setEnableHardwareScaler(true)
            }
        },
        update = { renderer ->
            renderer.setMirror(mirror)
            renderer.setScalingType(scalingType)
            val prevTrack = renderer.tag as? VideoTrack
            if (prevTrack !== videoTrack) {
                prevTrack?.removeSink(renderer)
                videoTrack?.addSink(renderer)
                renderer.tag = videoTrack
            }
        },
        onRelease = { renderer ->
            val prevTrack = renderer.tag as? VideoTrack
            prevTrack?.removeSink(renderer)
            renderer.tag = null
            renderer.release()
        }
    )
}

fun formatRelativeVietnamese(timestamp: Timestamp?): String {
    val date = timestamp?.toDate() ?: return "Vừa xong"
    val diffSec = ((System.currentTimeMillis() - date.time) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 45 -> "Vừa xong"
        diffSec < 3600 -> "${diffSec / 60} phút trước"
        diffSec < 86_400 -> "${diffSec / 3600} giờ trước"
        else -> {
            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            fmt.format(date)
        }
    }
}

fun formatClockTime(timestamp: Timestamp?): String {
    val date: Date = timestamp?.toDate() ?: Date()
    return SimpleDateFormat("HH:mm:ss • dd/MM/yyyy", Locale.getDefault()).format(date)
}
