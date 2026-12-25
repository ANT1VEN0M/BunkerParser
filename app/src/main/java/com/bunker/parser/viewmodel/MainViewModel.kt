package com.bunker.parser.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bunker.parser.BuildConfig
import com.bunker.parser.core.CheckEngine
import com.bunker.parser.core.CoreNativeManager
import com.bunker.parser.core.DiagnosticLog
import com.bunker.parser.core.UriParser
import com.bunker.parser.model.BunkerCloudFeed
import com.bunker.parser.model.CheckItem
import com.bunker.parser.model.CheckResult
import com.bunker.parser.model.CheckerStats
import com.bunker.parser.model.ParseMode
import com.bunker.parser.model.CheckerEngineType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024
private const val MAX_BACKGROUND_BYTES = 10 * 1024 * 1024

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val checkEngine = CheckEngine()
    private val startRequestActive = AtomicBoolean(false)

    private val _selectedMode = MutableStateFlow(ParseMode.MIX)
    val selectedMode: StateFlow<ParseMode> = _selectedMode.asStateFlow()

    private val _selectedEngine = MutableStateFlow(CheckerEngineType.XRAY)
    val selectedEngine: StateFlow<CheckerEngineType> = _selectedEngine.asStateFlow()

    fun setEngine(engine: CheckerEngineType) {
        if (!checkEngine.isRunning()) _selectedEngine.value = engine
    }

    private val _minServices = MutableStateFlow(1)
    val minServices: StateFlow<Int> = _minServices.asStateFlow()

    private val _strictAll4 = MutableStateFlow(false)
    val strictAll4: StateFlow<Boolean> = _strictAll4.asStateFlow()

    private val _onlyFactoryPorts = MutableStateFlow(false)
    val onlyFactoryPorts: StateFlow<Boolean> = _onlyFactoryPorts.asStateFlow()

    private val _workers = MutableStateFlow(8)
    val workers: StateFlow<Int> = _workers.asStateFlow()

    private val _timeoutSeconds = MutableStateFlow(2.5f)
    val timeoutSeconds: StateFlow<Float> = _timeoutSeconds.asStateFlow()

    private val _parsedItems = MutableStateFlow<List<CheckItem>>(emptyList())
    val parsedItems: StateFlow<List<CheckItem>> = _parsedItems.asStateFlow()

    val stats: StateFlow<CheckerStats> = checkEngine.stats
    val results: StateFlow<List<CheckResult>> = checkEngine.results

    private val _customBgPath = MutableStateFlow<String?>(null)
    val customBgPath: StateFlow<String?> = _customBgPath.asStateFlow()

    private val _isCommitDialogVisible = MutableStateFlow(false)
    val isCommitDialogVisible: StateFlow<Boolean> = _isCommitDialogVisible.asStateFlow()

    private val _isCommittingToGithub = MutableStateFlow(false)
    val isCommittingToGithub: StateFlow<Boolean> = _isCommittingToGithub.asStateFlow()

    private val _savedGithubToken = MutableStateFlow("")
    val savedGithubToken: StateFlow<String> = _savedGithubToken.asStateFlow()

    private val _savedGithubRepo = MutableStateFlow("ANT1VEN0M/Bunker-Auto-Engine")
    val savedGithubRepo: StateFlow<String> = _savedGithubRepo.asStateFlow()

    private val _savedGithubBranch = MutableStateFlow("main")
    val savedGithubBranch: StateFlow<String> = _savedGithubBranch.asStateFlow()

    private val _uiEvents = MutableSharedFlow<String>()
    val uiEvents: SharedFlow<String> = _uiEvents.asSharedFlow()

    init {
        loadSavedBackground()
        loadSavedGithubPrefs()
        loadSavedCheckPrefs()
    }

    private fun loadSavedCheckPrefs() {
        try {
            val prefs = getApplication<Application>().getSharedPreferences("bunker_parser_prefs", Context.MODE_PRIVATE)
            _workers.value = prefs.getInt("workers", 8).coerceIn(2, 12)
            _timeoutSeconds.value = prefs.getFloat("timeout", 2.5f).coerceIn(1.0f, 6.0f)
            _onlyFactoryPorts.value = prefs.getBoolean("only_factory_ports", false)
        } catch (_: Exception) {}
    }

    fun diagnosticReport(): String = DiagnosticLog.report(getApplication())

    fun copyDiagnosticReport() {
        val context = getApplication<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("BunkerParser diagnostics", diagnosticReport()))
        viewModelScope.launch { _uiEvents.emit("Диагностика скопирована в буфер обмена") }
    }

    fun saveDiagnosticReport(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val report = diagnosticReport()
                context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    output.write(report.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("Не удалось открыть файл для записи")
                _uiEvents.emit("Диагностика сохранена в TXT")
            } catch (e: Exception) {
                _uiEvents.emit("Ошибка сохранения логов: ${e.localizedMessage ?: e.message}")
            }
        }
    }

    private fun loadSavedGithubPrefs() {
        try {
            val context = getApplication<Application>()
            val prefs = context.getSharedPreferences("bunker_parser_prefs", Context.MODE_PRIVATE)
            // Personal access tokens are never persisted in plain SharedPreferences.
            prefs.edit().remove("github_token").apply()
            _savedGithubToken.value = ""
            _savedGithubRepo.value = prefs.getString("github_repo", "ANT1VEN0M/Bunker-Auto-Engine").orEmpty().ifEmpty {
                "ANT1VEN0M/Bunker-Auto-Engine"
            }
            _savedGithubBranch.value = prefs.getString("github_branch", "main").orEmpty().ifEmpty {
                "main"
            }
        } catch (_: Exception) {}
    }

    private fun loadSavedBackground() {
        try {
            val context = getApplication<Application>()
            val bgFile = File(context.filesDir, "custom_background.jpg")
            if (bgFile.exists() && bgFile.length() > 0) {
                _customBgPath.value = bgFile.absolutePath
            }
        } catch (_: Exception) {}
    }

    private fun readLimitedText(input: InputStream, maxBytes: Int): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBytes) {
                throw IllegalStateException("Данные превышают лимит ${maxBytes / (1024 * 1024)} МБ")
            }
            output.write(buffer, 0, count)
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    fun setCustomBackground(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val bgFile = File(context.filesDir, "custom_background.jpg")
            val tempFile = File(context.filesDir, "custom_background.jpg.tmp")
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Не удалось открыть файл")
                input.use { stream ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_BACKGROUND_BYTES) {
                                throw IllegalStateException("Файл фона слишком большой (макс. 10 МБ)")
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                if (tempFile.length() <= 0) {
                    throw IllegalStateException("Пустой файл фона")
                }
                if (bgFile.exists()) bgFile.delete()
                if (!tempFile.renameTo(bgFile)) {
                    tempFile.copyTo(bgFile, overwrite = true)
                    tempFile.delete()
                }
                _customBgPath.value = bgFile.absolutePath
                _uiEvents.emit("Фон приложения обновлен 🖼️")
            } catch (e: Exception) {
                tempFile.delete()
                _uiEvents.emit("Ошибка установки фона: ${e.message}")
            }
        }
    }

    fun resetCustomBackground() {
        try {
            val context = getApplication<Application>()
            val bgFile = File(context.filesDir, "custom_background.jpg")
            if (bgFile.exists()) {
                bgFile.delete()
            }
            _customBgPath.value = null
            viewModelScope.launch {
                _uiEvents.emit("Фон сброшен к стандартному 🖤")
            }
        } catch (e: Exception) {
            viewModelScope.launch {
                _uiEvents.emit("Ошибка сброса фона: ${e.message}")
            }
        }
    }

    fun setMode(mode: ParseMode) {
        _selectedMode.value = mode
        _minServices.value = mode.defaultMinServices
        _strictAll4.value = mode.defaultStrict4
    }

    fun setMinServices(count: Int) {
        val coerced = count.coerceIn(1, 4)
        _minServices.value = coerced
        _strictAll4.value = (coerced >= 4)
    }

    fun setStrictAll4(value: Boolean) {
        _strictAll4.value = value
        _minServices.value = if (value) 4 else 1
    }

    fun setOnlyFactoryPorts(enabled: Boolean) {
        _onlyFactoryPorts.value = enabled
        saveSetting("only_factory_ports", enabled)
    }

    fun setWorkers(count: Int) {
        val value = count.coerceIn(2, 12)
        _workers.value = value
        saveSetting("workers", value)
    }

    fun setTimeout(seconds: Float) {
        val value = seconds.coerceIn(1.0f, 6.0f)
        _timeoutSeconds.value = value
        saveSetting("timeout", value)
    }

    private fun saveSetting(key: String, value: Any) {
        try {
            val prefs = getApplication<Application>().getSharedPreferences("bunker_parser_prefs", Context.MODE_PRIVATE)
            val editor = prefs.edit()
            when (value) {
                is Int -> editor.putInt(key, value)
                is Float -> editor.putFloat(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
            }
            editor.apply()
        } catch (_: Exception) {}
    }

    fun loadFromText(rawText: String) {
        val statsResult = UriParser.extractWithStats(rawText, deduplicate = true)
        if (statsResult.items.isEmpty()) {
            DiagnosticLog.event("IMPORT rejected | source=text-or-clipboard | parsed=0 | previous list preserved")
            viewModelScope.launch {
                _uiEvents.emit("Не найдено поддерживаемых конфигов — предыдущий список сохранён")
            }
            return
        }
        _parsedItems.value = statsResult.items
        viewModelScope.launch {
            if (statsResult.duplicatesRemoved > 0) {
                _uiEvents.emit("Загружено: ${statsResult.items.size} (отсеяно ${statsResult.duplicatesRemoved} дублей)")
            } else {
                _uiEvents.emit("Загружено конфигов: ${statsResult.items.size}")
            }
        }
    }

    fun loadFromFileUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                    readLimitedText(stream, MAX_IMPORT_BYTES)
                } ?: ""
                val statsResult = UriParser.extractWithStats(content, deduplicate = true)
                if (statsResult.items.isEmpty()) {
                    DiagnosticLog.event("IMPORT rejected | source=file | parsed=0 | previous list preserved")
                    _uiEvents.emit("В файле не найдено поддерживаемых конфигов — предыдущий список сохранён")
                    return@launch
                }
                _parsedItems.value = statsResult.items
                if (statsResult.duplicatesRemoved > 0) {
                    _uiEvents.emit("Загружено из файла: ${statsResult.items.size} (отсеяно ${statsResult.duplicatesRemoved} дублей)")
                } else {
                    _uiEvents.emit("Загружено из файла: ${statsResult.items.size} конфигов")
                }
            } catch (e: Exception) {
                _uiEvents.emit("Ошибка чтения файла: ${e.message}")
            }
        }
    }

    fun loadFromUrl(url: String) {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("http://", ignoreCase = true) && !trimmedUrl.startsWith("https://", ignoreCase = true)) {
            viewModelScope.launch {
                _uiEvents.emit("Ошибка: ссылка должна начинаться с http:// или https://")
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _uiEvents.emit("Загрузка подписки по ссылке 🌐...")
            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()

                val request = Request.Builder()
                    .url(trimmedUrl)
                    .header("User-Agent", "BunkerParser/${BuildConfig.VERSION_NAME} (Android)")
                    .header("Accept", "*/*")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        _uiEvents.emit("Ошибка сети: код ${response.code}")
                        return@use
                    }
                    val body = response.body?.byteStream()?.use { readLimitedText(it, MAX_IMPORT_BYTES) }.orEmpty()
                    if (body.isBlank()) {
                        _uiEvents.emit("Ошибка: пустой ответ от сервера")
                        return@use
                    }
                    val statsResult = UriParser.extractWithStats(body, deduplicate = true)
                    if (statsResult.items.isEmpty()) {
                        DiagnosticLog.event("IMPORT rejected | source=url | parsed=0 | previous list preserved")
                        _uiEvents.emit("В подписке не найдено поддерживаемых конфигов — предыдущий список сохранён")
                        return@use
                    }
                    _parsedItems.value = statsResult.items
                    if (statsResult.duplicatesRemoved > 0) {
                        _uiEvents.emit("Загружено по ссылке: ${statsResult.items.size} (отсеяно ${statsResult.duplicatesRemoved} дублей)")
                    } else {
                        _uiEvents.emit("Загружено по ссылке: ${statsResult.items.size} конфигов")
                    }
                }
            } catch (e: Exception) {
                _uiEvents.emit("Ошибка загрузки: ${e.localizedMessage ?: e.message}")
            }
        }
    }

    fun loadFromCloud(feed: BunkerCloudFeed) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiEvents.emit("☁️ Загрузка из Облака Бункера: ${feed.title}...")
            try {
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()

                var body = ""
                var statsResult: com.bunker.parser.core.ExtractionResult? = null
                // Try primary jsDelivr CDN, then GitHub Pages mirror
                for (targetUrl in listOf(feed.url, feed.mirrorUrl)) {
                    try {
                        val request = okhttp3.Request.Builder()
                            .url(targetUrl)
                            .header("User-Agent", "BunkerParser/${BuildConfig.VERSION_NAME} (Android; CloudEngine)")
                            .header("Accept", "*/*")
                            .build()

                        client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) {
                                val text = response.body?.byteStream()
                                    ?.use { readLimitedText(it, MAX_IMPORT_BYTES) }
                                    .orEmpty()
                                if (text.isNotBlank()) {
                                    body = text
                                    // Some public GitHub feeds publish URI query separators HTML-escaped.
                                    val parsed = UriParser.extractWithStats(text.replace("&amp;", "&"), deduplicate = true)
                                    if (parsed.items.isNotEmpty()) {
                                        statsResult = parsed
                                    }
                                }
                            }
                        }
                        if (statsResult != null) break
                    } catch (_: Exception) {
                        // continue to mirror
                    }
                }

                if (body.isBlank() && statsResult == null) {
                    _uiEvents.emit("❌ Не удалось загрузить [${feed.title}] из облака")
                    return@launch
                }

                val parsedResult = statsResult
                if (parsedResult == null || parsedResult.items.isEmpty()) {
                    DiagnosticLog.event("IMPORT rejected | source=cloud:${feed.title} | parsed=0 | previous list preserved")
                    _uiEvents.emit("В источнике ${feed.title} не найдено поддерживаемых конфигов — предыдущий список сохранён")
                    return@launch
                }
                val statsResultResolved = parsedResult
                _parsedItems.value = statsResultResolved.items
                if (statsResultResolved.duplicatesRemoved > 0) {
                    _uiEvents.emit("☁️ Облако [${feed.title}]: ${statsResultResolved.items.size} нод (удалено ${statsResultResolved.duplicatesRemoved} дублей)")
                } else {
                    _uiEvents.emit("☁️ Облако [${feed.title}]: ${statsResultResolved.items.size} конфигов загружено")
                }
            } catch (e: Exception) {
                _uiEvents.emit("Ошибка облака: ${e.localizedMessage ?: e.message}")
            }
        }
    }

    fun loadFromClipboard() {
        val context = getApplication<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip
        val item = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        } else ""
        if (item.isNotBlank()) {
            loadFromText(item)
        } else {
            viewModelScope.launch {
                _uiEvents.emit("Буфер обмена пуст")
            }
        }
    }

    fun startChecking() {
        if (!startRequestActive.compareAndSet(false, true)) {
            DiagnosticLog.event("CHECK start ignored | another start request is already active")
            return
        }
        val items = _parsedItems.value
        if (items.isEmpty()) {
            startRequestActive.set(false)
            viewModelScope.launch {
                _uiEvents.emit("Сначала загрузите или вставьте конфиги!")
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val context = getApplication<Application>()
                if (_selectedEngine.value == CheckerEngineType.XRAY &&
                    !CoreNativeManager.isReady() && !CoreNativeManager.initCoreEnv(context)
                ) {
                    DiagnosticLog.event("XRAY startup aborted: initCoreEnv returned false")
                    _uiEvents.emit("❌ Не удалось запустить Xray Core. Откройте логи диагностики и отправьте отчёт.")
                    return@launch
                }
                checkEngine.start(
                    context = context,
                    items = items,
                    mode = _selectedMode.value,
                    minServices = _minServices.value,
                    workers = _workers.value,
                    timeoutSec = _timeoutSeconds.value,
                    onlyFactoryPorts = _onlyFactoryPorts.value,
                    engineType = _selectedEngine.value
                )
            } finally {
                startRequestActive.set(false)
            }
        }
    }

    fun stopChecking() {
        checkEngine.stop()
    }

    fun pauseChecking() {
        checkEngine.pause()
    }

    fun resumeChecking() {
        checkEngine.resume()
    }

    fun togglePauseResume() {
        if (checkEngine.isPaused()) {
            checkEngine.resume()
        } else if (checkEngine.isRunning()) {
            checkEngine.pause()
        }
    }

    fun copyResultsToClipboard(list: List<CheckResult> = results.value) {
        val alive = list
        if (alive.isEmpty()) {
            viewModelScope.launch { _uiEvents.emit("Нет рабочих конфигов для копирования") }
            return
        }
        val exportText = checkEngine.exportSubscription(alive, _selectedMode.value)
        val context = getApplication<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText("BunkerConfigs", exportText)
        clipboard?.setPrimaryClip(clip)
        viewModelScope.launch {
            _uiEvents.emit("Скопировано ${alive.size} конфигов в буфер!")
        }
    }

    fun copySingleNode(rawUri: String) {
        val context = getApplication<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = ClipData.newPlainText("BunkerNode", rawUri)
        clipboard?.setPrimaryClip(clip)
        viewModelScope.launch {
            _uiEvents.emit("Конфиг скопирован!")
        }
    }

    fun saveResultsToDownloads(list: List<CheckResult> = results.value) {
        val alive = list
        if (alive.isEmpty()) {
            viewModelScope.launch { _uiEvents.emit("Нет рабочих конфигов для сохранения") }
            return
        }

        val exportText = checkEngine.exportSubscription(alive, _selectedMode.value)
        val fileName = _selectedMode.value.fileName

        viewModelScope.launch {
            try {
                val savedLocation = withContext(Dispatchers.IO) {
                    val context = getApplication<Application>()
                    val bytes = exportText.toByteArray(Charsets.UTF_8)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val contentValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val resolver = context.contentResolver
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                            ?: return@withContext null
                        try {
                            val stream = resolver.openOutputStream(uri)
                                ?: error("Не удалось открыть поток записи")
                            stream.use { it.write(bytes) }
                            "Downloads/$fileName"
                        } catch (e: Exception) {
                            runCatching { resolver.delete(uri, null, null) }
                            throw e
                        }
                    } else {
                        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        try {
                            if (!downloadsDir.exists()) downloadsDir.mkdirs()
                            val targetFile = File(downloadsDir, fileName)
                            FileOutputStream(targetFile).use { it.write(bytes) }
                            "Downloads/$fileName"
                        } catch (_: SecurityException) {
                            val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                                ?: context.filesDir
                            if (!fallbackDir.exists()) fallbackDir.mkdirs()
                            val fallbackFile = File(fallbackDir, fileName)
                            FileOutputStream(fallbackFile).use { it.write(bytes) }
                            fallbackFile.absolutePath
                        }
                    }
                }

                if (savedLocation != null) {
                    _uiEvents.emit("Успешно сохранено: $savedLocation")
                } else {
                    _uiEvents.emit("Не удалось записать файл")
                }
            } catch (e: Exception) {
                _uiEvents.emit("Ошибка сохранения: ${e.message}")
            }
        }
    }

    fun getExportText(list: List<CheckResult> = results.value): String {
        return checkEngine.exportSubscription(list, _selectedMode.value)
    }

    fun showCommitDialog() {
        _isCommitDialogVisible.value = true
    }

    fun hideCommitDialog() {
        _isCommitDialogVisible.value = false
    }

    fun commitToGithub(
        token: String,
        repo: String,
        branch: String,
        targetFile: String,
        commitMessage: String,
        exportList: List<CheckResult> = results.value
    ) {
        val alive = exportList
        if (alive.isEmpty()) {
            viewModelScope.launch { _uiEvents.emit("❌ Нет рабочих конфигов для отправки!") }
            return
        }

        val trimmedToken = token.trim()
        if (trimmedToken.isEmpty()) {
            viewModelScope.launch { _uiEvents.emit("❌ Введите GitHub Token (PAT)!") }
            return
        }

        val cleanRepo = repo.trim().ifEmpty { "ANT1VEN0M/Bunker-Auto-Engine" }
        val cleanBranch = branch.trim().ifEmpty { "main" }
        val cleanFile: String = targetFile.trim().ifEmpty {
            when (_selectedMode.value) {
                ParseMode.MIX -> "mix.txt"
                ParseMode.BS -> "bs.txt"
                ParseMode.CS -> "gold.txt"
            }
        }
        val repoPattern = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        val branchPattern = Regex("^[A-Za-z0-9._/-]+$")
        val filePattern = Regex("^[A-Za-z0-9._-]+$")
        if (!repoPattern.matches(cleanRepo) || cleanRepo.contains("..")) {
            viewModelScope.launch { _uiEvents.emit("❌ Неверный формат репозитория (нужно owner/repo)") }
            return
        }
        if (!branchPattern.matches(cleanBranch) || cleanBranch.contains("..") || cleanBranch.startsWith("/") || cleanBranch.endsWith("/")) {
            viewModelScope.launch { _uiEvents.emit("❌ Неверное имя ветки") }
            return
        }
        if (!filePattern.matches(cleanFile) || cleanFile.contains("..")) {
            viewModelScope.launch { _uiEvents.emit("❌ Неверное имя файла (без папок и ..)") }
            return
        }

        val context = getApplication<Application>()
        val prefs = context.getSharedPreferences("bunker_parser_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .remove("github_token")
            .putString("github_repo", cleanRepo)
            .putString("github_branch", cleanBranch)
            .apply()

        _savedGithubToken.value = ""
        _savedGithubRepo.value = cleanRepo
        _savedGithubBranch.value = cleanBranch

        viewModelScope.launch(Dispatchers.IO) {
            _isCommittingToGithub.value = true
            _uiEvents.emit("⏳ Отправка коммита в GitHub [$cleanRepo:$cleanBranch]...")

            try {
                val exportText = checkEngine.exportSubscription(alive, _selectedMode.value)
                val client = OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(25, TimeUnit.SECONDS)
                    .build()

                // 1. Commit raw .txt file (sub/$cleanFile)
                val rawPath = "sub/$cleanFile"
                val rawSuccess = pushFileToGithub(client, trimmedToken, cleanRepo, cleanBranch, rawPath, exportText, commitMessage)

                // 2. Commit base64 .txt file (sub/${baseName}_b64.txt)
                val baseName = cleanFile.removeSuffix(".txt")
                val b64FileName = "${baseName}_b64.txt"
                val b64Path = "sub/$b64FileName"
                val b64Success = if (b64Path == rawPath) {
                    false
                } else {
                    val b64Content = android.util.Base64.encodeToString(exportText.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                    pushFileToGithub(
                        client, trimmedToken, cleanRepo, cleanBranch, b64Path, b64Content,
                        "$commitMessage (Base64)", alreadyBase64 = true
                    )
                }

                if (rawSuccess && b64Success) {
                    _isCommitDialogVisible.value = false
                    _uiEvents.emit("🚀 Успешно закоммичено в $cleanRepo ($cleanFile и $b64FileName)!")
                } else if (rawSuccess) {
                    _isCommitDialogVisible.value = false
                    _uiEvents.emit("🚀 Закоммичено в $cleanRepo ($cleanFile)!")
                } else {
                    _uiEvents.emit("❌ Ошибка отправки коммита. Проверьте права токена (repo/contents)!")
                }
            } catch (e: Exception) {
                _uiEvents.emit("❌ Ошибка GitHub API: ${e.localizedMessage ?: e.message}")
            } finally {
                _isCommittingToGithub.value = false
            }
        }
    }

    private fun pushFileToGithub(
        client: OkHttpClient,
        token: String,
        repo: String,
        branch: String,
        path: String,
        fileContent: String,
        commitMessage: String,
        alreadyBase64: Boolean = false
    ): Boolean {
        val apiUrl = "https://api.github.com/repos/$repo/contents/$path?ref=$branch"

        var sha: String? = null
        val getRequest = Request.Builder()
            .url(apiUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "BunkerParser-Android")
            .get()
            .build()

        try {
            client.newCall(getRequest).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    sha = runCatching {
                        com.google.gson.JsonParser.parseString(body).asJsonObject.get("sha")?.asString
                    }.getOrNull()
                } else if (response.code != 404) {
                    return false
                }
            }
        } catch (_: Exception) {
            return false
        }

        val putUrl = "https://api.github.com/repos/$repo/contents/$path"
        val contentBase64 = if (alreadyBase64) {
            fileContent
        } else {
            android.util.Base64.encodeToString(fileContent.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        }

        val payload = com.google.gson.JsonObject().apply {
            addProperty("message", commitMessage)
            addProperty("content", contentBase64)
            addProperty("branch", branch)
            if (!sha.isNullOrBlank()) {
                addProperty("sha", sha)
            }
        }

        val requestBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val putRequest = Request.Builder()
            .url(putUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "BunkerParser-Android")
            .put(requestBody)
            .build()

        client.newCall(putRequest).execute().use { response ->
            return response.isSuccessful || response.code in 200..204
        }
    }

    fun clear() {
        stopChecking()
        _parsedItems.value = emptyList()
        checkEngine.clearResults()
    }
}
