package org.orbitmaps.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.Place
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.places.PlaceShare
import org.orbitmaps.app.places.PlusCodeEncoder
import org.orbitmaps.app.search.categories.Compass
import org.orbitmaps.app.search.categories.NearbyPlace
import org.orbitmaps.app.trip.EmergencyFix
import org.orbitmaps.app.trip.EmergencyNumbers
import org.orbitmaps.app.trip.EmergencyServices
import org.orbitmaps.app.trip.HelpOrigin
import org.orbitmaps.app.trip.ParkedText
import org.orbitmaps.app.trip.ShareTexts
import org.orbitmaps.app.ui.theme.LocalOrbitColors

// ---- Where I parked --------------------------------------------------------

/**
 * "Parked 12 min ago · Walk back": a small card on the browse map while a spot
 * is remembered. The cross hides it for now (the marker stays on the map and
 * it comes back with the next spot); Clear forgets the spot. Walk back starts
 * walking directions to it. The words change on the minute, by one timer.
 */
@Composable
fun ParkedCarHost(vm: AppViewModel, units: Units) {
    val car by vm.tripSafety.parked.collectAsStateWithLifecycle()
    val spot = car ?: return
    var hidden by rememberSaveable(spot.atMs) { mutableStateOf(false) }
    if (hidden) return
    val c = LocalOrbitColors.current
    var now by remember(spot.atMs) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(spot.atMs, now) {
        delay(ParkedText.msUntilChange(now, spot.atMs))
        now = System.currentTimeMillis()
    }
    val away = vm.distanceTo(LngLat(spot.lon, spot.lat))?.let { units.distance(it).toString() }
    val line = ParkedText.ago(now, spot.atMs)
    Panel(Modifier.padding(bottom = 8.dp), shape = RoundedCornerShape(OrbitRadii.card)) {
        Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LeadingDisc { GlyphIcon(Glyph.PARKING, c.accentInk, 22.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Your car. $line" + (away?.let { ", $it away" } ?: "") }) {
                    Text("Your car", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(line, away).joinToString(" · "), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                RoundButton(onClick = { hidden = true }, background = c.inset, description = "Hide the parked car card", size = 40.dp) {
                    GlyphIcon(Glyph.CLOSE, c.text, 20.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Walk back", Modifier.weight(1f)) { vm.walkBackToCar() }
                SecondaryButton("Clear", Modifier.weight(1f)) { vm.tripSafety.clearParked() }
            }
        }
    }
}

/** "Parked here" under a dropped pin or "My location": remembers that spot as the car's. */
@Composable
fun ParkedHereButton(vm: AppViewModel, place: Place, dropped: Boolean = false) {
    // Also after the pin's title became "Near …" (places/PlacesBook.retitleDroppedPin).
    if (!org.orbitmaps.app.places.ParkedHere.offered(place, dropped)) return
    Spacer(Modifier.height(8.dp))
    SecondaryButton("Parked here", Modifier.fillMaxWidth().semantics { contentDescription = "Remember this spot as where the car is parked" }) {
        vm.parkedHere(place)
    }
}

// ---- Share ETA -------------------------------------------------------------

/** Opens the share sheet with [text] (one message, nothing is tracked). Orbit itself is left out of the list. */
fun shareText(context: Context, text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    val chooser = Intent.createChooser(send, title)
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
    runCatching { context.startActivity(chooser) }
}

/** "Share ETA" in the route overview sheet: a full-width quiet button. */
@Composable
fun ShareEtaButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Row(
        modifier
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(c.inset)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Share your arrival time", onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        GlyphIcon(Glyph.SHARE, c.text, 18.dp)
        Spacer(Modifier.width(8.dp))
        Text("Share ETA", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---- Emergency card --------------------------------------------------------

/**
 * One tap to help, fully offline: the exact position (coordinates, plus code,
 * a place nearby), "Call 112" (the number follows the country; the phone app
 * opens with it dialled, the user presses call), "Send my location by SMS"
 * (the messaging app opens with the text ready), and the nearest hospital,
 * police station and petrol station from the region pack, each with "Go".
 */
@Composable
fun EmergencyScreen(vm: AppViewModel, units: Units) {
    val c = LocalOrbitColors.current
    val context = LocalContext.current
    // The measured position only: never a simulated drive's, never the map centre.
    val real by vm.realFix.collectAsStateWithLifecycle()
    val country by vm.country.collectAsStateWithLifecycle()
    val close = { vm.tripSafety.closeEmergency() }
    BackHandler(onBack = close)
    val number = EmergencyNumbers.forCountry(country)
    // Measured again when the first fix arrives and after each 200 m (trip/HelpOrigin): positions the app already gets.
    val help by produceState<EmergencyServices?>(null, vm) {
        HelpOrigin.origins(vm.realFix.map { it?.position }).collectLatest { value = vm.tripSafety.nearestHelp(it) }
    }
    val fix = real?.position
    // The age of an old fix is said in minutes: refreshed while the card is open (one timer, gone with the card).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(EmergencyFix.TICK_MS)
            now = System.currentTimeMillis()
        }
    }
    val stale = real?.let { EmergencyFix.staleLine(it, now, units) }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(enabled = false, onClick = {})) {
        Column(
            Modifier
                .systemBarsPadding()
                .padding(12.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Panel(shape = RoundedCornerShape(OrbitRadii.card)) {
                Column(Modifier.padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Emergency", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                        RoundButton(onClick = close, background = c.inset, description = "Close emergency", size = 40.dp) {
                            GlyphIcon(Glyph.CLOSE, c.text, 20.dp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    DangerButton("Call $number", Modifier.fillMaxWidth().padding(end = 12.dp).semantics { contentDescription = "Call $number, emergency services" }) {
                        openDialer(context, number)
                    }
                }
            }
            Panel(shape = RoundedCornerShape(OrbitRadii.card)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Where you are", color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    if (fix == null || real == null) {
                        Text("Waiting for a GPS fix. Go outside or allow location in the phone's settings.", color = c.text, fontSize = 15.sp)
                    } else {
                        val coords = PlaceShare.coordinates(fix.lat, fix.lon)
                        val plus = PlusCodeEncoder.encode(fix.lat, fix.lon, 11)
                        Text(coords, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { contentDescription = "Coordinates $coords" })
                        Text("Plus code $plus", color = c.text, fontSize = 16.sp, modifier = Modifier.semantics { contentDescription = "Plus code $plus" })
                        stale?.let { Text(it, color = c.dangerInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                        help?.near?.let { Text("Near $it", color = c.muted, fontSize = 14.sp) }
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton("Send my location by SMS", Modifier.fillMaxWidth()) {
                            val asOf = if (stale != null) units.clock(real!!.timeMs) else null
                            sendSms(context, ShareTexts.sos(fix.lat, fix.lon, help?.near, asOf, real?.accuracyM, units))
                        }
                    }
                }
            }
            Panel(shape = RoundedCornerShape(OrbitRadii.card)) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Nearest help, from your offline map", color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    val h = help
                    if (h == null) {
                        Text("Looking…", color = c.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    } else if (!h.located) {
                        Text("Waiting for your location to find the nearest help.", color = c.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    } else {
                        HelpRow("Hospital", h.hospital, fix, units) { vm.goToHelp(it) }
                        HelpRow("Police", h.police, fix, units) { vm.goToHelp(it) }
                        HelpRow("Fuel", h.fuel, fix, units) { vm.goToHelp(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpRow(title: String, entry: EmergencyServices.Entry, from: LngLat?, units: Units, onGo: (NearbyPlace) -> Unit) {
    val c = LocalOrbitColors.current
    val hit = entry.place
    Row(Modifier.fillMaxWidth().minTouchHeight().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        LeadingDisc { CategoryIcon(entry.category, c.accentInk, 20.dp) }
        Spacer(Modifier.width(12.dp))
        if (hit == null) {
            Column(Modifier.weight(1f)) {
                Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (entry.available) "None found within 100 km in this region's map." else "Not in this region's download yet. An updated region adds it.",
                    color = c.muted, fontSize = 13.sp,
                )
            }
        } else {
            // Straight-line distance from the fix when there is one (it is the same list's measure from the map centre otherwise).
            val metres = from?.let { haversine(it, hit.place.position) } ?: hit.distanceM
            val distance = units.distance(metres).toString()
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "$title: ${hit.place.name}, $distance ${Compass.spoken(hit.bearingDeg)}" }) {
                Text(hit.place.name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("$title · $distance ${Compass.point(hit.bearingDeg)}", color = c.muted, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            PrimaryButton("Go", Modifier.semantics { contentDescription = "Directions to ${hit.place.name}" }) { onGo(hit) }
        }
    }
}

/** Opens the phone app with [number] dialled (ACTION_DIAL: no call permission; the user presses call). */
fun openDialer(context: Context, number: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))) }
        .onFailure { Toast.makeText(context, "No phone app on this device. The number: $number", Toast.LENGTH_LONG).show() }
}

/** Opens the messaging app with [text] ready and no recipient chosen (ACTION_SENDTO smsto: needs no permission). */
private fun sendSms(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", text)
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "No messaging app on this device.", Toast.LENGTH_LONG).show() }
}
