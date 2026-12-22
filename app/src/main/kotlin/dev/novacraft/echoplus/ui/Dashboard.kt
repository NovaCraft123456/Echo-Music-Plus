package dev.novacraft.echoplus.ui

import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.BuildConfig
import dev.novacraft.echoplus.core.Compat
import dev.novacraft.echoplus.core.EchoControl
import dev.novacraft.echoplus.core.LogStore
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.RemotePrefsBridge
import dev.novacraft.echoplus.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun EchoPlusApp(store: SettingsStore) {
    var dest by rememberSaveable(stateSaver = DestSaver) { mutableStateOf(Dest.HOME) }
    var revision by remember { mutableIntStateOf(0) }
    // Settings and log writes refresh the UI immediately through the preference listener (user
    // actions, broadcast reports, remote bridge sync). The slower timer only runs on Home, where
    // live process state like "Echo open" is shown, so other tabs do not wake up twice a second.
    DisposableEffect(store) {
        val prefs = store.raw
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(dest) {
        if (dest == Dest.HOME) {
            while (true) {
                delay(3000)
                revision++
            }
        }
    }
    val navEnabled = store.getBool(PrefsSchema.NAV_ENABLED, true)
    val config = store.navConfig()
    AuroraBackground {
        Column(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = dest,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    val enter =
                        fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(340, easing = FastOutSlowInEasing)) { it / 22 }
                    val exit =
                        fadeOut(tween(140)) +
                            slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 30 }
                    enter togetherWith exit
                },
                label = "tabContent",
            ) { target ->
                Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    when (target) {
                        Dest.HOME -> HomeScreen(store, revision) { revision++ }
                        Dest.SOUND -> SoundScreen(store, revision) { revision++ }
                        Dest.ROOM -> RoomScreen(store, revision) { revision++ }
                        Dest.NAV -> NavbarScreen(store, revision) { revision++ }
                        Dest.LOG -> LogScreen(store, revision) { revision++ }
                        Dest.TOOLS -> ToolsScreen(store, revision) { revision++ }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp),
            ) {
                if (navEnabled) {
                    LiquidGlassNavBar(selected = dest, onSelect = { dest = it }, config = config)
                } else {
                    ClassicNavBar(selected = dest, onSelect = { dest = it })
                }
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
    val sync = remember(revision) { RemotePrefsBridge.status }
    val hookLine =
        remember(report) {
            report.lineSequence()
                .firstOrNull { it.startsWith("result:") }
                ?.removePrefix("result:")
                ?.trim()
                ?: if (report.isBlank()) "No test yet" else "Report received"
        }
    // Only the explicit result line counts; hook detail lines also contain "installed".
    val hookOk = hookLine.contains("at least one hook is live")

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
                "below in about two seconds. If nothing comes back, open the Log tab."
        Toast.makeText(context, "Hook test requested", Toast.LENGTH_SHORT).show()
        onChanged()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 24.dp),
    ) {
        item {
            // Hero header with the app mark.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Accent, AccentViolet, AccentPink)))
                        .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = Color(0xFF05141A),
                        modifier = Modifier.size(27.dp),
                    )
                }
                Column {
                    Text(
                        "Echo Music Plus",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                    )
                    Text(
                        "Version ${BuildConfig.VERSION_NAME} \u00B7 for Echo Music 1.4.12",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.copy(alpha = 0.62f),
                    )
                }
            }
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
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KeyValueBadge("Echo Music", echoVersion ?: "not installed", if (installed) Good else Bad)
                    KeyValueBadge(
                        "Spatial audio",
                        if (store.getBool(PrefsSchema.SPATIAL_ENABLED, false)) "on" else "off",
                        Accent,
                    )
                    KeyValueBadge(
                        "Live preview",
                        if (store.getBool(PrefsSchema.SPATIAL_ENABLED, false)) "ready" else "in Sound",
                        AccentViolet,
                    )
                }
                InfoRow(
                    "Version supported",
                    if (Compat.isSupportedVersion(echoVersion)) "yes" else "not verified",
                )
                InfoRow("Last hook test", if (reportAt == 0L) "never" else ageText(reportAt))
                InfoRow("Settings sync", sync)
                Text(
                    hookLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.65f),
                )
            }
        }
        item {
            EchoCard(
                title = "Quick actions",
                subtitle = "Both work from this app only.",
                icon = Icons.Rounded.Bolt,
            ) {
                GlassButton(
                    text = if (hookOk) "Test hook again" else "Test hook",
                    onClick = { runTest() },
                    enabled = busy.isEmpty() && installed,
                    primary = true,
                    icon = Icons.Rounded.PlayCircle,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(
                        text = if (busy == "restart") "Restarting..." else "Restart Echo",
                        onClick = { runRestart() },
                        enabled = busy.isEmpty() && installed,
                        icon = Icons.Rounded.RestartAlt,
                        modifier = Modifier.weight(1f),
                    )
                    GlassButton(
                        text = "Open Echo",
                        onClick = {
                            val ok = EchoControl.launch(context)
                            message = if (ok) "Echo Music started." else "Could not open Echo Music."
                        },
                        enabled = installed,
                        icon = Icons.Rounded.RocketLaunch,
                        modifier = Modifier.weight(1f),
                    )
                    GlassButton(
                        text = "Show in Echo Music",
                        onClick = {
                            val ok = EchoControl.showInEcho(context)
                            message = if (ok) "Echo Music was opened from its package launcher." else "Could not open Echo Music."
                        },
                        enabled = installed,
                        icon = Icons.Rounded.OpenInNew,
                        modifier = Modifier.weight(1f),
                    )
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink.copy(alpha = 0.72f),
                    )
                }
            }
        }
        item {
            EchoCard(
                title = "Switches",
                subtitle = "Everything is off by default except the navbar.",
                icon = Icons.Rounded.Tune,
            ) {
                SwitchRow(
                    "Module features",
                    "Master switch. Off leaves Echo fully unchanged.",
                    store.getBool(PrefsSchema.MASTER_ENABLED, true),
                ) { store.setBool(PrefsSchema.MASTER_ENABLED, it); onChanged() }
                SwitchRow(
                    "Spatial audio",
                    "Binaural virtual room, applies live in Sound",
                    store.getBool(PrefsSchema.SPATIAL_ENABLED, false),
                ) { store.setBool(PrefsSchema.SPATIAL_ENABLED, it); onChanged() }
                SwitchRow(
                    "Liquid glass navbar",
                    "Bubble that grows and drags across tabs",
                    store.getBool(PrefsSchema.NAV_ENABLED, true),
                ) { store.setBool(PrefsSchema.NAV_ENABLED, it); onChanged() }
                SwitchRow(
                    "Tab gestures",
                    "Double and triple taps on Echo's bottom bar. Pick actions in the Navbar tab.",
                    store.getBool(PrefsSchema.GESTURES_ENABLED, false),
                ) { store.setBool(PrefsSchema.GESTURES_ENABLED, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "New in 0.8.0",
                subtitle = "DSP correctness and navbar fixes.",
                icon = Icons.Rounded.AutoAwesome,
                accent = AccentViolet,
            ) {
                listOf(
                    "\u2726 Live preview: hear your settings before you play a song.",
                    "\u2726 Spectrum bars: see the processed sound move.",
                    "\u2726 Liquid glass navbar: long-press an icon and drag the bubble.",
                    "\u2726 Icon jump, flip or turn on tab switch.",
                    "\u2726 Canonical 1 to 8 channel map shared by the renderer and passthrough.",
                    "\u2726 Sliding-max look-ahead limiter with a hard ceiling.",
                    "\u2726 Bit-exact stereo passthrough; 5.1 and 7.1 fold down when off or bypassed.",
                    "\u2726 Controls apply mid-track when the audio proxy is attached (see Tools).",
                ).forEach { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.82f))
                }
            }
        }
        item {
            EchoCard(title = "First run", subtitle = "Short checklist.") {
                listOf(
                    "Install this APK. Keep the official Echo Music installed.",
                    "Open Vector, enable Echo Music Plus, and add Echo Music to its scope.",
                    "Reboot the phone, then open Echo Music once.",
                    "Come back here and tap Test hook. A report must appear in this app.",
                    "Open Sound, pick a sample and press play. Then try the Sound presets.",
                ).forEachIndexed { index, line ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${index + 1}.", color = Accent, style = MaterialTheme.typography.bodyMedium)
                        Text(line, style = MaterialTheme.typography.bodyMedium, color = Ink.copy(alpha = 0.88f))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(4.dp)) }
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
