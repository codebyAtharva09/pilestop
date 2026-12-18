package org.kohra.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.stadiamaps.ferrostar.composeui.runtime.KeepScreenOnDisposableEffect
import com.stadiamaps.ferrostar.maplibreui.views.DynamicallyOrientingNavigationView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.kohra.nav.NavSession
import org.kohra.nav.Place
import org.kohra.nav.Places

/**
 * Turn-by-turn navigation in place of the map. Fog warnings keep working underneath: the full-screen alert in
 * DriveScreen draws over this, and the spoken directions go quiet while an alert is on screen.
 */
@Composable
fun NavPane(running: Boolean, alertOnScreen: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { NavSession(context) }
    DisposableEffect(session) {
        session.voice.start()
        onDispose { session.close() }
    }
    KeepScreenOnDisposableEffect()
    LaunchedEffect(alertOnScreen) { session.voice.setMuted(alertOnScreen) }

    val ui by session.viewModel.navigationUiState.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        if (query.trim().length < Places.MIN_QUERY) { results = emptyList(); return@LaunchedEffect }
        delay(600)   // wait for a pause in typing
        busy = true
        status = null
        try {
            results = session.search(query)
            if (results.isEmpty()) status = "No place found"
        } catch (e: Exception) {
            status = "Search failed: check the connection"
        } finally {
            busy = false
        }
    }

    Box(modifier) {
        DynamicallyOrientingNavigationView(
            modifier = Modifier.fillMaxSize(),
            styleUrl = NavSession.MAP_STYLE,
            viewModel = session.viewModel,
            onTapExit = { session.stop() },
        )

        if (!ui.isNavigating()) {
            Surface(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("Where to?") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { /* the search already runs while typing */ }),
                        )
                        Button(onClick = onClose) { Text("Back to map") }
                    }
                    when {
                        !running -> Text("Start Fog Drive first: navigation uses its GPS.", color = MaterialTheme.colorScheme.error)
                        busy -> Text("Searching…")
                        status != null -> Text(status!!, color = MaterialTheme.colorScheme.error)
                    }
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(results) { place ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = running) {
                                        scope.launch {
                                            status = "Finding route…"
                                            status = session.go(place)
                                            if (status == null) { query = ""; results = emptyList() }
                                        }
                                    }
                                    .padding(vertical = 10.dp),
                            ) {
                                Text(place.name, style = MaterialTheme.typography.titleMedium)
                                if (place.detail.isNotBlank()) Text(place.detail, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
