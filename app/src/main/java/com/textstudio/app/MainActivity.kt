package com.textstudio.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val dark = darkColorScheme(
    primary = Color(0xFFC58CFF), onPrimary = Color(0xFF260A47), secondaryContainer = Color(0xFF4A2A70),
    background = Color(0xFF0E0C14), surface = Color(0xFF17141F), surfaceVariant = Color(0xFF242030),
)
private val light = lightColorScheme(primary = Color(0xFF6B2FB3), secondaryContainer = Color(0xFFE9D7FF))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val store = ProjectStore(this)
        val renderer = Renderer(this)
        setContent {
            val systemLight = !isSystemInDarkTheme()
            var lightTheme by remember { mutableStateOf(prefs.getBoolean("light", systemLight)) }
            var language by remember { mutableStateOf(Language.entries.firstOrNull { it.name == prefs.getString("language", null) }) }
            var openId by rememberSaveable { mutableStateOf<String?>(null) }
            fun choose(value: Language) {
                language = value
                prefs.edit().putString("language", value.name).apply()
            }
            // The app draws behind the system bars, so their icons must contrast with the chosen theme.
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightTheme
                    isAppearanceLightNavigationBars = lightTheme
                }
            }
            MaterialTheme(if (lightTheme) light else dark) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        val chosen = language
                        val project = openId?.let { id -> remember(id) { store.load(id) } }
                        when {
                            chosen == null -> LanguageScreen(::choose)
                            project != null -> EditorScreen(project, chosen.strings, store, renderer) { openId = null }
                            else -> HomeScreen(
                                chosen, store, lightTheme,
                                onTheme = { lightTheme = it; prefs.edit().putBoolean("light", it).apply() },
                                onLanguage = ::choose,
                                onOpen = { openId = it.id },
                            )
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun LanguageScreen(onChoose: (Language) -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Language · भाषा", style = MaterialTheme.typography.headlineSmall)
        Language.entries.forEach { language ->
            Button({ onChoose(language) }, Modifier.fillMaxWidth()) { Text(language.title) }
        }
    }
}
