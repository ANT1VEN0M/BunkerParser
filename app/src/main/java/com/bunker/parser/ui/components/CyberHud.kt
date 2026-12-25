package com.bunker.parser.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bunker.parser.model.CheckerStats
import com.bunker.parser.ui.theme.BunkerCardBorder
import com.bunker.parser.ui.theme.BunkerDanger
import com.bunker.parser.ui.theme.BunkerSurface
import com.bunker.parser.ui.theme.BunkerSurfaceElevated
import com.bunker.parser.ui.theme.BunkerSuccess
import com.bunker.parser.ui.theme.BunkerWarning
import com.bunker.parser.ui.theme.RedPrimary
import com.bunker.parser.ui.theme.TextMuted
import com.bunker.parser.ui.theme.TextPrimary
import com.bunker.parser.ui.theme.TextSecondary

@Composable
fun CyberHud(
    stats: CheckerStats,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val (statusText, statusColor) = when {
        stats.isPaused -> "ПАУЗА" to BunkerWarning
        stats.isRunning -> "СКАНИРОВАНИЕ" to BunkerDanger
        !stats.isRunning && stats.total > 0 && stats.skipped >= stats.total -> "ОТСЕЯНО" to BunkerWarning
        stats.total > 0 && stats.processed >= stats.total -> "ЗАВЕРШЕНО" to BunkerSuccess
        stats.total > 0 && !stats.isRunning -> "ОСТАНОВЛЕНО" to BunkerWarning
        else -> "ГОТОВ К РАБОТЕ" to RedPrimary
    }

    val progressPercent = if (stats.total > 0) {
        (stats.processed.toFloat() / stats.total.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progressPercent,
        animationSpec = tween(durationMillis = 420),
        label = "hud-progress"
    )
    val remainingSeconds = if (stats.isRunning && stats.ratePerSec > 0.05f && stats.total > stats.processed) {
        ((stats.total - stats.processed) / stats.ratePerSec).toLong().coerceAtLeast(1L)
    } else null

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    listOf(BunkerSurfaceElevated, BunkerSurface)
                )
            )
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(statusColor.copy(alpha = 0.55f), BunkerCardBorder)
                ),
                RoundedCornerShape(14.dp)
            )
            .padding(14.dp)
    ) {
        Column {
            // Status bar header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.BarChart,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusText,
                        color = statusColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stats.isRunning && stats.ratePerSec > 0) {
                        Text(
                            text = String.format("%.1f nod/s", stats.ratePerSec),
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                            .then(if (stats.isRunning) Modifier.alpha(pulseAlpha) else Modifier)
                    )
                }
            }

            HorizontalDivider(
                color = BunkerCardBorder,
                modifier = Modifier.padding(vertical = 10.dp)
            )

            // 4 Metrics Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                HudMetricWithIcon(
                    label = "ВСЕГО",
                    value = if (stats.total > 0) "${stats.total}" else "0",
                    icon = Icons.Default.Storage,
                    iconColor = TextPrimary,
                    valueColor = TextPrimary
                )
                HudMetricWithIcon(
                    label = "ЖИВЫЕ",
                    value = stats.alive.toString(),
                    icon = Icons.Default.CheckCircle,
                    iconColor = BunkerSuccess,
                    valueColor = TextPrimary
                )
                HudMetricWithIcon(
                    label = "МЁРТВЫЕ",
                    value = stats.dead.toString(),
                    icon = Icons.Default.Cancel,
                    iconColor = BunkerDanger,
                    valueColor = TextPrimary
                )
                HudMetricWithIcon(
                    label = "ПРОГРЕСС",
                    value = "${(animatedProgress * 100).toInt()}%",
                    icon = Icons.Default.DataUsage,
                    iconColor = RedPrimary,
                    valueColor = TextPrimary
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Sleek glowing progress slider with animated fill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF222222))
                    .semantics {
                        contentDescription = "Прогресс проверки ${(progressPercent * 100).toInt()}%"
                        progressBarRangeInfo = ProgressBarRangeInfo(progressPercent, 0f..1f)
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = animatedProgress)
                        .height(6.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFFDC2626),
                                    BunkerDanger,
                                    Color.White
                                )
                            )
                        )
                )
            }

            if (stats.skipped > 0) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Пропущено до проверки: ${stats.skipped} (Shadowsocks / порты / неподдерживаемые движком)",
                    color = TextMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (stats.currentBatch.isNotBlank() || remainingSeconds != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stats.currentBatch,
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (remainingSeconds != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "~${formatEta(remainingSeconds)}",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

private fun formatEta(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val minutes = safe / 60
    val rest = safe % 60
    return if (minutes > 0) "${minutes}м ${rest}с" else "${rest}с"
}

@Composable
private fun HudMetricWithIcon(
    label: String,
    value: String,
    icon: ImageVector,
    iconColor: Color,
    valueColor: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            color = TextSecondary,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                color = valueColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}
