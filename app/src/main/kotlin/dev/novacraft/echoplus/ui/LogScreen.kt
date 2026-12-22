package dev.novacraft.echoplus.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.core.LogStore
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore

/**
 * Shows the log lines that the module writes inside Echo Music, plus short notes from this app.
 * The module sends the lines by broadcast, so this works without root.
 */
@Composable
fun LogScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val moduleLog = remember(revision) { LogStore.moduleLog(context) }
    val appLog = remember(revision) { LogStore.appLog(context) }
    val updatedAt = remember(revision) { store.getLong(PrefsSchema.LOG_UPDATED_AT, 0L) }

    fun copy(text: String, label: String) {
        if (text.isBlank()) {
            message = "Nothing to copy yet."
            return
        }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("EchoMusicPlus", text))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
        message = "$label copied. Paste it into the chat."
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
    ) {
        item {
            ScreenHeader(
                "Log",
                "Tag EchoMusicPlus, straight from Echo Music's process. Copy it and send it to me.",
                eyebrow = "Diagnostics",
            )
        }
        item {
            EchoCard(
                title = "Echo Music log",
                subtitle = if (updatedAt == 0L) {
                    "No lines received yet."
                } else {
                    "Updated ${ageText(updatedAt)} \u00B7 ${moduleLog.lineSequence().count()} lines"
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        text = "Copy log",
                        icon = Icons.Rounded.ContentCopy,
                        primary = true,
                        onClick = { copy(moduleLog, "Log") },
                    )
                    GlassPill(text = "Refresh", icon = Icons.Rounded.Refresh, onClick = { onChanged() })
                    GlassPill(
                        text = "Clear",
                        icon = Icons.Rounded.Delete,
                        onClick = {
                            LogStore.clear(context)
                            message = "Log cleared."
                            onChanged()
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        text = "Copy app log",
                        icon = Icons.Rounded.ContentCopy,
                        onClick = { copy(appLog, "App log") },
                    )
                    GlassPill(
                        text = "Add a mark",
                        icon = Icons.Rounded.BookmarkAdd,
                        onClick = {
                            LogStore.appendLocal(context, "User asked for the log.")
                            onChanged()
                        },
                    )
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Accent,
                    )
                }
                GlassPanel(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                    Text(
                        moduleLog.ifBlank {
                            "Empty. The module did not send a line yet.\n\n" +
                                "This almost always means the module is not running inside Echo Music:\n" +
                                "\u2022 Enable Echo Music Plus in Vector.\n" +
                                "\u2022 Add Echo Music to the module scope.\n" +
                                "\u2022 Restart Echo Music, then open it once.\n" +
                                "\u2022 Come back here and tap Refresh."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = Ink.copy(alpha = 0.9f),
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
        item {
            EchoCard(title = "This app", subtitle = "Restart, test requests and reports. Newest last.") {
                GlassPanel(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                    Text(
                        appLog.ifBlank { "Nothing yet." },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = Ink.copy(alpha = 0.9f),
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
        item {
            EchoCard(title = "What to look for", subtitle = "The first three lines tell you the most.") {
                listOf(
                    "Loaded in echo.music.iad1tya - the module reached Echo's process.",
                    "Echo Music package loaded - the package hook point ran.",
                    "Hook install pass done - the last line shows each hook and its state.",
                    "HOOK TEST ... - the error line that Test hook writes on purpose.",
                    "No line at all - the module is off, Echo is not in scope, or Vector did not load it.",
                ).forEach { line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("\u2022", color = Accent, style = MaterialTheme.typography.bodySmall)
                        Text(line, style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.82f))
                    }
                }
            }
        }
    }
}

private fun ageText(at: Long): String {
    val diff = System.currentTimeMillis() - at
    return when {
        diff < 60_000 -> "just now"
        diff < 3_600_000 -> "${diff / 60_000} min ago"
        else -> "${diff / 3_600_000} h ago"
    }
}

/** Used by the Log tab and the Tools tab. */
fun copyToClipboard(context: Context, label: String, text: String): Boolean {
    if (text.isBlank()) return false
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}
