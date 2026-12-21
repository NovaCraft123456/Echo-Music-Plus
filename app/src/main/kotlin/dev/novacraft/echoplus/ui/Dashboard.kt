package dev.novacraft.echoplus.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.BuildConfig
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoControl
import dev.novacraft.echoplus.core.LogStore
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Dest(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    SOUND("Sound", Icons.Rounded.GraphicEq),
    BAR("Floating bar", Icons.Rounded.TouchApp),
    LOG("Log", Icons.AutoMirrored.Rounded.Notes),
    TOOLS("Tools", Icons.Rounded.Build),
}

@Composable
fun EchoPlusApp(store: SettingsStore) {
    var dest by remember { mutableStateOf(Dest.HOME) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            revision++
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Dest.entries.forEach { item ->
                    NavigationBarItem(
                        selected = dest == item,
                        onClick = { dest = item },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (dest) {
                Dest.HOME -> HomeScreen(store, revision) { revision++ }
                Dest.SOUND -> SoundScreen(store, revision) { revision++ }
                Dest.BAR -> BarScreen(store, revision) { revision++ }
                Dest.LOG -> LogScreen(store, revision) { revision++ }
                Dest.TOOLS -> ToolsScreen(store, revision) { revision++ }
            }
        }
    }
}

@Composable
private fun HomeScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val echoVersion = remember(revision) { EchoControl.versionName(context) }
    val installed = echoVersion != null
    val running = remember(revision) { EchoControl.isRunning(context) }
    val report = remember(revision) { store.getString(PrefsSchema.HOOK_REPORT, "") }
    val reportAt = remember(revision) { store.getLong(PrefsSchema.HOOK_REPORT_AT, 0L) }
    val hookLine =
        remember(report) {
            report.lineSequence()
                .firstOrNull { it.startsWith("result:") }
                ?.removePrefix("result:")
                ?.trim()
                ?: if (report.isBlank()) "No test yet" else "Report received"
        }
    val hookOk = report.contains("installed")

    fun runRestart() {
        busy = "restart"
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { EchoControl.restart(context) }
            busy = ""
            message = result.message
            LogStore.appendLocal(context, "Restart: ${result.message}")
            onChanged()
        }
    }

    fun runTest() {
        if (!installed) {
            message = "Echo Music is not installed."
            return
        }
        store.setLong(PrefsSchema.TEST_REQUEST, System.currentTimeMillis())
        LogStore.appendLocal(context, "Hook test requested.")
        EchoControl.launch(context)
        message =
            "Test requested, and Echo Music was opened so the module can answer. The report appears " +
                "below in about two seconds. If nothing comes back, open the Log tab:" +
                " an empty log means the module is not running in Echo."
        Toast.makeText(context, "Hook test requested", Toast.LENGTH_SHORT).show()
        onChanged()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp),
    ) {
        item {
            ScreenHeader(
                "Echo Music Plus",
                "${BuildConfig.VERSION_NAME} \u00B7 module for Echo Music 1.4.12",
            )
        }
        item {
            EchoCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        if (installed) "Echo installed" else "Echo missing",
                        if (installed) Good else Bad,
                    )
                    StatusPill(
                        if (hookOk) "Hooks live" else "No hook report",
                        if (hookOk) Good else Warn,
                    )
                    if (running == true) StatusPill("Echo open", Accent)
                }
                InfoRow("Echo Music version", echoVersion ?: "not installed")
                InfoRow(
                    "Version supported",
                    if (Compat.isSupportedVersion(echoVersion)) "yes" else "not verified",
                )
                InfoRow("Last hook test", if (reportAt == 0L) "never" else ageText(reportAt))
                Text(
                    hookLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                )
            }
        }
        item {
            EchoCard(title = "Quick actions", subtitle = "Both work from this app only.") {
                Button(
                    onClick = { runTest() },
                    enabled = busy.isEmpty() && installed,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Test hook and write a log line") }
                OutlinedButton(
                    onClick = { runRestart() },
                    enabled = busy.isEmpty() && installed,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy == "restart") "Restarting..." else "Restart Echo Music") }
                OutlinedButton(
                    onClick = {
                        val ok = EchoControl.launch(context)
                        message = if (ok) "Echo Music started." else "Could not open Echo Music."
                    },
                    enabled = installed,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Open Echo Music") }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    )
                }
            }
        }
        item {
            EchoCard(
                title = "Switches",
                subtitle = "Everything is off by default. Turn on only what you need.",
            ) {
                SwitchRow(
                    "Module features",
                    "Master switch. Off leaves Echo fully unchanged.",
                    store.getBool(PrefsSchema.MASTER_ENABLED, true),
                ) { store.setBool(PrefsSchema.MASTER_ENABLED, it); onChanged() }
                SwitchRow(
                    "Spatial audio",
                    "Binaural virtual room on headphones",
                    store.getBool(PrefsSchema.SPATIAL_ENABLED, false),
                ) { store.setBool(PrefsSchema.SPATIAL_ENABLED, it); onChanged() }
                SwitchRow(
                    "Floating bar bubble menu",
                    "Long-press the bar, then swipe",
                    store.getBool(PrefsSchema.BUBBLES_ENABLED, false),
                ) { store.setBool(PrefsSchema.BUBBLES_ENABLED, it); onChanged() }
                SwitchRow(
                    "Tab gestures",
                    "Double and triple tap on a tab",
                    store.getBool(PrefsSchema.GESTURES_ENABLED, false),
                ) { store.setBool(PrefsSchema.GESTURES_ENABLED, it); onChanged() }
            }
        }
        item {
            EchoCard(title = "First run", subtitle = "Short checklist.") {
                listOf(
                    "Install this APK. Keep the official Echo Music installed.",
                    "Open Vector, enable Echo Music Plus, and add Echo Music to its scope.",
                    "Reboot the phone, then open Echo Music once.",
                    "Come back here and tap Test hook. A report must appear in this app.",
                    "Play a track, then turn on spatial audio in the Sound tab.",
                ).forEachIndexed { index, line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${index + 1}.", color = Accent, style = MaterialTheme.typography.bodyMedium)
                        Text(line, style = MaterialTheme.typography.bodyMedium)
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
