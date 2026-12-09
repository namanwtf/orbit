package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.map.LookPalette
import org.orbitmaps.app.map.MapLook
import org.orbitmaps.app.map.MapLooks
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.NightColors

/** The footnote under the gallery: how a fixed style behaves, and why the car screen keeps day and night. */
internal const val MAP_STYLE_FOOTNOTE =
    "Auto follows sunset and the phone's dark mode. Any other style stays the same day and night, also while " +
        "navigating. The route, your position and warnings keep their own colours in every style. The car screen " +
        "keeps Orbit's day and night map, so it is always easy to read while driving. Styles are built into the " +
        "app: nothing is downloaded."

/** The gallery's two groups: the worlds (first), then the colour looks. */
internal const val MAP_STYLE_WORLDS = "Worlds"
internal const val MAP_STYLE_WORLDS_NOTE = "Textures, lines and lettering"
internal const val MAP_STYLE_COLOURS = "Colours"
internal const val MAP_STYLE_COLOURS_NOTE = "The same map, recoloured"

/** The Theme row's longer note while a fixed map style decides day or night. */
internal const val MAP_STYLE_THEME_MORE = "Choose Auto in Map style to let Theme decide again."

/** The Theme row's short note while a fixed map style decides day or night; null with Auto (Theme decides). */
internal fun mapStyleThemeHint(lookId: String): String? {
    val look = MapLooks.byId(lookId)
    if (look.auto) return null
    return "Map style ${look.name} keeps the map ${if (look.base == MapTheme.NIGHT) "dark" else "light"}."
}

/** Settings › Map: the Map style row, with a small preview of the look in use; opens the gallery. */
@Composable
internal fun MapStyleRow(look: MapLook, onOpen: () -> Unit) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Choose a map style") { onOpen() }
            .minTouchHeight()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LookPreview(
            look,
            Modifier
                .width(64.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(OrbitRadii.control))
                .border(1.dp, colors.glassEdge, RoundedCornerShape(OrbitRadii.control)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Map style", color = colors.text, fontSize = 16.sp)
            Text(look.name, color = colors.muted, fontSize = 13.sp)
        }
        Text("›", color = colors.muted, fontSize = 22.sp)
    }
}

/**
 * Settings › Map › Map style: a scrolling gallery of the built-in looks
 * ([MapLooks]) in two groups, the worlds first ([MapLooks.WORLDS], previews
 * drawn with their own textures and effects, [WorldPreview]), then the
 * colour looks ([MapLooks.COLOURS]); each a card with a small preview, its
 * name, one line about it and Use / In use. Use applies at once and is saved
 * with the other settings.
 *
 * The previews are not maps: each is a stylised street block drawn on a
 * Canvas from the look's palette ([LookPreview]), so the gallery needs no
 * network, no tiles and no extra map instance.
 */
@Composable
fun MapStyleScreen(vm: AppViewModel, onBack: () -> Unit) {
    val colors = LocalOrbitColors.current
    val s by vm.settings.collectAsStateWithLifecycle()
    val current = MapLooks.byId(s.mapLook)
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().pageRoot("Map style").background(colors.panelSolid).systemBarsPadding()) {
        TopBar("Map style", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Worlds first, as their own group: each changes the map's feel, not only its colours.
            item(key = "group-worlds") { SectionLabel(MAP_STYLE_WORLDS, trailing = MAP_STYLE_WORLDS_NOTE) }
            items(MapLooks.WORLDS, key = { it.id }) { look ->
                LookCard(look, inUse = look.id == current.id) {
                    vm.updateSettings { it.copy(mapLook = look.id) }
                }
            }
            item(key = "group-colours") { SectionLabel(MAP_STYLE_COLOURS, trailing = MAP_STYLE_COLOURS_NOTE) }
            items(MapLooks.COLOURS, key = { it.id }) { look ->
                LookCard(look, inUse = look.id == current.id) {
                    vm.updateSettings { it.copy(mapLook = look.id) }
                }
            }
            item {
                Text(MAP_STYLE_FOOTNOTE, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun LookCard(look: MapLook, inUse: Boolean, onUse: () -> Unit) {
    val colors = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.panel)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.inset)
            .border(if (inUse) 2.dp else 1.dp, if (inUse) colors.accent else colors.glassEdge, shape),
    ) {
        LookPreview(look, Modifier.fillMaxWidth().height(128.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(look.name, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(look.description, color = colors.muted, fontSize = 13.sp)
            }
            Spacer(Modifier.width(12.dp))
            if (inUse) {
                Row(
                    Modifier.minTouchHeight().semantics { contentDescription = "${look.name}, in use" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(Glyph.CHECK, colors.accentInk, 18.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("In use", color = colors.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                SecondaryButton("Use", Modifier.semantics { contentDescription = "Use ${look.name}" }, singleLine = true, onClick = onUse)
            }
        }
    }
}

/**
 * The look's preview: a small built-in street block (a waterfront, a park,
 * buildings, a motorway, a main road with a route along it, side streets, a
 * railway and labels) painted from its palette. Auto shows its day and night
 * halves side by side. Drawn once per card; nothing is loaded.
 */
@Composable
fun LookPreview(look: MapLook, modifier: Modifier = Modifier) {
    if (look.world != null) {
        WorldPreview(look, modifier)
        return
    }
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        if (look.auto) {
            val half = size.width / 2f
            clipRect(right = half) { street(MapLooks.DAY_PALETTE, DayColors.accent, DayColors.accentDeep, measurer) }
            clipRect(left = half) { street(MapLooks.NIGHT_PALETTE, NightColors.accent, NightColors.accentDeep, measurer) }
            drawLine(Color.White.copy(alpha = 0.6f), Offset(half, 0f), Offset(half, size.height), strokeWidth = 1.dp.toPx())
        } else {
            val ui = if (look.base == MapTheme.NIGHT) NightColors else DayColors
            street(look.palette, ui.accent, ui.accentDeep, measurer)
        }
    }
}

private fun c(rgb: Int) = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))

/** The street block, in fractions of the card so it fills any width. */
private fun DrawScope.street(p: LookPalette, route: Color, routeEdge: Color, measurer: TextMeasurer) {
    val w = size.width
    val h = size.height
    fun at(x: Float, y: Float) = Offset(x * w, y * h)
    val round = Stroke(cap = StrokeCap.Round, join = StrokeJoin.Round)

    drawRect(c(p.land))
    // Land use: a residential block top left, a sandy strip by the water.
    drawRoundRect(c(p.landuse), at(0.02f, 0.06f), Size(0.21f * w, 0.36f * h), CornerRadius(4.dp.toPx()))
    drawRoundRect(c(p.landuse), at(0.27f, 0.06f), Size(0.18f * w, 0.36f * h), CornerRadius(4.dp.toPx()))
    // Park with a wood in it, top right.
    drawRoundRect(c(p.park), at(0.69f, 0.06f), Size(0.29f * w, 0.36f * h), CornerRadius(8.dp.toPx()))
    drawCircle(c(p.wood), 0.11f * h, at(0.90f, 0.22f))
    drawCircle(c(p.wood), 0.08f * h, at(0.80f, 0.30f))
    // Water in the bottom-left corner, a beach and the shore line.
    val shore = Path().apply {
        moveTo(0f, 0.60f * h)
        cubicTo(0.10f * w, 0.66f * h, 0.16f * w, 0.82f * h, 0.24f * w, 1.0f * h)
        lineTo(0f, h)
        close()
    }
    drawPath(shore, c(p.sand), style = Stroke(width = 6.dp.toPx()))
    drawPath(shore, c(p.water))
    drawPath(shore, c(p.waterLine), style = Stroke(width = 1.dp.toPx()))
    // Buildings, each with its outline.
    val blocks = listOf(
        0.04f to 0.10f, 0.12f to 0.10f, 0.04f to 0.26f, 0.12f to 0.26f, 0.29f to 0.10f, 0.36f to 0.26f,
        0.80f to 0.58f, 0.89f to 0.58f, 0.54f to 0.84f, 0.63f to 0.84f,
    )
    for ((x, y) in blocks) {
        val tl = at(x, y)
        val sz = Size(0.065f * w, 0.12f * h)
        drawRect(c(p.building), tl, sz)
        drawRect(c(p.buildingOutline), tl, sz, style = Stroke(width = 1.dp.toPx()))
    }
    // Railway: a dashed line along the bottom.
    drawLine(
        c(p.rail), at(0.30f, 0.94f), at(1.0f, 0.94f), strokeWidth = 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
    )
    // Roads, casings under fills: side streets, the main road, then the motorway over them.
    fun road(from: Offset, to: Offset, fill: Int, edge: Int, width: Float) {
        drawLine(c(edge), from, to, strokeWidth = (width + 2.5f).dp.toPx(), cap = StrokeCap.Round)
        drawLine(c(fill), from, to, strokeWidth = width.dp.toPx(), cap = StrokeCap.Round)
    }
    road(at(0.25f, -0.05f), at(0.25f, 0.50f), p.minor, p.casing, 3f)
    road(at(0.75f, 0.50f), at(0.75f, 1.05f), p.minor, p.casing, 3f)
    road(at(0.46f, 0.78f), at(1.05f, 0.78f), p.service, p.casing, 2f)
    road(at(-0.05f, 0.50f), at(1.05f, 0.50f), p.primary, p.casingMajor, 5f)
    road(at(0.28f, 1.08f), at(0.66f, -0.08f), p.motorway, p.casingHighway, 7f)
    // The route along the main road and down a side street, in the base theme's accent (never recoloured).
    val path = Path().apply {
        moveTo(0.04f * w, 0.50f * h)
        lineTo(0.75f * w, 0.50f * h)
        lineTo(0.75f * w, 0.96f * h)
    }
    drawPath(path, routeEdge, style = Stroke(width = 6.5.dp.toPx(), cap = round.cap, join = round.join))
    drawPath(path, route, style = Stroke(width = 4.5.dp.toPx(), cap = round.cap, join = round.join))
    // Labels with their halos: a place, a street, the water.
    label(measurer, "Riverside", at(0.03f, 0.13f), p.labelStrong, p.halo, 13f, FontWeight.Bold)
    label(measurer, "Market St", at(0.04f, 0.33f), p.label, p.halo, 11f, FontWeight.Medium)
    label(measurer, "Bay", at(0.03f, 0.80f), p.waterLabel, p.halo, 11f, FontWeight.Medium)
}

private fun DrawScope.label(measurer: TextMeasurer, text: String, topLeft: Offset, fill: Int, halo: Int, sizeSp: Float, weight: FontWeight) {
    haloText(measurer.measure(text, TextStyle(fontSize = sizeSp.sp, fontWeight = weight)), topLeft, c(fill), c(halo), 3.dp.toPx())
}

/**
 * A name with its halo: [layout] stroked [haloWidth] px wide in [halo], then
 * filled in [fill]. One layout, drawn twice with the colour and style given
 * here: measuring the text again for each pass would hand back the
 * measurer's cached layout of the first pass (the cache only tells layouts
 * apart by what changes the layout, not by colour or stroke), so the fill
 * pass would stroke the halo once more and the name would be a solid blob.
 */
internal fun DrawScope.haloText(layout: TextLayoutResult, topLeft: Offset, fill: Color, halo: Color, haloWidth: Float) {
    drawText(layout, color = halo, topLeft = topLeft, drawStyle = Stroke(width = haloWidth, join = StrokeJoin.Round))
    drawText(layout, color = fill, topLeft = topLeft, drawStyle = Fill)
}
