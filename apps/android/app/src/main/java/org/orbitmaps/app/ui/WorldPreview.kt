package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.map.LookPalette
import org.orbitmaps.app.map.MapLook
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.map.MapWorld
import org.orbitmaps.app.map.PatternBitmaps
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors

/**
 * The preview of a world ([MapWorld]): the same little street block as the
 * colour looks' cards ([LookPreview]), drawn with the world's own effects —
 * its textures as tiled brushes from the very pixels the map uses
 * ([PatternBitmaps]), outlines, glows, centre lines and kerbs, road caps,
 * squat or tall blocks in their light, and names in the world's lettering —
 * so the card already shows the world, not only its colours. Nothing is
 * loaded; the textures are a few small images made once per card.
 */
@Composable
fun WorldPreview(look: MapLook, modifier: Modifier = Modifier) {
    val world = look.world
    if (world == null) {
        LookPreview(look, modifier)
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current.density
    val brushes = remember(look.id, density) {
        world.patterns.associate { spec ->
            val image = PatternBitmaps.bitmap(spec.draw(), density).asImageBitmap()
            spec.id to (ShaderBrush(ImageShader(image, TileMode.Repeated, TileMode.Repeated)) as Brush)
        }
    }
    val ui = if (look.base == MapTheme.NIGHT) NightColors else DayColors
    Canvas(modifier) { worldStreet(look.palette, world, brushes, ui.accent, ui.accentDeep, measurer) }
}

private fun col(rgb: Int, alpha: Float = 1f) = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF)).copy(alpha = alpha)

/** [rgb] darkened by [by] (0..1): a block's shaded side. */
private fun shade(rgb: Int, by: Float): Color {
    val c = col(rgb)
    return Color(c.red * (1 - by), c.green * (1 - by), c.blue * (1 - by))
}

private fun DrawScope.worldStreet(p: LookPalette, wd: MapWorld, brushes: Map<String, Brush>, route: Color, routeEdge: Color, measurer: TextMeasurer) {
    val w = size.width
    val h = size.height
    fun at(x: Float, y: Float) = Offset(x * w, y * h)
    fun brush(id: String?): Brush? = id?.let { brushes[it] }
    fun outline(of: String) = wd.outlines.firstOrNull { it.of == of }
    val dp = density

    // Ground: its texture, or its colour.
    brush(wd.ground)?.let { drawRect(it) } ?: drawRect(col(p.land))
    // Residential blocks, see-through where the ground's texture shows.
    val landuseAlpha = (wd.landuseOpacity ?: 1.0).toFloat()
    drawRoundRect(col(p.landuse, landuseAlpha), at(0.02f, 0.06f), Size(0.21f * w, 0.36f * h), CornerRadius(4 * dp))
    drawRoundRect(col(p.landuse, landuseAlpha), at(0.27f, 0.06f), Size(0.18f * w, 0.36f * h), CornerRadius(4 * dp))
    // A park with a wood in it.
    val parkTl = at(0.69f, 0.06f)
    val parkSize = Size(0.29f * w, 0.36f * h)
    val grass = brush(wd.fills[MapWorld.Area.GRASS])
    if (grass != null) drawRoundRect(grass, parkTl, parkSize, CornerRadius(8 * dp)) else drawRoundRect(col(p.park), parkTl, parkSize, CornerRadius(8 * dp))
    outline("park")?.let { drawRoundRect(col(it.colour), parkTl, parkSize, CornerRadius(8 * dp), style = Stroke(it.width.toFloat() * dp)) }
    val wood = brush(wd.fills[MapWorld.Area.WOOD])
    for ((r, c) in listOf(0.11f to at(0.90f, 0.22f), 0.08f to at(0.80f, 0.30f))) {
        if (wood != null) drawCircle(wood, r * h, c) else drawCircle(col(p.wood), r * h, c)
        outline("landcover-wood")?.let { drawCircle(col(it.colour), r * h, c, style = Stroke(it.width.toFloat() * dp)) }
    }
    // Water in the corner, a beach and the shore.
    val shore = Path().apply {
        moveTo(0f, 0.60f * h)
        cubicTo(0.10f * w, 0.66f * h, 0.16f * w, 0.82f * h, 0.24f * w, 1.0f * h)
        lineTo(0f, h)
        close()
    }
    val sand = brush(wd.fills[MapWorld.Area.SAND])
    if (sand != null) drawPath(shore, sand, style = Stroke(width = 6 * dp)) else drawPath(shore, col(p.sand), style = Stroke(width = 6 * dp))
    brush(wd.fills[MapWorld.Area.WATER])?.let { drawPath(shore, it) } ?: drawPath(shore, col(p.water))
    val waterEdge = outline("water")
    drawPath(shore, col(waterEdge?.colour ?: p.waterLine), style = Stroke(width = (waterEdge?.width?.toFloat() ?: 1f) * dp))

    // Buildings: flat and inked, or blocks lit from one side, coloured by height when the world does.
    val blocks = listOf(
        0.04f to 0.10f, 0.12f to 0.10f, 0.04f to 0.26f, 0.12f to 0.26f, 0.29f to 0.10f, 0.36f to 0.26f,
        0.80f to 0.58f, 0.89f to 0.58f, 0.54f to 0.84f, 0.63f to 0.84f,
    )
    val edge = outline("building")
    for ((i, xy) in blocks.withIndex()) {
        val tl = at(xy.first, xy.second)
        val sz = Size(0.065f * w, 0.12f * h)
        val rgb = wd.blocks.byHeight.takeIf { it.isNotEmpty() }?.let { it[i % it.size].second } ?: p.building
        if (!wd.blocks.flat) {
            // The shaded side, away from the light.
            val lift = (3f * wd.blocks.heightScale.toFloat()).coerceAtLeast(1.5f) * dp
            drawRect(shade(rgb, 0.35f), Offset(tl.x + lift, tl.y + lift), sz)
        }
        drawRect(col(rgb), tl, sz)
        drawRect(col(edge?.colour ?: p.buildingOutline), tl, sz, style = Stroke(width = (edge?.width?.toFloat() ?: 1f) * dp))
    }

    // The see-through texture over land, water and buildings, under the roads.
    wd.overlay?.let { o -> brush(o.pattern)?.let { drawRect(it, alpha = o.opacity.toFloat()) } }

    drawLine(
        col(p.rail), at(0.30f, 0.94f), at(1.0f, 0.94f), strokeWidth = 1.5f * dp,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5 * dp, 4 * dp)),
    )

    val cap = when (wd.roads.cap) {
        "butt" -> StrokeCap.Butt
        "square" -> StrokeCap.Square
        else -> StrokeCap.Round
    }

    // Roads: glow, edge (kerbs on the motorway), fill, centre line.
    fun road(from: Offset, to: Offset, fill: Int, casing: Int, width: Float, kind: String) {
        val fillW = width * wd.roads.fillScale.toFloat() * dp
        val caseW = (width + 2.5f * wd.roads.casingScale.toFloat()) * dp
        wd.glow?.let { g ->
            val glowColour = when (kind) {
                "highway" -> g.highway
                "major" -> g.major
                else -> null
            }
            if (glowColour != null) {
                for (f in listOf(1.0f, 0.7f, 0.45f)) {
                    drawLine(col(glowColour, g.opacity.toFloat() * 0.45f), from, to, strokeWidth = width * g.scale.toFloat() * f * dp, cap = StrokeCap.Round)
                }
            }
        }
        val kerb = wd.kerb?.takeIf { kind == "highway" }
        if (kerb != null) {
            drawLine(Color(0xFFF2F2F2), from, to, strokeWidth = caseW, cap = cap)
            drawLine(col(casing), from, to, strokeWidth = caseW, cap = cap, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5 * dp, 5 * dp)))
        } else {
            drawLine(col(casing), from, to, strokeWidth = caseW, cap = cap)
        }
        drawLine(col(fill), from, to, strokeWidth = fillW, cap = cap)
        wd.centre?.let { c ->
            val dash = when (kind) {
                "highway" -> c.highway
                "major" -> c.major
                else -> null
            }
            if (dash != null) {
                drawLine(col(dash), from, to, strokeWidth = maxOf(1f * dp, fillW * 0.14f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * dp, 3 * dp)))
            }
        }
    }
    road(at(0.25f, -0.05f), at(0.25f, 0.50f), p.minor, p.casing, 3f, "minor")
    road(at(0.75f, 0.50f), at(0.75f, 1.05f), p.minor, p.casing, 3f, "minor")
    road(at(0.46f, 0.78f), at(1.05f, 0.78f), p.service, p.casing, 2f, "minor")
    road(at(-0.05f, 0.50f), at(1.05f, 0.50f), p.primary, p.casingMajor, 5f, "major")
    road(at(0.28f, 1.08f), at(0.66f, -0.08f), p.motorway, p.casingHighway, 7f, "highway")

    // The route in the base theme's accent, as on the map: never restyled.
    val path = Path().apply {
        moveTo(0.04f * w, 0.50f * h)
        lineTo(0.75f * w, 0.50f * h)
        lineTo(0.75f * w, 0.96f * h)
    }
    drawPath(path, routeEdge, style = Stroke(width = 6.5f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, route, style = Stroke(width = 4.5f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))

    // Names in the world's lettering.
    val l = wd.labels
    fun name(text: String, topLeft: Offset, fill: Int, sizeSp: Float, strong: Boolean) {
        val shown = if (l.uppercase) text.uppercase() else text
        val weight = if (l.bold || strong) FontWeight.Bold else FontWeight.Medium
        val base = TextStyle(fontSize = sizeSp.sp, fontWeight = weight, letterSpacing = (l.spacing ?: 0.0).toFloat().em)
        val halo = (l.haloWidth ?: 1.5).toFloat() * 2f * dp
        drawText(measurer, shown, topLeft, base.copy(color = col(p.halo), drawStyle = Stroke(width = halo, join = StrokeJoin.Round)))
        drawText(measurer, shown, topLeft, base.copy(color = col(fill)))
    }
    name("Riverside", at(0.03f, 0.13f), p.labelStrong, 13f, true)
    name("Market St", at(0.04f, 0.33f), p.label, 11f, false)
    name("Bay", at(0.03f, 0.80f), p.waterLabel, 11f, false)
}
