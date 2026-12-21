package com.bunker.parser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bunker.parser.core.GeoIpManager
import com.bunker.parser.model.CheckResult
import com.bunker.parser.ui.theme.BunkerCardBorder
import com.bunker.parser.ui.theme.BunkerSurface
import com.bunker.parser.ui.theme.BunkerSurfaceVariant
import com.bunker.parser.ui.theme.NeonAmber
import com.bunker.parser.ui.theme.NeonCyan
import com.bunker.parser.ui.theme.NeonGreen
import com.bunker.parser.ui.theme.NeonPurple
import com.bunker.parser.ui.theme.NeonRed
import com.bunker.parser.ui.theme.TextMuted
import com.bunker.parser.ui.theme.TextPrimary
import com.bunker.parser.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyticsBlock(
    results: List<CheckResult>,
    modifier: Modifier = Modifier
) {
    if (results.isEmpty()) return

    // Grouping by Country
    val countryStats = remember(results) {
        val counts = HashMap<String, Pair<String, Int>>() // code -> Pair(nameWithFlag, count)
        results.forEach { cr ->
            val code = cr.countryCode.ifEmpty { "OTHER" }
            val flag = if (cr.flag.isNotBlank() && cr.flag != "🌐") cr.flag else GeoIpManager.getFlagEmoji(code)
            val name = if (cr.countryName.isNotBlank() && cr.countryName != "Планета 🌐") cr.countryName else GeoIpManager.getCountryName(code)
            val label = "$flag $name".trim()
            val current = counts[code]
            if (current == null) {
                counts[code] = label to 1
            } else {
                counts[code] = current.first to (current.second + 1)
            }
        }
        counts.values.sortedByDescending { it.second }
    }

    // Grouping by Protocol
    val protocolStats = remember(results) {
        val counts = HashMap<String, Int>()
        results.forEach { cr ->
            val proto = cr.item.scheme.uppercase()
            counts[proto] = (counts[proto] ?: 0) + 1
        }
        counts.toList().sortedByDescending { it.second }
    }

    val isBsMode = remember(results) {
        results.any { cr -> cr.tags.any { it in listOf("YA", "VK", "INTL") } }
    }
    val activeServices = if (isBsMode) listOf("YA", "VK", "TG", "INTL") else listOf("YT", "TG", "GPT", "GEM")

    // Service Tiers (4/4, 3/4, 2/4, 1/4)
    val serviceTiers = remember(results, isBsMode) {
        var count4 = 0
        var count3 = 0
        var count2 = 0
        var count1 = 0
        results.forEach { cr ->
            val realServices = cr.tags.filter { it in activeServices }
            when (realServices.size) {
                4 -> count4++
                3 -> count3++
                2 -> count2++
                1 -> count1++
                else -> if (cr.tags.isNotEmpty()) count1++
            }
        }
        listOf(
            Triple("4/4 (${activeServices.joinToString("×")})", count4, Color(0xFFEF4444)),
            Triple("3 сервиса (Трио)", count3, Color.White),
            Triple("2 сервиса (Связки)", count2, Color(0xFFD4D4D4)),
            Triple("1 сервис", count1, Color(0xFF737373))
        ).filter { it.second > 0 }
    }

    // Service Reach (individual service counts)
    val serviceReach = remember(results, isBsMode) {
        activeServices.map { service ->
            service to results.count { cr -> cr.tags.contains(service) }
        }.filter { it.second > 0 }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF141414))
            .border(1.dp, Color(0xFF262626), RoundedCornerShape(12.dp))
            .padding(14.dp)
    ) {
        Column {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "АНАЛИТИКА СЕТИ",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    text = "Рабочих: ${results.size}",
                    color = Color(0xFFEF4444),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Service Tiers Section
            if (serviceTiers.isNotEmpty()) {
                Text(
                    text = "СВЯЗКИ И ДОСТУПНОСТЬ СЕРВИСОВ",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    serviceTiers.forEach { (label, count, color) ->
                        ServiceTierChip(label = label, count = count, color = color)
                    }
                    serviceReach.forEach { (service, count) ->
                        SingleServiceChip(service = service, count = count)
                    }
                }

                HorizontalDivider(
                    color = Color(0xFF262626),
                    modifier = Modifier.padding(vertical = 10.dp)
                )
            }

            // Protocols Section
            Text(
                text = "ПРОТОКОЛЫ ТУННЕЛЕЙ",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                protocolStats.forEach { (proto, count) ->
                    ProtocolChip(proto = proto, count = count, color = protocolColor(proto))
                }
            }
            val protocolTotal = protocolStats.sumOf { it.second }.coerceAtLeast(1)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(BunkerSurfaceVariant)
            ) {
                protocolStats.forEach { (proto, count) ->
                    Box(
                        modifier = Modifier
                            .weight(count.toFloat())
                            .fillMaxHeight()
                            .background(protocolColor(proto).copy(alpha = 0.85f))
                    )
                }
            }
            Text(
                text = "Доля протоколов: " + protocolStats.joinToString(" · ") { (proto, count) ->
                    "$proto ${count * 100 / protocolTotal}%"
                },
                color = TextMuted,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 5.dp)
            )

            HorizontalDivider(
                color = Color(0xFF262626),
                modifier = Modifier.padding(vertical = 10.dp)
            )

            // Countries Section
            Text(
                text = "НАЙДЕННЫЕ СТРАНЫ (${countryStats.size})",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                countryStats.forEach { (label, count) ->
                    CountryChip(label = label, count = count)
                }
            }
            val countryTotal = countryStats.sumOf { it.second }.coerceAtLeast(1)
            val topCountries = countryStats.take(5)
            if (topCountries.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                topCountries.forEach { (label, count) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            color = TextSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            modifier = Modifier.width(128.dp)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(BunkerSurfaceVariant)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction = count.toFloat() / countryTotal.toFloat())
                                    .fillMaxHeight()
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFFDC2626), Color(0xFFEF4444))
                                        )
                                    )
                            )
                        }
                        Text(
                            text = "$count",
                            color = TextPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .width(34.dp)
                                .padding(start = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun protocolColor(proto: String): Color = when (proto) {
    "VLESS" -> Color(0xFFEF4444)
    "VMESS" -> Color.White
    "TROJAN" -> Color(0xFFD4D4D4)
    "SS", "SHADOWSOCKS" -> Color(0xFF22C55E)
    "HYSTERIA2", "HY2" -> Color(0xFFFF3344)
    else -> TextPrimary
}

@Composable
private fun ServiceTierChip(
    label: String,
    count: Int,
    color: Color
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(BunkerSurfaceVariant)
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(color.copy(alpha = 0.2f))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = count.toString(),
                color = TextPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun SingleServiceChip(
    service: String,
    count: Int
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(BunkerSurfaceVariant)
            .border(1.dp, BunkerCardBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$service ✓",
            color = NeonGreen,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = count.toString(),
            color = TextSecondary,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun ProtocolChip(
    proto: String,
    count: Int,
    color: Color
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(BunkerSurfaceVariant)
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "⚡ $proto",
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(color.copy(alpha = 0.2f))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = count.toString(),
                color = TextPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun CountryChip(
    label: String,
    count: Int
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(BunkerSurfaceVariant)
            .border(1.dp, BunkerCardBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(NeonCyan.copy(alpha = 0.2f))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = count.toString(),
                color = NeonCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
