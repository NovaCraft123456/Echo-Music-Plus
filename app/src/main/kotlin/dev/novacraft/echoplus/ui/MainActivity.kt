package dev.novacraft.echoplus.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import dev.novacraft.echoplus.data.SettingsStore

private val EchoPlusColors =
    darkColorScheme(
        primary = Color(0xFF7CE0D3),
        secondary = Color(0xFFB9A7FF),
        background = Color(0xFF0B0B0E),
        surface = Color(0xFF14141A),
        surfaceVariant = Color(0xFF1E1E26),
        onPrimary = Color(0xFF00201C),
        onBackground = Color(0xFFE8E8EE),
        onSurface = Color(0xFFE8E8EE),
    )

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore(this)
        setContent {
            MaterialTheme(colorScheme = EchoPlusColors) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    var revision by remember { mutableIntStateOf(0) }
                    Dashboard(
                        store = store,
                        revision = revision,
                        onChanged = { revision++ },
                    )
                }
            }
        }
    }
}

@Composable
fun EchoPlusTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = EchoPlusColors, content = content)
}
