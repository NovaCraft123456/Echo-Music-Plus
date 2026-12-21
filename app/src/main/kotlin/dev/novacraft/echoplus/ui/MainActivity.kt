package dev.novacraft.echoplus.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import dev.novacraft.echoplus.data.SettingsStore

private val EchoPlusColors =
    darkColorScheme(
        primary = Accent,
        secondary = AccentViolet,
        tertiary = Good,
        background = Color(0xFF08090C),
        surface = Color(0xFF14151B),
        surfaceVariant = Color(0xFF1F2029),
        onPrimary = Color(0xFF00201C),
        onBackground = Color(0xFFEDEEF3),
        onSurface = Color(0xFFEDEEF3),
        onSurfaceVariant = Color(0xFFC9CAD4),
        error = Bad,
    )

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore(this)
        setContent {
            MaterialTheme(colorScheme = EchoPlusColors) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    EchoPlusApp(store)
                }
            }
        }
    }
}
