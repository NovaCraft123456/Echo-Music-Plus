package dev.novacraft.echoplus.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import dev.novacraft.echoplus.data.SettingsStore

private val EchoPlusColors =
    darkColorScheme(
        primary = Accent,
        secondary = AccentViolet,
        tertiary = AccentPink,
        background = Night,
        surface = Color(0xFF10141C),
        surfaceVariant = Color(0xFF1A202B),
        onPrimary = Color(0xFF06231F),
        onBackground = Ink,
        onSurface = Ink,
        onSurfaceVariant = Ink.copy(alpha = 0.78f),
        error = Bad,
    )

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = SettingsStore(this)
        setContent {
            MaterialTheme(colorScheme = EchoPlusColors) {
                Surface(color = Color.Transparent) {
                    EchoPlusApp(store)
                }
            }
        }
    }
}
