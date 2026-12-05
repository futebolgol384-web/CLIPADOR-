package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AnalysisResultData
import com.example.model.StudioJob
import com.example.ui.theme.VnixAmber
import com.example.ui.theme.VnixBg
import com.example.ui.theme.VnixBorder
import com.example.ui.theme.VnixCard
import com.example.ui.theme.VnixCoral
import com.example.ui.theme.VnixCyan
import com.example.ui.theme.VnixEmerald
import com.example.ui.theme.VnixPrimary
import java.util.Locale

fun formatDurationSec(seconds: Float): String {
    val s = seconds.coerceAtLeast(0f)
    val mins = (s / 60f).toInt()
    val rem = s - mins * 60f
    return String.format(Locale.US, "%02d:%04.1f", mins, rem)
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }
}

@Composable
fun VnixTopBar(
    activeJob: StudioJob?,
    onStatusClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = VnixBg.copy(alpha = 0.94f),
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(VnixPrimary, VnixCyan))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "VNIX",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "VNIX CLIPADOR",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                color = VnixCyan.copy(alpha = 0.16f),
                                shape = CircleShape,
                                border = androidx.compose.foundation.BorderStroke(1.dp, VnixCyan.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "4.0",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VnixCyan,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "Motor Local Media3 • 100% no Celular",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                Surface(
                    shape = CircleShape,
                    color = VnixCard,
                    border = androidx.compose.foundation.BorderStroke(1.dp, VnixBorder),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onStatusClick() }
                        .testTag("job_status_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (activeJob != null) VnixAmber else VnixEmerald)
                        )
                        Text(
                            text = if (activeJob != null) "${activeJob.progress}%" else "Pronto",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(VnixBorder)
            )
        }
    }
}

@Composable
fun ActiveJobBanner(
    activeJob: StudioJob?,
    onCancel: (String) -> Unit
) {
    AnimatedVisibility(visible = activeJob != null) {
        if (activeJob != null) {
            Surface(
                color = VnixPrimary.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, VnixPrimary.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeJob.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${activeJob.progress}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = VnixCyan
                        )
                    }

                    LinearProgressIndicator(
                        progress = { (activeJob.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = VnixCyan,
                        trackColor = VnixBg
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeJob.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { onCancel(activeJob.id) },
                            colors = ButtonDefaults.textButtonColors(contentColor = VnixCoral),
                            modifier = Modifier.testTag("cancel_active_job_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancelar tarefa", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancelar")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActivityTimelineCanvas(
    analysis: AnalysisResultData?,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(172.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(VnixBg)
            .border(1.dp, VnixBorder, RoundedCornerShape(12.dp))
            .padding(vertical = 8.dp)
    ) {
        val tl = analysis?.timeline.orEmpty()
        if (tl.isEmpty()) return@Canvas

        val n = tl.size
        val barW = (size.width / n).coerceAtLeast(2f)

        // Silence bands in background
        for (i in tl.indices) {
            if (tl[i].silenceFraction > 0.45f) {
                drawRect(
                    color = VnixCoral.copy(alpha = 0.22f),
                    topLeft = Offset((i.toFloat() / n) * size.width, 0f),
                    size = Size(barW + 1f, size.height)
                )
            }
        }

        // Audio / Activity bars + scene cut markers
        for (i in tl.indices) {
            val x = (i.toFloat() / n) * size.width
            val actH = tl[i].activity * (size.height - 16f)
            drawRect(
                color = VnixPrimary.copy(alpha = 0.72f),
                topLeft = Offset(x, size.height - actH),
                size = Size((barW - 1f).coerceAtLeast(1.5f), actH)
            )
            if (tl[i].sceneChanges > 0) {
                drawRect(
                    color = VnixAmber,
                    topLeft = Offset(x, 0f),
                    size = Size(3f, 16f)
                )
            }
        }

        // Visual motion curve
        val motionPath = Path()
        for (i in tl.indices) {
            val x = ((i + 0.5f) / n) * size.width
            val y = size.height - tl[i].motion * (size.height - 16f)
            if (i == 0) motionPath.moveTo(x, y) else motionPath.lineTo(x, y)
        }
        drawPath(
            path = motionPath,
            color = VnixEmerald,
            style = Stroke(width = 3f)
        )
    }
}

@Composable
fun MetricChip(
    label: String,
    modifier: Modifier = Modifier,
    accentColor: Color = VnixCyan
) {
    Surface(
        color = accentColor.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = accentColor,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}
