package org.orbitmaps.guidance.junction

import org.orbitmaps.guidance.Point
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/** Locale-independent "%.2f": two decimals, half rounded away from zero. Keeps SVG output identical on every platform. */
private fun fmt2(v: Double): String {
    val scaled = round(v * 100.0).toLong()
    val a = abs(scaled)
    return (if (scaled < 0) "-" else "") + "${a / 100}." + (a % 100).toString().padStart(2, '0')
}

/** Colours for [toSvg]; defaults follow the night theme tokens of the web prototype. */
public data class SchematicColors(
    val background: String = "#0f1722",
    val road: String = "#3a4757",
    val roadCasing: String = "#1c2633",
    val route: String = "#3d8bff",
    val routeCasing: String = "#0b3d91",
    val arrow: String = "#ffffff",
)

/** SVG path data ("M x y L x y …") for a path scaled to [size] pixels. */
public fun SchematicPath.toSvgPathData(size: Double = 1.0): String =
    points.mapIndexed { i, p ->
        (if (i == 0) "M " else "L ") + "${fmt2(p.x * size)} ${fmt2(p.y * size)}"
    }.joinToString(" ")

/**
 * A self-contained SVG of the schematic: neutral branches, the highlighted
 * route on top and an arrow head at the exit. Meant for previews, debugging
 * and the web prototype; native UIs draw [JunctionSchematic.paths] directly.
 */
public fun JunctionSchematic.toSvg(sizePx: Int = 320, colors: SchematicColors = SchematicColors()): String {
    val s = sizePx.toDouble()
    fun f(v: Double) = fmt2(v)
    val sb = StringBuilder()
    sb.append("""<svg xmlns="http://www.w3.org/2000/svg" width="$sizePx" height="$sizePx" viewBox="0 0 $sizePx $sizePx">""")
    sb.append("""<rect width="100%" height="100%" fill="${colors.background}"/>""")
    fun stroke(p: SchematicPath, color: String, widthFactor: Double) {
        sb.append(
            """<path d="${p.toSvgPathData(s)}" fill="none" stroke="$color" stroke-width="${f(p.width * s * widthFactor)}" """ +
                """stroke-linecap="round" stroke-linejoin="round"/>""",
        )
    }
    val branchPaths = branches
    val routePaths = paths.filter { it.role != PathRole.BRANCH }
    branchPaths.forEach { stroke(it, colors.roadCasing, 1.35) }
    branchPaths.forEach { stroke(it, colors.road, 1.0) }
    routePaths.forEach { stroke(it, colors.routeCasing, 1.35) }
    routePaths.forEach { stroke(it, colors.route, 1.0) }
    arrowHead(exit, s)?.let { tri ->
        sb.append("""<polygon points="${tri.joinToString(" ") { "${f(it.x)},${f(it.y)}" }}" fill="${colors.arrow}"/>""")
    }
    sb.append("</svg>")
    return sb.toString()
}

/** Triangle at the end of the exit path, pointing along its last segment. */
private fun arrowHead(p: SchematicPath, s: Double): List<Point>? {
    if (p.points.size < 2) return null
    val tip = p.points.last() * s
    val prev = p.points[p.points.size - 2] * s
    val d = tip - prev
    val len = hypot(d.x, d.y)
    if (len == 0.0) return null
    val u = Point(d.x / len, d.y / len)
    val n = Point(-u.y, u.x)
    val l = p.width * s * 1.6
    val base = tip - u * l
    return listOf(tip, base + n * (l * 0.75), base - n * (l * 0.75))
}
