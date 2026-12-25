package com.bunker.parser.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import com.bunker.parser.R
import com.bunker.parser.BuildConfig
import com.bunker.parser.model.BunkerCloudFeed
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bunker.parser.model.CheckResult
import com.bunker.parser.model.ParseMode
import com.bunker.parser.model.CheckerEngineType
import com.bunker.parser.ui.components.AnalyticsBlock
import com.bunker.parser.ui.components.ConfigCard
import com.bunker.parser.ui.components.CyberHud
import com.bunker.parser.ui.theme.BunkerBg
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
import com.bunker.parser.ui.util.ImageUtils
import com.bunker.parser.viewmodel.MainViewModel

private enum class ResultSort(val label: String) {
    QUALITY("ОЦЕНКА"),
    PING("ПИНГ"),
    COUNTRY("СТРАНА"),
    PROTOCOL("ПРОТОКОЛ")
}

@Composable
fun MainScreen(
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    val selectedMode by viewModel.selectedMode.collectAsState()
    val selectedEngine by viewModel.selectedEngine.collectAsState()
    val minServices by viewModel.minServices.collectAsState()
    val strictAll4 by viewModel.strictAll4.collectAsState()
    val workers by viewModel.workers.collectAsState()
    val timeoutSec by viewModel.timeoutSeconds.collectAsState()
    val onlyFactoryPorts by viewModel.onlyFactoryPorts.collectAsState()
    val parsedItems by viewModel.parsedItems.collectAsState()
    val stats by viewModel.stats.collectAsState()
    val results by viewModel.results.collectAsState()
    val customBgPath by viewModel.customBgPath.collectAsState()

    val isCommitDialogVisible by viewModel.isCommitDialogVisible.collectAsState()
    val isCommittingToGithub by viewModel.isCommittingToGithub.collectAsState()
    val savedGithubToken by viewModel.savedGithubToken.collectAsState()
    val savedGithubRepo by viewModel.savedGithubRepo.collectAsState()
    val savedGithubBranch by viewModel.savedGithubBranch.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var protocolFilter by remember { mutableStateOf("ALL") }
    var countryFilter by remember { mutableStateOf("ALL") }
    var sortMode by remember { mutableStateOf(ResultSort.QUALITY) }
    var cloudExpanded by remember { mutableStateOf(false) }

    val filteredResults = remember(results, searchQuery, protocolFilter, countryFilter, sortMode) {
        val query = searchQuery.trim().lowercase()
        val base = results.filter { cr ->
            val matchesQuery = query.isEmpty() ||
                cr.item.host.contains(query, ignoreCase = true) ||
                cr.item.origRemark.contains(query, ignoreCase = true) ||
                cr.finalRemark.contains(query, ignoreCase = true) ||
                cr.countryName.contains(query, ignoreCase = true) ||
                cr.countryCode.contains(query, ignoreCase = true) ||
                cr.item.scheme.contains(query, ignoreCase = true)
            val matchesProtocol = protocolFilter == "ALL" || cr.item.scheme.equals(protocolFilter, ignoreCase = true)
            val matchesCountry = when (countryFilter) {
                "ALL" -> true
                "OTHER" -> cr.countryCode.isBlank()
                else -> cr.countryCode.equals(countryFilter, ignoreCase = true)
            }
            matchesQuery && matchesProtocol && matchesCountry
        }
        when (sortMode) {
            ResultSort.QUALITY -> base.sortedWith(
                compareByDescending<CheckResult> { it.qualityScore }
                    .thenBy { if (it.speedMs > 0) it.speedMs else Long.MAX_VALUE }
            )
            ResultSort.PING -> base.sortedWith(
                compareBy<CheckResult> { if (it.speedMs > 0) it.speedMs else Long.MAX_VALUE }
                    .thenByDescending { it.qualityScore }
            )
            ResultSort.COUNTRY -> base.sortedWith(
                compareBy<CheckResult> { it.countryName.ifBlank { "Планета" } }
                    .thenByDescending { it.qualityScore }
            )
            ResultSort.PROTOCOL -> base.sortedWith(
                compareBy<CheckResult> { it.item.scheme }
                    .thenByDescending { it.qualityScore }
            )
        }
    }
    val protocolOptions = remember(results) {
        results.map { it.item.scheme.lowercase() }.distinct().sorted()
    }
    val countryOptions = remember(results) {
        val map = linkedMapOf<String, Pair<String, Int>>()
        results.forEach { cr ->
            val code = cr.countryCode.ifBlank { "OTHER" }
            val label = if (code == "OTHER") "🌐 Другие"
            else "${cr.flag.ifBlank { "🌐" }} ${cr.countryName.ifBlank { code }}".trim()
            val prev = map[code]
            map[code] = label to ((prev?.second ?: 0) + 1)
        }
        map.entries.sortedByDescending { it.value.second }.map { it.key to it.value.first }
    }

    var showSettings by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var inputUrlText by remember { mutableStateOf("") }

    var githubTokenText by remember(savedGithubToken) { mutableStateOf(savedGithubToken) }
    var githubRepoText by remember(savedGithubRepo) { mutableStateOf(savedGithubRepo) }
    var githubBranchText by remember(savedGithubBranch) { mutableStateOf(savedGithubBranch) }
    var githubTargetFile by remember(selectedMode) {
        mutableStateOf(
            when (selectedMode) {
                ParseMode.MIX -> "mix.txt"
                ParseMode.BS -> "bs.txt"
                ParseMode.CS -> "gold.txt"
            }
        )
    }
    var githubCommitMsg by remember(githubTargetFile) {
        mutableStateOf("Update $githubTargetFile via BunkerParser Android")
    }

    val customBgBitmap = remember(customBgPath) {
        ImageUtils.loadScaledBitmap(customBgPath)
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { viewModel.loadFromFileUri(it) }
    }

    val bgPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { viewModel.setCustomBackground(it) }
    }

    val diagnosticsSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        uri?.let { viewModel.saveDiagnosticReport(it) }
    }

    LaunchedEffect(Unit) {
        viewModel.uiEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Background layer: custom image or default cyberpunk dark
        if (customBgBitmap != null) {
            Image(
                bitmap = customBgBitmap,
                contentDescription = "Фон приложения",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Cyber dimming overlay for perfect contrast & readability
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xD9090909),
                                Color(0xE6090909),
                                Color(0xF2090909)
                            )
                        )
                    )
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF0B0B0B),
                                Color(0xFF121212),
                                Color(0xFF080808)
                            )
                        )
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0x2EE50914),
                                    Color(0x14991B1B),
                                    Color.Transparent
                                ),
                                radius = 900f
                            )
                        )
                )
            }
        }

        // Master scrollable list covering entire screen with bottom dock inset
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            contentPadding = PaddingValues(top = 16.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Item 1: Top App Bar / Header (Minimalist & Powerful)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.bunker_logo),
                            contentDescription = "Bunker Logo",
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, Color(0xFF333333), RoundedCornerShape(10.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "BUNKER PARSER",
                                    color = TextPrimary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 1.1.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFFE50914))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "v${BuildConfig.VERSION_NAME}",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            Text(
                                text = "Скорость · Мощность · Точный отбор",
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    // Header Right Actions (Settings & Wallpaper only - No clutter)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Copyable diagnostics
                        IconButton(
                            onClick = { showDiagnostics = true },
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF141414))
                                .border(1.dp, Color(0xFF282828), RoundedCornerShape(8.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Логи диагностики",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        // Settings button
                        IconButton(
                            onClick = { showSettings = !showSettings },
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (showSettings) Color(0xFF2A0A0E) else Color(0xFF141414))
                                .border(1.dp, if (showSettings) Color(0xFFDC2626) else Color(0xFF282828), RoundedCornerShape(8.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Настройки",
                                tint = if (showSettings) Color(0xFFEF4444) else TextSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }

                        // Wallpaper picker button
                        IconButton(
                            onClick = { bgPickerLauncher.launch("image/*") },
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (customBgPath != null) Color(0xFF2A0A0E) else Color(0xFF141414))
                                .border(1.dp, if (customBgPath != null) Color(0xFFDC2626) else Color(0xFF282828), RoundedCornerShape(8.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Wallpaper,
                                contentDescription = "Фон",
                                tint = if (customBgPath != null) Color(0xFFEF4444) else TextSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // Item 2: Mode Selector Tabs (Tactical Red & Black)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF141414))
                        .border(1.dp, Color(0xFF282828), RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ParseMode.entries.forEach { mode ->
                        val isSelected = mode == selectedMode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) {
                                        Brush.horizontalGradient(
                                            listOf(
                                                Color(0xFFDC2626),
                                                Color(0xFF991B1B)
                                            )
                                        )
                                    } else {
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF181818), Color(0xFF181818))
                                        )
                                    }
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) Color(0xFFEF4444) else Color(0xFF262626),
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { viewModel.setMode(mode) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${mode.title} ${mode.heart}",
                                color = if (isSelected) Color.White else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Item 2.1: Factory / Anti-Jammer Quick Banner (When BS is selected)
            if (selectedMode == ParseMode.BS) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF141414))
                            .border(1.dp, if (onlyFactoryPorts) Color(0xFFDC2626) else Color(0xFF282828), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "🏭", fontSize = 18.sp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Анти-глушилка (Режим Завод / Проходная)",
                                    color = if (onlyFactoryPorts) Color(0xFFEF4444) else TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Оставлять только порты 443 и 53 (DNS)",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        Switch(
                            checked = onlyFactoryPorts,
                            onCheckedChange = { viewModel.setOnlyFactoryPorts(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BunkerBg,
                                checkedTrackColor = Color(0xFFDC2626),
                                uncheckedThumbColor = TextMuted,
                                uncheckedTrackColor = BunkerSurfaceVariant
                            )
                        )
                    }
                }
            }

            // Item 2.5: Filter Services Card (Black & Red Tactical)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF141414))
                        .border(1.dp, Color(0xFF282828), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "ФИЛЬТР СЕРВИСОВ",
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Text(
                            text = when (minServices) {
                                1 -> "1+ (Все живые связки) ⌄"
                                2 -> "2+ (Дуэты и выше) ⌄"
                                3 -> "3+ (Трио и 4/4) ⌄"
                                else -> if (selectedMode == ParseMode.BS) "4/4 (Строгий YA×VK×TG×INTL) ⌄" else "4/4 (Строгий YT×TG×GPT×GEM) ⌄"
                            },
                            color = Color(0xFFEF4444),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val filterTiers = listOf(
                            1 to "1+ Все",
                            2 to "2+ Связки",
                            3 to "3+ Трио",
                            4 to "4/4 Строго"
                        )
                        filterTiers.forEach { (count, label) ->
                            val isSelected = minServices == count
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (isSelected) Color(0xFF2B0A0E) else Color(0xFF181818)
                                    )
                                    .border(
                                        1.dp,
                                        if (isSelected) Color(0xFFDC2626) else Color(0xFF262626),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { viewModel.setMinServices(count) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = if (isSelected) Color(0xFFEF4444) else TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (isSelected) {
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Item 3: Settings collapsible panel
            item {
                AnimatedVisibility(
                    visible = showSettings,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF141414))
                            .border(1.dp, BunkerCardBorder, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "ДВИЖОК ПРОВЕРКИ",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(CheckerEngineType.XRAY, CheckerEngineType.MIHOMO).forEach { engine ->
                                val selected = selectedEngine == engine
                                OutlinedButton(
                                    onClick = { viewModel.setEngine(engine) },
                                    modifier = Modifier.weight(1f),
                                    enabled = !stats.isRunning,
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (selected) Color(0xFF2A0A0E) else Color.Transparent,
                                        contentColor = if (selected) Color(0xFFEF4444) else TextSecondary
                                    )
                                ) {
                                    Text(engine.title, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Text(
                            text = if (selectedEngine == CheckerEngineType.XRAY)
                                "Проверка только Xray. Mihomo не запускается."
                            else "Проверка только Mihomo. Xray не запускается.",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                        HorizontalDivider(
                            color = BunkerCardBorder,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )

                        // Custom Background Settings Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Фоновое изображение",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (customBgPath != null) "Установлено фото из галереи" else "Стандартный чёрно-красный стиль",
                                    color = if (customBgPath != null) Color(0xFFEF4444) else TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (customBgPath != null) {
                                    OutlinedButton(
                                        onClick = { viewModel.resetCustomBackground() },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444))
                                    ) {
                                        Text("Сброс", fontSize = 11.sp)
                                    }
                                }
                                OutlinedButton(
                                    onClick = { bgPickerLauncher.launch("image/*") },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                                ) {
                                    Icon(Icons.Default.Wallpaper, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (customBgPath != null) "Сменить" else "Галерея", fontSize = 11.sp)
                                }
                            }
                        }

                        HorizontalDivider(
                            color = BunkerCardBorder,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )

                        // Strict 4/4 Toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Строгий отбор 4/4 сервисов",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Только ноды прошедшие все 4 сервиса",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = strictAll4,
                                onCheckedChange = { viewModel.setStrictAll4(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFFDC2626),
                                    uncheckedThumbColor = TextMuted,
                                    uncheckedTrackColor = BunkerSurfaceVariant
                                )
                            )
                        }

                        HorizontalDivider(
                            color = BunkerCardBorder,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )

                        // Factory Ports (443 and 53) Toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Фильтр портов 443 и 53 (Завод / Анти-глушилка)",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Отсекать порты 9000+, оставляя только 443 (HTTPS) и 53 (DNS) для пробива вышек у заводов",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = onlyFactoryPorts,
                                onCheckedChange = { viewModel.setOnlyFactoryPorts(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFFDC2626),
                                    uncheckedThumbColor = TextMuted,
                                    uncheckedTrackColor = BunkerSurfaceVariant
                                )
                            )
                        }

                        HorizontalDivider(
                            color = BunkerCardBorder,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )

                        Text(
                            if (selectedEngine == CheckerEngineType.XRAY)
                                "Xray: VLESS/VMess/Trojan/SS/Hysteria2 · транспорт TCP/WS/gRPC/XHTTP/HTTPUpgrade/KCP · Reality/TLS."
                            else "Mihomo: VLESS/VMess/Trojan/SS/Hysteria2/Hysteria/TUIC/AnyTLS · транспорт WS/gRPC/XHTTP/H2/HTTP/HTTPUpgrade.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Неподдерживаемые выбранным движком узлы пропускаются до проверки и учитываются в статистике.",
                            color = TextMuted,
                            fontSize = 10.sp
                        )

                        HorizontalDivider(
                            color = BunkerCardBorder,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )

                        // Worker pool slider
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Потоки проверки (2–12)", color = TextSecondary, fontSize = 12.sp)
                            Text("$workers", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = workers.toFloat(),
                            onValueChange = { viewModel.setWorkers(it.toInt()) },
                            valueRange = 2f..12f,
                            steps = 9,
                            enabled = !stats.isRunning,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color(0xFFDC2626),
                                inactiveTrackColor = BunkerSurfaceVariant
                            )
                        )
                        Text(
                            "Оба движка используют выбранный размер пула (2–12). Меньше потоков — стабильнее на слабом устройстве.",
                            color = TextMuted,
                            fontSize = 10.sp
                        )

                        HorizontalDivider(
                            color = BunkerCardBorder,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )

                        // Timeout Slider
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Таймаут TCP-фильтра Xray", color = TextSecondary, fontSize = 12.sp)
                            Text(String.format("%.1f сек", timeoutSec), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = timeoutSec,
                            onValueChange = { viewModel.setTimeout(it) },
                            valueRange = 1.0f..5.0f,
                            steps = 7,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color(0xFF888888),
                                inactiveTrackColor = BunkerSurfaceVariant
                            )
                        )
                        Text(
                            "TCP-префильтр Xray; Mihomo использует внутренний лимит 4.5 с на URL-тест.",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }

            // Item 3.5: Bunker Cloud — public Russian VPN subscriptions from GitHub
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF101010)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF343434))
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("☁️", fontSize = 13.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    "ОБЛАКО БУНКЕРА",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp
                                )
                            }
                            Text(
                                "GITHUB FEEDS",
                                color = Color(0xFFB8B8B8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Публичные подписки сообщества РФ. Выбери источник — ноды загрузятся в парсер:",
                            color = Color(0xFFA3A3A3),
                            fontSize = 10.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val visibleFeeds = if (cloudExpanded) BunkerCloudFeed.entries else BunkerCloudFeed.entries.take(6)
                        visibleFeeds.chunked(2).forEachIndexed { rowIndex, feeds ->
                            if (rowIndex > 0) Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                feeds.forEach { feed ->
                                    OutlinedButton(
                                        onClick = { viewModel.loadFromCloud(feed) },
                                        modifier = Modifier.weight(1f).height(38.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = Color(0xFF171717),
                                            contentColor = Color.White
                                        ),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF454545))
                                    ) {
                                        Text(
                                            "${feed.iconEmoji} ${feed.title}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                                if (feeds.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { cloudExpanded = !cloudExpanded },
                            modifier = Modifier.fillMaxWidth().height(40.dp),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color(0xFF141414),
                                contentColor = TextSecondary
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2A2A2A))
                        ) {
                            Text(
                                if (cloudExpanded) "Свернуть источники ⌃" else "Показать все ${BunkerCloudFeed.entries.size} источников ⌄",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Item 4: Input buttons row (TXT, Clipboard, URL)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { filePickerLauncher.launch("text/plain") },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFF141414),
                            contentColor = TextPrimary
                        ),
                        border = ButtonDefaults.outlinedButtonBorder.copy(
                            brush = Brush.horizontalGradient(
                                listOf(Color(0xFF333333), Color(0xFF444444))
                            )
                        )
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFFD4D4D4))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("TXT", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = { viewModel.loadFromClipboard() },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFF141414),
                            contentColor = TextPrimary
                        ),
                        border = ButtonDefaults.outlinedButtonBorder.copy(
                            brush = Brush.horizontalGradient(
                                listOf(Color(0xFF333333), Color(0xFF444444))
                            )
                        )
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFFD4D4D4))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Буфер", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = { showUrlDialog = true },
                        modifier = Modifier
                            .weight(1.15f)
                            .height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFF1C0A0D),
                            contentColor = TextPrimary
                        ),
                        border = ButtonDefaults.outlinedButtonBorder.copy(
                            brush = Brush.horizontalGradient(
                                listOf(Color(0xFFDC2626), Color(0xFF991B1B))
                            )
                        )
                    ) {
                        Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFFEF4444))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("По URL 🌐", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Item 4.5: Supported import formats hint
            item {
                Text(
                    text = "Импорт: URI (VLESS/VMess/Trojan/SS/Hysteria2/Hysteria/TUIC/AnyTLS), Base64-подписки, Xray JSON outbounds, Mihomo YAML, HTML-разэкранирование. Дубли отсекаются автоматически.",
                    color = TextMuted,
                    fontSize = 10.sp
                )
            }

            // Item 5: Node count info (if loaded)
            if (parsedItems.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Загружено нод: ${parsedItems.size}",
                            color = NeonGreen,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        IconButton(
                            onClick = { viewModel.clear() },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Default.Clear,
                                contentDescription = "Очистить",
                                tint = TextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // Item 6: Master Action Button (Start / Pause / Resume / Stop)
            item {
                if (stats.isRunning) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Pause / Resume Main Button
                        Button(
                            onClick = { viewModel.togglePauseResume() },
                            modifier = Modifier
                                .weight(2.5f)
                                .height(50.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (stats.isPaused) Color(0xFF262626) else Color(0xFF404040)
                            )
                        ) {
                            Icon(
                                imageVector = if (stats.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (stats.isPaused) "ПРОДОЛЖИТЬ ▶" else "ПАУЗА ⏸",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 1.sp,
                                color = Color.White
                            )
                        }

                        // Stop / Reset Button
                        OutlinedButton(
                            onClick = { viewModel.stopChecking() },
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            border = ButtonDefaults.outlinedButtonBorder.copy(
                                brush = Brush.horizontalGradient(
                                    listOf(Color(0xFFDC2626), Color(0xFF991B1B))
                                )
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("СТОП", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }
                    }
                } else {
                    Button(
                        onClick = { viewModel.startChecking() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFDC2626)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "НАЧАТЬ ПАРСИНГ И ТЕСТ ⚡",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.sp,
                            color = Color.White
                        )
                    }
                }
            }

            // Item 7: Cyber HUD
            item {
                CyberHud(stats = stats)
            }

            // Item 8: Inline Export Action Buttons
            if (results.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.copyResultsToClipboard(filteredResults) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            border = ButtonDefaults.outlinedButtonBorder.copy(brush = Brush.horizontalGradient(listOf(Color(0xFF333333), Color(0xFF444444))))
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Копия TXT", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { viewModel.saveResultsToDownloads(filteredResults) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            border = ButtonDefaults.outlinedButtonBorder.copy(brush = Brush.horizontalGradient(listOf(Color(0xFFDC2626), Color(0xFF991B1B))))
                        ) {
                            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("В Загрузки", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = {
                                val text = viewModel.getExportText(filteredResults)
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, selectedMode.fileName)
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Поделиться подпиской"))
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            border = ButtonDefaults.outlinedButtonBorder.copy(brush = Brush.horizontalGradient(listOf(Color(0xFF333333), Color(0xFF444444))))
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Поделиться", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Direct GitHub Commit Action Button
                    Button(
                        onClick = { viewModel.showCommitDialog() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF991B1B)
                        )
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("ОТПРАВИТЬ КОММИТ В GITHUB 🚀", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                }

                // Item 8.5: Search, protocol/country filters and sorting
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF121212))
                            .border(1.dp, BunkerCardBorder, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "ФИЛЬТР РЕЗУЛЬТАТОВ",
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.8.sp
                            )
                            Text(
                                "Показано ${filteredResults.size} из ${results.size}",
                                color = Color(0xFFEF4444),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Поиск: страна, хост, протокол, порт…", color = TextMuted, fontSize = 11.sp) },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
                            },
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = TextPrimary),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFFDC2626),
                                unfocusedBorderColor = Color(0xFF333333),
                                cursorColor = Color(0xFFEF4444)
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Протокол", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChipBox("Все", protocolFilter == "ALL") { protocolFilter = "ALL" }
                            protocolOptions.forEach { proto ->
                                FilterChipBox(proto.uppercase(), protocolFilter == proto) { protocolFilter = proto }
                            }
                        }
                        if (countryOptions.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Страна", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChipBox("Все", countryFilter == "ALL") { countryFilter = "ALL" }
                                countryOptions.forEach { (code, label) ->
                                    FilterChipBox(label, countryFilter == code) { countryFilter = code }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Сортировка", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResultSort.entries.forEach { sort ->
                                FilterChipBox(sort.label, sortMode == sort) { sortMode = sort }
                            }
                        }
                    }
                }

                // Item 9: Live Analytics Block (filtered results)
                item {
                    if (filteredResults.isNotEmpty()) {
                        AnalyticsBlock(results = filteredResults)
                    }
                }
            }

            // Item 10: Results List Cards
            if (results.isNotEmpty() && filteredResults.isEmpty()) {
                item {
                    Text(
                        "Под выбранные фильтры ничего не попало. Измените запрос или сбросьте фильтр.",
                        color = TextMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
            itemsIndexed(filteredResults) { index, item ->
                ConfigCard(
                    result = item,
                    index = index + 1,
                    onCopy = { viewModel.copySingleNode(it) }
                )
            }
        }

        // Sticky Bottom Cyber Dock for instant export without having to scroll
        AnimatedVisibility(
            visible = results.isNotEmpty(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF0141414))
                    .border(
                        1.2.dp,
                        Brush.horizontalGradient(listOf(Color(0xFFDC2626), Color(0xFF333333), Color(0xFFDC2626))),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.copyResultsToClipboard(filteredResults) },
                        modifier = Modifier
                            .weight(1.2f)
                            .height(44.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "КОПИЯ TXT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Button(
                        onClick = { viewModel.saveResultsToDownloads() },
                        modifier = Modifier
                            .weight(1.2f)
                            .height(44.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF222222))
                    ) {
                        Icon(
                            imageVector = Icons.Default.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color(0xFFEF4444)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "СКАЧАТЬ",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    IconButton(
                        onClick = {
                            val text = viewModel.getExportText()
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, selectedMode.fileName)
                                putExtra(Intent.EXTRA_TEXT, text)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Поделиться подпиской"))
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF222222))
                            .border(1.dp, Color(0xFF333333), RoundedCornerShape(8.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Поделиться",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        if (showDiagnostics) {
            AlertDialog(
                onDismissRequest = { showDiagnostics = false },
                containerColor = Color(0xFF141414),
                title = {
                    Text(
                        text = "ЛОГИ ДИАГНОСТИКИ",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = viewModel.diagnosticReport().takeLast(12000),
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                diagnosticsSaveLauncher.launch("BunkerParser-diagnostics.txt")
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444))
                        ) {
                            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Сохранить TXT")
                        }
                        Button(
                            onClick = { viewModel.copyDiagnosticReport() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF991B1B))
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Копировать")
                        }
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { showDiagnostics = false }) {
                        Text("Закрыть")
                    }
                }
            )
        }

        // Dialog for loading subscription by URL
        if (showUrlDialog) {
            AlertDialog(
                onDismissRequest = { showUrlDialog = false },
                containerColor = Color(0xFF141414),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Загрузить по ссылке",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Вставьте прямую ссылку на подписку (HTTP/HTTPS). Автоматически поддерживается Base64 и дедупликация нод.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = inputUrlText,
                            onValueChange = { inputUrlText = it },
                            placeholder = { Text("https://example.com/sub/...", color = TextMuted, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedBorderColor = Color(0xFFDC2626),
                                unfocusedBorderColor = Color(0xFF333333),
                                cursorColor = Color(0xFFDC2626)
                            )
                        )
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                val primary = clipboard?.primaryClip
                                val clip = if (primary != null && primary.itemCount > 0) {
                                    primary.getItemAt(0).coerceToText(context)?.toString().orEmpty()
                                } else ""
                                if (clip.isNotBlank()) {
                                    inputUrlText = clip
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            border = ButtonDefaults.outlinedButtonBorder.copy(
                                brush = Brush.horizontalGradient(listOf(Color(0xFFDC2626), Color(0xFF991B1B)))
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Вставить из буфера 📋", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (inputUrlText.isNotBlank()) {
                                viewModel.loadFromUrl(inputUrlText)
                                showUrlDialog = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Загрузить ⚡", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White)
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showUrlDialog = false },
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary)
                    ) {
                        Text("Отмена", fontSize = 12.sp)
                    }
                }
            )
        }

        // Dialog for committing verified subscription to GitHub
        if (isCommitDialogVisible) {
            AlertDialog(
                onDismissRequest = { if (!isCommittingToGithub) viewModel.hideCommitDialog() },
                containerColor = Color(0xFF141414),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = null,
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Отправить в GitHub",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Прямой коммит рабочих конфигураций в репозиторий Бункера:",
                            color = TextMuted,
                            fontSize = 12.sp
                        )

                        Text("GitHub Token (PAT):", color = Color(0xFFEF4444), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("Токен скрыт и не сохраняется на устройстве.", color = TextMuted, fontSize = 10.sp)
                        OutlinedTextField(
                            value = githubTokenText,
                            onValueChange = { githubTokenText = it },
                            placeholder = { Text("ghp_...", color = TextMuted, fontSize = 11.sp) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedBorderColor = Color(0xFFEF4444),
                                unfocusedBorderColor = Color(0xFF333333)
                            )
                        )

                        Text("Репозиторий (Owner/Repo):", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = githubRepoText,
                            onValueChange = { githubRepoText = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedBorderColor = Color(0xFFEF4444),
                                unfocusedBorderColor = Color(0xFF333333)
                            )
                        )

                        Text("Файл назначения в /sub/:", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf("mix.txt", "bs.txt", "gold.txt", "discord.txt").forEach { fName ->
                                val isSel = (githubTargetFile == fName)
                                OutlinedButton(
                                    onClick = {
                                        githubTargetFile = fName
                                        githubCommitMsg = "Update $fName via BunkerParser Android"
                                    },
                                    modifier = Modifier.weight(1f).height(40.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(0.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (isSel) Color(0xFF991B1B) else Color(0xFF1E1E1E),
                                        contentColor = Color.White
                                    ),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) Color(0xFFEF4444) else Color(0xFF333333))
                                ) {
                                    Text(fName.removeSuffix(".txt"), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Text("Сообщение коммита:", color = TextMuted, fontSize = 11.sp)
                        OutlinedTextField(
                            value = githubCommitMsg,
                            onValueChange = { githubCommitMsg = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedBorderColor = Color(0xFFEF4444),
                                unfocusedBorderColor = Color(0xFF333333)
                            )
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.commitToGithub(
                                token = githubTokenText,
                                repo = githubRepoText,
                                branch = githubBranchText,
                                targetFile = githubTargetFile,
                                commitMessage = githubCommitMsg,
                                exportList = filteredResults
                            )
                        },
                        enabled = !isCommittingToGithub && githubTokenText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF991B1B)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        if (isCommittingToGithub) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Отправка...", fontSize = 12.sp, color = Color.White)
                        } else {
                            Text("Закоммитить 🚀", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color.White)
                        }
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { viewModel.hideCommitDialog() },
                        enabled = !isCommittingToGithub,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary)
                    ) {
                        Text("Отмена", fontSize = 12.sp)
                    }
                }
            )
        }
    }
}


@Composable
private fun FilterChipBox(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) Color(0xFF2B0A0E) else Color(0xFF181818))
            .border(1.dp, if (selected) Color(0xFFDC2626) else Color(0xFF2C2C2C), RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 9.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color(0xFFEF4444) else TextSecondary,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}
