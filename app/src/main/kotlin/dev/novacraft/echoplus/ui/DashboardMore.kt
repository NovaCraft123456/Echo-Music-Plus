package dev.novacraft.echoplus.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.BuildConfig
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.data.SettingsStore

private const val PROFILE_PREFIX = "ep_profile_"

@Composable
fun ProfileSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    var showSave by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val profiles =
        remember(revision) {
            store.raw.all.keys
                .filter { it.startsWith(PROFILE_PREFIX) }
                .map { it.removePrefix(PROFILE_PREFIX) }
                .sorted()
        }

    SectionCard(
        "Profiles",
        "A profile stores every spatial, room, HRTF, headphone and gesture value in the module app.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showSave = true }) { Text("Save current") }
            OutlinedButton(onClick = { store.resetAll(); onChanged() }) { Text("Reset all") }
        }
        if (profiles.isEmpty()) {
            Text("No profiles yet.", style = MaterialTheme.typography.bodySmall)
        }
        profiles.forEach { profileName ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val json = store.getString(PROFILE_PREFIX + profileName, "")
                        if (json.isNotEmpty()) {
                            store.importJson(json)
                            onChanged()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Apply " + profileName, maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        store.raw.edit().remove(PROFILE_PREFIX + profileName).apply()
                        onChanged()
                    },
                ) {
                    Text("Delete")
                }
            }
        }
        Text(
            "Export and import use the clipboard, so no file manager is needed.",
            style = MaterialTheme.typography.bodySmall,
        )
        val context = LocalContext.current
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText("EchoPlus", store.exportJson()),
                    )
                },
            ) { Text("Export") }
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    val text = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    if (text.isNotBlank()) {
                        store.importJson(text)
                        onChanged()
                    }
                },
            ) { Text("Import") }
        }
    }

    if (showSave) {
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save profile") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            store.setString(PROFILE_PREFIX + name.trim(), store.exportJson())
                        }
                        name = ""
                        showSave = false
                        onChanged()
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun DiagnosticsSection() {
    val context = LocalContext.current
    val echoVersion =
        remember {
            runCatching {
                    context.packageManager.getPackageInfo(Compat.TARGET_PACKAGE, 0).versionName
                }
                .getOrNull()
        }
    val echoInstalled = echoVersion != null

    SectionCard(
        "Diagnostics",
        "Facts only. Hook status and DSP messages go to logcat tag EchoMusicPlus and to the LSPosed log.",
    ) {
        InfoLine("Module version", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
        InfoLine("Module package", BuildConfig.APPLICATION_ID)
        InfoLine("Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
        InfoLine("Device", Build.MANUFACTURER + " " + Build.MODEL)
        InfoLine("Echo Music installed", if (echoInstalled) "yes" else "no")
        InfoLine("Echo Music version", echoVersion ?: "-")
        InfoLine(
            "Version supported",
            if (Compat.isSupportedVersion(echoVersion)) "yes (1.4.12)" else "no - hooks may be missing",
        )
        InfoLine("Scope", Compat.TARGET_PACKAGE)
        InfoLine("Audio hook point", "DefaultAudioSink + DefaultAudioProcessorChain")
        InfoLine("Service hook point", "MusicService.createExoPlayer()")
        InfoLine("Gesture hook point", "NavController.navigate(String)")
        InfoLine("Xposed API", "libxposed 102 (minApiVersion 102)")
        Text(
            "Open LSPosed, then the module log, and filter tag EchoMusicPlus to see hook results.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
