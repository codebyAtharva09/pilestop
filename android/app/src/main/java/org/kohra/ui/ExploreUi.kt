package org.kohra.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.kohra.geo.RoadAhead
import org.kohra.nav.NavSession
import org.kohra.nav.Place
import org.kohra.nav.Places

/** The floating search bar: opens the search panel. */
@Composable
fun SearchBar(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.fillMaxWidth().height(54.dp).clickable(onClick = onOpen),
        shape = RoundedCornerShape(28.dp), color = KohraColors.Card, tonalElevation = 6.dp, shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = KohraColors.TextMuted)
            Text("Search destination", color = KohraColors.TextMuted, fontSize = 17.sp)
        }
    }
}

/** Nearby category chips; the picked one is highlighted and a second tap clears it. */
@Composable
fun CategoryChips(selected: Places.Category?, onPick: (Places.Category?) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
        items(Places.Category.entries) { c ->
            val on = c == selected
            Surface(
                Modifier.clickable { onPick(if (on) null else c) },
                shape = RoundedCornerShape(50),
                color = if (on) KohraColors.Route else KohraColors.MapChip,
                border = BorderStroke(1.dp, if (on) KohraColors.Route else KohraColors.CardRaised),
                shadowElevation = 3.dp,
            ) {
                // the picked chip is filled with the route blue, so its text is the on-blue colour (white on light: 4.5:1)
                Text(
                    c.label, Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    color = if (on) KohraColors.OnRoute else KohraColors.Text, fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

/**
 * The parked home screen says what the app is for before anything a maps app would show: what it warns about, one button,
 * and, once running, whether a warning can actually arrive. [status] is null while Fog Drive is off.
 */
@Composable
fun HomeCard(status: String?, ready: Boolean, onStart: () -> Unit, onSearch: () -> Unit, modifier: Modifier = Modifier, note: String? = null) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = KohraColors.Card, tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("KOHRA ALERT", Modifier.weight(1f), color = KohraColors.TextMuted, fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = "Search destination", tint = KohraColors.TextMuted) }
            }
            Text("Stop the second crash", color = KohraColors.Text, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
            Text(
                "Built for fog. Chimes when a Kohra Alert phone ahead stops hard, and sounds the alarm once a second stop or an SOS confirms it. Parts of the Yamuna and Delhi\u2013Mumbai expressways.",
                color = KohraColors.TextMuted, fontSize = 14.sp, lineHeight = 19.sp,
            )
            if (status == null) {
                Button(
                    onClick = onStart, modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = KohraColors.Good, contentColor = KohraColors.OnGood),
                ) { Text("Start Fog Drive", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            } else {
                Text(status, color = if (ready) KohraColors.Good else KohraColors.Warn, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            if (note != null) Text(note, color = KohraColors.Text, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}

/** A compact round map control. */
@Composable
fun MapButton(onClick: () -> Unit, description: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.size(48.dp).clickable(onClickLabel = description, onClick = onClick),
        shape = CircleShape, color = KohraColors.Card, tonalElevation = 6.dp, shadowElevation = 6.dp,
    ) { Box(contentAlignment = Alignment.Center) { content() } }
}

@Composable
fun MapIconButton(icon: ImageVector, description: String, onClick: () -> Unit, tint: Color = KohraColors.Text) =
    MapButton(onClick, description) { Icon(icon, contentDescription = description, tint = tint) }

@Composable
fun MapTextButton(text: String, description: String, onClick: () -> Unit) =
    MapButton(onClick, description) { Text(text, color = KohraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp) }

/** The compass: a needle turned against the map's bearing (red tip = north); a tap turns the map north-up. */
@Composable
fun Compass(bearing: Double, onClick: () -> Unit) = MapButton(onClick, "Turn map north up") {
    val tip = KohraColors.Bad; val tail = KohraColors.TextMuted; val hub = KohraColors.Card
    Canvas(Modifier.size(26.dp).rotate(-bearing.toFloat())) {
        val w = size.width; val h = size.height
        val north = Path().apply { moveTo(w / 2, 0f); lineTo(w * 0.72f, h / 2); lineTo(w * 0.28f, h / 2); close() }
        val south = Path().apply { moveTo(w / 2, h); lineTo(w * 0.72f, h / 2); lineTo(w * 0.28f, h / 2); close() }
        drawPath(north, tip)
        drawPath(south, tail)
        drawCircle(hub, radius = w * 0.08f, center = Offset(w / 2, h / 2))
    }
}

enum class SearchTarget(val hint: String) { DEST("Search destination"), ORIGIN("Choose starting point"), STOP("Add a stop") }

/**
 * The search panel (parked only): autocomplete from Photon after a pause in typing, and before typing the saved
 * places and recent searches kept on this phone. For a starting point, "Your location" is offered only while Fog
 * Drive is on and has a fix: the app never reads the location otherwise.
 */
@Composable
fun SearchPanel(
    target: SearchTarget,
    near: RoadAhead.Point?,
    myLocation: RoadAhead.Point?,
    saved: List<Place>,
    recent: List<Place>,
    onClearRecent: () -> Unit,
    onPick: (Place?) -> Unit,          // null = "Your location"
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onCategory: ((Places.Category) -> Unit)? = null,     // nearby categories, offered before typing
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    LaunchedEffect(query) {
        status = null
        if (query.trim().length < Places.MIN_QUERY) { results = emptyList(); busy = false; return@LaunchedEffect }
        delay(500)   // wait for a pause in typing
        busy = true
        try {
            results = NavSession.search(query, near)
            if (results.isEmpty()) status = "No place found"
        } catch (e: Exception) {
            results = emptyList()
            status = "Search failed: check the connection"
        } finally {
            busy = false
        }
    }

    Surface(modifier.fillMaxSize(), color = KohraColors.Background) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Surface(shape = RoundedCornerShape(28.dp), color = KohraColors.Card) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = KohraColors.Text) }
                    TextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text(target.hint) },
                        modifier = Modifier.weight(1f).focusRequester(focus),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = KohraColors.Route)
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Clear", tint = KohraColors.TextMuted) }
                }
            }
            Spacer(Modifier.height(8.dp))
            status?.let { Text(it, Modifier.padding(8.dp), color = KohraColors.Warn) }
            LazyColumn(Modifier.fillMaxWidth()) {
                if (query.trim().length >= Places.MIN_QUERY) {
                    items(results) { p -> PlaceRow(Icons.Filled.Place, p.name, p.detail) { onPick(p) } }
                } else {
                    if (onCategory != null) item { CategoryChips(null, onPick = { c -> c?.let(onCategory) }, Modifier.padding(vertical = 6.dp)) }
                    if (target == SearchTarget.ORIGIN) {
                        item {
                            if (myLocation != null) PlaceRow(Icons.Filled.LocationOn, "Your location", "From Fog Drive's GPS") { onPick(null) }
                            else Text("Your location is used only while Fog Drive is on.", Modifier.padding(12.dp), color = KohraColors.TextMuted)
                        }
                    }
                    if (saved.isNotEmpty()) {
                        item { SectionTitle("Saved places") }
                        items(saved) { p -> PlaceRow(Icons.Filled.Star, p.name, p.detail) { onPick(p) } }
                    }
                    if (recent.isNotEmpty()) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle("Recent", Modifier.weight(1f))
                                TextButton(onClick = onClearRecent) { Text("Clear") }
                            }
                        }
                        items(recent) { p -> PlaceRow(Icons.Filled.Search, p.name, p.detail) { onPick(p) } }
                    }
                    if (saved.isEmpty() && recent.isEmpty() && target != SearchTarget.ORIGIN) {
                        item { Text("Type at least ${Places.MIN_QUERY} letters. Places you pick show up here next time.", Modifier.padding(12.dp), color = KohraColors.TextMuted) }
                    }
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp), color = KohraColors.TextMuted, fontSize = 12.sp, letterSpacing = 1.5.sp)

@Composable
fun PlaceRow(icon: ImageVector, title: String, detail: String, trailing: String? = null, onClick: () -> Unit) =
    PlaceRowLayout({ Icon(icon, contentDescription = null, tint = KohraColors.TextMuted, modifier = Modifier.size(20.dp)) }, title, detail, trailing, onClick)

/** A place in a nearby list, with the same pin symbol the map shows for its category (fuel, hospital, rest area, food). */
@Composable
fun PlacePinRow(pinKind: String, title: String, detail: String, trailing: String? = null, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dark = isDarkTheme
    val image = androidx.compose.runtime.remember(pinKind, dark) { MapIcons.pin(ctx, pinKind, dark).asImageBitmap() }
    PlaceRowLayout(
        { androidx.compose.foundation.Image(image, contentDescription = null, modifier = Modifier.size(width = 26.dp, height = 33.dp)) },
        title, detail, trailing, onClick,
    )
}

@Composable
private fun PlaceRowLayout(leading: @Composable () -> Unit, title: String, detail: String, trailing: String?, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(36.dp).background(KohraColors.CardRaised, CircleShape), contentAlignment = Alignment.Center) {
                leading()
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = KohraColors.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            trailing?.let { Text(it, color = KohraColors.TextMuted, fontSize = 13.sp) }
        }
        HorizontalDivider(Modifier.padding(start = 62.dp), color = KohraColors.CardRaised)
    }
}

@Composable
fun Gap(w: Int) = Spacer(Modifier.width(w.dp))
