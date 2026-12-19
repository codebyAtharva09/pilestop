package org.kohra.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.kohra.Prefs

/** Shown once, while parked: plain-language consent, permissions, brand battery steps, vehicle type. */
@Composable
fun SetupScreen(prefs: Prefs, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var agreed by remember { mutableStateOf(false) }
    var vehicle by remember { mutableStateOf(prefs.vehicleType) }
    var locationGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        locationGranted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true || locationGranted
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Kohra Alert", style = MaterialTheme.typography.headlineLarge)
        Text("Kohra Alert warns drivers behind a vehicle that has stopped suddenly in fog.", style = MaterialTheme.typography.bodyLarge)

        Text("Setup takes about a minute: 1. agree, 2. allow location, 3. battery step, then Done. Do it while parked.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)

        Text("Where it works", style = MaterialTheme.typography.titleMedium)
        Text(
            "This is a pilot. It works on two expressway stretches only, each about 11 km: the Delhi-Mumbai Expressway near Nuh and the Yamuna Expressway near Mathura. " +
                "Anywhere else it tells you it is outside the supported roads; no warnings work there. It cannot see every stop or crash, so it never guarantees a warning.",
            style = MaterialTheme.typography.bodyMedium,
        )

        Text("What we collect and why", style = MaterialTheme.typography.titleMedium)
        Text("While Fog Drive is on we send your phone's location, speed and a random device ID to our AWS server about once a second, wherever you are. Nothing is collected when it is off.", style = MaterialTheme.typography.bodyMedium)
        Text("We use them only to warn drivers behind a stopped vehicle. Map tiles, place search and routes come from public map services, which receive the area or places you look up.", style = MaterialTheme.typography.bodyMedium)
        Text("Positions expire after 5 minutes; incident and decision logs after 7 days. AWS then erases them automatically, which can take a few days.", style = MaterialTheme.typography.bodyMedium)
        Text("We store no names or phone numbers. Use the app only if you are 18 or over.", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Advisory only. Kohra Alert cannot replace safe driving and can miss stops. " +
                "Mount the phone; nothing needs a touch while you drive.",
            style = MaterialTheme.typography.bodyMedium,
        )
        // the whole row toggles, so tapping the words works as well as tapping the box
        Row(Modifier.clickable { agreed = !agreed }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = agreed, onCheckedChange = { agreed = it })
            Text("I agree, and I am 18 or over")
        }

        Text("Permissions", style = MaterialTheme.typography.titleMedium)
        Button(onClick = {
            val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
            permissions.launch(wanted.toTypedArray())
        }, enabled = agreed) { Text(if (locationGranted) "Location allowed" else "Allow location and notifications") }
        if (!agreed) Text("Tick the box above first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        val brand = Build.MANUFACTURER
        Text("Battery setup ($brand)", style = MaterialTheme.typography.titleMedium)
        Text("Phones from some brands stop background apps. Do these once, or alerts can stop while the screen is off.")
        UiStepsList(brand)
        OutlinedButton(onClick = {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }) { Text("Open app settings") }

        Text("Vehicle", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in listOf("CAR", "BUS", "TRUCK")) {
                FilterChip(selected = vehicle == v, onClick = { vehicle = v }, label = { Text(v.lowercase().replaceFirstChar { it.uppercase() }) })
            }
        }

        if (!(agreed && locationGranted)) Text("Done turns on once you have agreed and allowed location.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = { prefs.vehicleType = vehicle; prefs.setupDone = true; onDone() },
            enabled = agreed && locationGranted,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Done") }
    }
}

@Composable
private fun UiStepsList(brand: String) {
    org.kohra.ui.UiRules.batteryStepsFor(brand).forEachIndexed { i, step -> Text("${i + 1}. $step") }
}
