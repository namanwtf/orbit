package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.ev.EvRange
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.trip.FuelCost
import org.orbitmaps.app.trip.FuelType
import org.orbitmaps.app.trip.Vehicle
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Settings, Vehicle and trips: the fuel type, consumption and price that the
 * route options use for "≈ ₹420 fuel", and the trip diary switches. The
 * numbers are typed in the display units (km/l or mpg, per litre or gallon)
 * and kept in one fixed unit, so changing the units setting converts them.
 */
@Composable
fun VehicleSettingsContent(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val v by vm.vehicle.collectAsStateWithLifecycle()
    val diary by vm.diaryPrefs.collectAsStateWithLifecycle()
    val units by vm.units.collectAsStateWithLifecycle()
    val imperial = units.system == UnitSystem.IMPERIAL
    val consumptionUnit = FuelCost.consumptionUnit(v.fuel, imperial)
    val priceUnit = FuelCost.priceUnit(v.fuel, imperial)
    val defaultSymbol = vm.fuelSymbol(v.copy(symbol = ""))

    Label("Fuel type")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.line).padding(3.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (f in FuelType.entries) {
            val on = f == v.fuel
            Box(
                Modifier
                    .weight(1f)
                    .minTouchHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) colors.accentFill else Color.Transparent)
                    // A new fuel type changes the units of both numbers: they are asked again.
                    .selectable(selected = on, role = Role.RadioButton) { if (!on) vm.setVehicle(v.copy(fuel = f, per100 = null, price = null)) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Text(f.label, color = if (on) Color.White else colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
        }
    }
    NumberField(
        label = "Consumption ($consumptionUnit)",
        value = v.per100?.let { FuelCost.field(FuelCost.fromPer100(v.fuel, imperial, it), 1) }.orEmpty(),
        key = "${v.fuel}$imperial",
    ) { text ->
        val n = FuelCost.parseNumber(text)
        vm.setVehicle(v.copy(per100 = n?.let { FuelCost.toPer100(v.fuel, imperial, it) }))
    }
    NumberField(
        label = "Price per $priceUnit",
        value = v.price?.let { FuelCost.field(FuelCost.fromUnitPrice(v.fuel, imperial, it), 2) }.orEmpty(),
        key = "${v.fuel}$imperial",
    ) { text ->
        val n = FuelCost.parseNumber(text)
        vm.setVehicle(v.copy(price = n?.let { FuelCost.toUnitPrice(v.fuel, imperial, it) }))
    }
    TextSetting(
        label = "Currency symbol" + if (defaultSymbol.isNotEmpty()) " (default $defaultSymbol)" else "",
        value = v.symbol,
    ) { vm.setVehicle(v.copy(symbol = it.take(4))) }
    Hint("Car routes then show the estimated fuel cost. It is a rough figure from the route length and your numbers, kept on this phone.")

    Spacer(Modifier.height(6.dp))
    SwitchRow("Trip diary", diary.enabled) { vm.setDiaryPrefs(diary.copy(enabled = it)) }
    Hint("Off until you turn it on. Then every finished drive, ride or walk is added to Trips (Tracks page) with the destination, distance, time and cost, kept on this phone only. Never in Private mode, never for simulated drives.")
    SwitchRow("Keep trip routes", diary.keepRoutes) { vm.setDiaryPrefs(diary.copy(keepRoutes = it)) }
    Hint("Also keep each trip's route line (simplified), for the map and GPX export. Off: the diary holds numbers and place names only.")
}

/**
 * Settings, Vehicle and trips, Electric car: off by default. When on, the
 * range on a full charge (km or miles, per the units setting; kept in metres)
 * and the charge now, both typed by the user, for the route preview's charge
 * estimate (ev/ChargingPlan). No vehicle list, no consumption model.
 */
@Composable
fun EvSettingsContent(vm: AppViewModel) {
    val ev by vm.evCar.collectAsStateWithLifecycle()
    val units by vm.units.collectAsStateWithLifecycle()
    val imperial = units.system == UnitSystem.IMPERIAL
    Spacer(Modifier.height(6.dp))
    SwitchRow("Electric car", ev.enabled) { vm.setEvCar(ev.copy(enabled = it)) }
    Hint("Off until you turn it on. Then car routes show the estimated charge on arrival, and the charging stations in range when that is not enough.")
    if (ev.enabled) {
        NumberField(
            label = "Range on a full charge (${EvRange.unitLabel(imperial)})",
            value = ev.fullRangeM?.let { EvRange.rangeField(it, imperial) }.orEmpty(),
            key = "ev$imperial",
        ) { text -> vm.setEvCar(ev.copy(fullRangeM = EvRange.parseRange(text, imperial))) }
        NumberField(label = "Charge now (%)", value = ev.chargePct?.toString().orEmpty(), key = "ev-charge") { text ->
            vm.setEvCar(ev.copy(chargePct = EvRange.parseCharge(text)))
        }
        Hint(
            "Estimate: range × charge, arriving with at least ${EvRange.MARGIN_PCT}% spare. Use the range your car gets in everyday driving: " +
                "speed, hills, cold and air conditioning change it. Kept on this phone.",
        )
    }
}

// Label is the shared one in SettingsScreen.

@Composable
private fun Hint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun SwitchRow(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier.fillMaxWidth().toggleable(value = value, role = Role.Switch, onValueChange = onChange).minTouchHeight().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = null, colors = orbitSwitchColors())
    }
}

/** A number setting, saved when Done is pressed or the field loses focus; blank clears it. */
@Composable
private fun NumberField(label: String, value: String, key: String, onCommit: (String) -> Unit) =
    TextSetting(label, value, key, KeyboardType.Decimal, onCommit)

@Composable
private fun TextSetting(label: String, value: String, key: String = "", type: KeyboardType = KeyboardType.Text, onCommit: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    var text by remember(key) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value, key) { if (!focused) text = value }
    Label(label)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.line).padding(horizontal = 12.dp, vertical = 12.dp)) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                onCommit(text.trim())
                focus.clearFocus()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged {
                    if (focused && !it.isFocused && text.trim() != value) onCommit(text.trim())
                    focused = it.isFocused
                }
                .semantics { contentDescription = label },
        )
    }
}
