package dev.novacraft.echoplus.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.data.SettingsStore

private enum class Tab(val label: String) {
    SPATIAL("Spatial"),
    ROOM("Room"),
    HRTF("HRTF"),
    TRACKING("Tracking"),
    HEADPHONES("Headphones"),
    GESTURES("Gestures"),
    PROFILES("Profiles"),
    DIAGNOSTICS("Diagnostics"),
}

@Composable
fun Dashboard(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    var tab by remember { mutableStateOf(Tab.SPATIAL) }
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "Echo Music Plus",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )
        Text(
            "LSPosed module for Echo Music 1.4.12. Echo is never modified.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Tab.entries.forEach { t ->
                FilterChip(selected = tab == t, onClick = { tab = t }, label = { Text(t.label) })
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val currentRevision = revision
            when (tab) {
                Tab.SPATIAL -> SpatialSection(store, currentRevision, onChanged)
                Tab.ROOM -> RoomSection(store, currentRevision, onChanged)
                Tab.HRTF -> HrtfSection(store, currentRevision, onChanged)
                Tab.TRACKING -> TrackingSection(store, currentRevision, onChanged)
                Tab.HEADPHONES -> HeadphoneSection(store, currentRevision, onChanged)
                Tab.GESTURES -> GestureSection(store, currentRevision, onChanged)
                Tab.PROFILES -> ProfileSection(store, currentRevision, onChanged)
                Tab.DIAGNOSTICS -> DiagnosticsSection()
            }
            Text(" ", modifier = Modifier.padding(8.dp))
        }
    }
}
