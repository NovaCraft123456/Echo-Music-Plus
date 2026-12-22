package dev.novacraft.echoplus.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.BuildConfig
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoControl
import dev.novacraft.echoplus.core.LogStore
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.RemotePrefsBridge
import dev.novacraft.echoplus.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ToolsScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showSave by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var runningDetail by remember { mutableStateOf<String?>(null) }
    val report = remember(revision) { store.getString(PrefsSchema.HOOK_REPORT, "") }
    val profiles =
        remember(revision) {
            store.raw.all.keys
                .filter { it.startsWith("ep_profile_") }
                .map { it.removePrefix("ep_profile_") }
                .sorted()
        }
    val echoVersion = remember(revision) { EchoControl.versionName(context) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
    ) {
        item { ScreenHeader("Tools", "Test the hook, restart Echo, save profiles, read diagnostics.", eyebrow = "Diagnostics") }
        item {
            EchoCard(title = "Hook test", subtitle = "Asks the module inside Echo for a full report.") {
                GlassButton(
                    text = if (report.isBlank()) "Run hook test" else "Test hook again",
                    onClick = {
                        store.setLong(PrefsSchema.TEST_REQUEST, System.currentTimeMillis())
                        LogStore.appendLocal(context, "Hook test requested from Tools.")
                        EchoControl.launch(context)
                        message =
                            "Request sent. Echo Music was opened so the module can answer. The report " +
                                "appears below, and the Log tab shows the module log."
                        onChanged()
                    },
                    primary = true,
                    icon = Icons.Rounded.PlayCircle,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = if (busy) "Restarting..." else "Restart Echo",
                        onClick = {
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { EchoControl.restart(context) }
                                busy = false
                                message = result.message
                                LogStore.appendLocal(context, "Restart: ${result.message}")
                                onChanged()
                            }
                        },
                        enabled = !busy,
                        icon = Icons.Rounded.RestartAlt,
                        modifier = Modifier.weight(1f),
                    )
                    GlassButton(
                        text = if (checking) "Checking..." else "Check open",
                        onClick = {
                            checking = true
                            scope.launch {
                                val check = withContext(Dispatchers.IO) { EchoControl.checkRunning(context) }
                                checking = false
                                runningDetail = check.detail
                            }
                        },
                        enabled = !checking,
                        icon = Icons.Rounded.CheckCircle,
                        modifier = Modifier.weight(1f),
                    )
                }
                runningDetail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.copy(alpha = 0.75f),
                    )
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.8f)) }
                if (report.isBlank()) {
                    Text(
                        "No report yet. The report travels from Echo's process to this app as a " +
                            "broadcast, so it needs the module running inside Echo. Open the Log tab to " +
                            "see if the module loaded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.copy(alpha = 0.6f),
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPill(
                            text = "Copy report",
                            icon = Icons.Rounded.ContentCopy,
                            onClick = {
                                val ok = copyToClipboard(context, "EchoPlus report", report)
                                message = if (ok) "Report copied." else "Nothing to copy."
                            },
                        )
                        GlassPill(
                            text = "Test again",
                            icon = Icons.Rounded.PlayCircle,
                            onClick = {
                                store.setLong(PrefsSchema.TEST_REQUEST, System.currentTimeMillis())
                                LogStore.appendLocal(context, "Hook test requested from Tools.")
                                EchoControl.launch(context)
                                onChanged()
                            },
                        )
                    }
                    GlassPanel(modifier = Modifier.heightIn(max = 240.dp)) {
                        Text(
                            report,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = Ink.copy(alpha = 0.9f),
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
        item {
            EchoCard(title = "Profiles", subtitle = "Every value is stored in this app only.") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(text = "Save current", icon = Icons.Rounded.Save, onClick = { showSave = true })
                    GlassPill(text = "Reset all", onClick = { store.resetAll(); onChanged() })
                }
                if (profiles.isEmpty()) {
                    Text("No profiles yet.", style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.6f))
                }
                profiles.forEach { profileName ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassPill(
                            text = "Apply $profileName",
                            onClick = {
                                val json = store.getString("ep_profile_$profileName", "")
                                if (json.isNotEmpty()) {
                                    store.importJson(json)
                                    message = "Profile $profileName applied."
                                    onChanged()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        GlassPill(
                            text = "Delete",
                            icon = Icons.Rounded.Delete,
                            onClick = {
                                store.raw.edit().remove("ep_profile_$profileName").apply()
                                onChanged()
                            },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        text = "Export",
                        icon = Icons.Rounded.ContentCopy,
                        onClick = {
                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(
                                android.content.ClipData.newPlainText("EchoPlus", store.exportJson()),
                            )
                            message = "Settings copied to the clipboard."
                        },
                    )
                    GlassPill(
                        text = "Import",
                        onClick = {
                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                            val text = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                            if (text.isNotBlank()) {
                                store.importJson(text)
                                onChanged()
                                message = "Settings imported."
                            }
                        },
                    )
                }
            }
        }
        item {
            EchoCard(title = "Diagnostics", subtitle = "Facts only.") {
                InfoRow("Module version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                InfoRow("Module package", BuildConfig.APPLICATION_ID)
                InfoRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                InfoRow("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
                InfoRow("Echo Music version", echoVersion ?: "not installed")
                InfoRow(
                    "Version supported",
                    if (Compat.isSupportedVersion(echoVersion)) "yes (1.4.12)" else "not verified",
                )
                InfoRow("Scope", Compat.TARGET_PACKAGE)
                InfoRow("Settings sync", RemotePrefsBridge.status)
                InfoRow("Audio hook", "sink processor chain + player graph")
                InfoRow("Audio switch", "mid-track once the proxy is attached")
                InfoRow("Service hook", "MusicService player capture + structural fallback")
                InfoRow("Navbar bubble", "liquid glass bar in this app")
                InfoRow("Tab gestures", "touch zone on Echo's bottom bar (off by default)")
                InfoRow("Module API (declared)", "libxposed 102")
                Column {
                    Text(
                        "The hook report above shows the runtime framework name, version and API " +
                            "that Echo's process actually sees. The log is in the Log tab. It also " +
                            "exists in the manager app under tag EchoMusicPlus. The test writes one " +
                            "error line with the hook summary.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.copy(alpha = 0.65f),
                    )
                }
            }
        }
    }

    if (showSave) {
        AlertDialog(
            onDismissRequest = { showSave = false },
            containerColor = Color(0xFF11161F),
            titleContentColor = Ink,
            textContentColor = Ink,
            title = { Text("Save profile") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            store.setString("ep_profile_${name.trim()}", store.exportJson())
                            message = "Profile ${name.trim()} saved."
                        }
                        name = ""
                        showSave = false
                        onChanged()
                    },
                ) { Text("Save", color = Accent) }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Cancel", color = Ink.copy(alpha = 0.7f)) } },
        )
    }
}
