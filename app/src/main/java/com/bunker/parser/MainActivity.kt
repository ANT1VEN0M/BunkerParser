package com.bunker.parser

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.app.AlertDialog
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.bunker.parser.ui.screens.MainScreen
import com.bunker.parser.ui.theme.BunkerBg
import com.bunker.parser.ui.theme.BunkerTheme
import com.bunker.parser.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            val update = ReleaseUpdateChecker.check(this@MainActivity) ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Доступно обновление v${update.version}")
                .setMessage(update.notes.ifBlank { "Вышла новая версия Бункер Парсера." })
                .setNegativeButton("ПОЗЖЕ", null)
                .setPositiveButton("ОТКРЫТЬ РЕЛИЗ") { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                }
                .show()
        }
        setContent {
            BunkerTheme {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding(),
                    color = BunkerBg
                ) {
                    MainScreen(viewModel = viewModel)
                }
            }
        }
    }
}
