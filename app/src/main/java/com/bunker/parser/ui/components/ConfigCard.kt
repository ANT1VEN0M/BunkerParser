package com.bunker.parser.ui.components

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bunker.parser.model.CheckResult
import com.bunker.parser.ui.theme.BunkerCardBorder
import com.bunker.parser.ui.theme.BunkerSurface
import com.bunker.parser.ui.theme.BunkerSurfaceVariant
import com.bunker.parser.ui.theme.NeonAmber
import com.bunker.parser.ui.theme.NeonCyan
import com.bunker.parser.ui.theme.NeonGreen
import com.bunker.parser.ui.theme.NeonRed
import com.bunker.parser.ui.theme.TextMuted
import com.bunker.parser.ui.theme.TextPrimary
import com.bunker.parser.ui.theme.TextSecondary

@Composable
fun ConfigCard(
    result: CheckResult,
    index: Int,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pingColor = when {
        result.speedMs < 250 -> NeonGreen
        result.speedMs < 500 -> NeonAmber
        else -> NeonRed
    }

    val displayCountry = if (result.countryName.isNotBlank()) "${result.flag} ${result.countryName}".trim() else "Планета 🌐"

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF141414))
            .border(1.dp, Color(0xFF262626), RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Column {
            // Header: Flag + Name + Protocol + Ping
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = displayCountry,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    ProtocolBadge(protocol = result.item.scheme.uppercase())
                    if (result.item.port == 53 || result.item.port == 443) {
                        Spacer(modifier = Modifier.width(4.dp))
                        PortBadge(port = result.item.port)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = result.speedLabel,
                        color = pingColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { onCopy(result.finalUri.ifEmpty { result.item.rawUri }) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Subtitle: Host:Port and remarks
            Text(
                text = "${result.item.host}:${result.item.port}  •  ${result.item.origRemark.ifEmpty { "Node #$index" }}",
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Quality passport: transparent score from tested services and measured latency.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "ОЦЕНКА ПО РЕЗУЛЬТАТАМ ПРОВЕРКИ",
                        color = TextMuted,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp
                    )
                    Text(
                        text = result.qualityLabel,
                        color = when {
                            result.qualityScore >= 85 -> NeonGreen
                            result.qualityScore >= 65 -> NeonCyan
                            result.qualityScore >= 40 -> NeonAmber
                            else -> NeonRed
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFF202020))
                        .border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(7.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "${result.qualityScore}/100",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Service chips (Smart detection: RU/BS vs Global/MIX)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val isBsMode = result.tags.any { it in listOf("YA", "VK", "INTL") }
                if (isBsMode) {
                    ServiceChip(name = "YA", passed = result.tags.contains("YA"))
                    ServiceChip(name = "VK", passed = result.tags.contains("VK"))
                    ServiceChip(name = "TG", passed = result.tags.contains("TG"))
                    ServiceChip(name = "INTL", passed = result.tags.contains("INTL"))
                } else {
                    ServiceChip(name = "YT", passed = result.tags.contains("YT"))
                    ServiceChip(name = "TG", passed = result.tags.contains("TG"))
                    ServiceChip(name = "GPT", passed = result.tags.contains("GPT"))
                    ServiceChip(name = "GEM", passed = result.tags.contains("GEM"))
                }
            }
        }
    }
}

@Composable
private fun PortBadge(port: Int) {
    val (label, bg, border, color) = when (port) {
        53 -> Quad("53 DNS", Color(0xFF2B0A0E), Color(0xFFEF4444), Color(0xFFFF3344))
        443 -> Quad("443", Color(0xFF1F1F1F), Color(0xFF444444), Color.White)
        else -> Quad("$port", Color(0xFF1A1A1A), Color(0xFF2C2C2C), TextSecondary)
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .border(0.8.dp, border, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun ProtocolBadge(protocol: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF1E1E1E))
            .border(0.8.dp, Color(0xFF333333), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = protocol,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun ServiceChip(name: String, passed: Boolean) {
    val bg = if (passed) Color(0xFF26080B) else Color(0xFF181818)
    val border = if (passed) Color(0xFFDC2626) else Color(0xFF282828)
    val textColor = if (passed) Color(0xFFFF4040) else Color(0xFF666666)

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = if (passed) "$name ✓" else "$name ✗",
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}
