package org.orbitmaps.app.map

/**
 * A pattern image of a map world ([MapWorld]), drawn in code: paper grain,
 * ink hatching, water ripples, pixel tiles, a coordinate grid, asphalt, kerb
 * stripes. Orbit's own procedural art; nothing is downloaded or bundled.
 *
 * [pixels] are ARGB (0xAARRGGBB), [width] × [height] art pixels, row by row.
 * On the map one repeat covers [tile] style pixels (dp) across, so a pattern
 * keeps its size on every screen ([PatternBitmaps] scales it; pixel art
 * without smoothing when [smooth] is false). The art and the tile are powers
 * of two, so the repeats meet seamlessly at every vector tile's edge.
 *
 * Pure (JVM-tested by PatternArtTest, which also checks every pixel against
 * the route's colours): the map ([PatternBitmaps]) and the gallery's preview
 * draw the same pixels.
 */
class PatternArt(val id: String, val width: Int, val height: Int, val tile: Int, val smooth: Boolean, val pixels: IntArray) {
    init {
        require(pixels.size == width * height) { "$id: ${pixels.size} pixels for $width × $height" }
    }

    /** Style pixels (dp) the image covers down: the tile scaled with the image's aspect. */
    val tileHeight: Int get() = tile * height / width

    fun at(x: Int, y: Int): Int = pixels[Math.floorMod(y, height) * width + Math.floorMod(x, width)]

    /** Every distinct ARGB value. */
    val colours: Set<Int> get() = pixels.toSet()
}

/** How a [PatternArt] is drawn; [draw] makes its pixels. */
sealed class PatternSpec(val id: String, val width: Int, val height: Int, val tile: Int, val smooth: Boolean) {
    protected abstract fun paint(r: Raster)

    fun draw(): PatternArt = Raster(width, height).also { paint(it) }.let { PatternArt(id, width, height, tile, smooth, it.px) }

    /** Specks of [specks] (picked evenly) scattered over [base] at [density] (0..1) of the pixels; [seed] fixes the scatter. */
    class Grain(id: String, val base: Int, val specks: List<Int>, val density: Double, val seed: Int, size: Int = 64, tile: Int = 64, smooth: Boolean = true) :
        PatternSpec(id, size, size, tile, smooth) {
        override fun paint(r: Raster) {
            r.fill(base)
            val rnd = Noise(seed)
            for (y in 0 until height) for (x in 0 until width) {
                if (rnd.next() < density) r.set(x, y, specks[(rnd.next() * specks.size).toInt().coerceAtMost(specks.size - 1)])
            }
        }
    }

    /** Diagonal ink lines on [base] every [spacing] art pixels ([cross]: both diagonals). */
    class Hatch(id: String, val base: Int, val ink: Int, val spacing: Int, val cross: Boolean = false, size: Int = 32, tile: Int = 32) :
        PatternSpec(id, size, size, tile, true) {
        init {
            require(size % spacing == 0) { "$id: lines must meet across the edge" }
        }

        override fun paint(r: Raster) {
            r.fill(base)
            for (y in 0 until height) for (x in 0 until width) {
                if ((x + y) % spacing == 0 || (cross && Math.floorMod(x - y, spacing) == 0)) r.set(x, y, ink)
            }
        }
    }

    /** Small wave marks ("~") in [ink] on [base], in staggered rows. */
    class Ripples(id: String, val base: Int, val ink: Int, size: Int = 32, tile: Int = 32) : PatternSpec(id, size, size, tile, true) {
        override fun paint(r: Raster) {
            r.fill(base)
            val rows = height / 8
            for (row in 0 until rows) {
                val y0 = row * 8 + 3
                var x0 = if (row % 2 == 0) 2 else 2 + width / 4
                while (x0 < width + width / 4) {
                    for ((i, dy) in WAVE.withIndex()) r.set(x0 + i, y0 + dy, ink)
                    x0 += width / 2
                }
            }
        }
    }

    /**
     * Pixel art from [rows] of characters, each a colour of [key] ('.' is
     * transparent): hand-made tiles.
     */
    class Pixels(id: String, val rows: List<String>, val key: Map<Char, Int>, tile: Int) :
        PatternSpec(id, rows.first().length, rows.size, tile, false) {
        init {
            require(rows.all { it.length == width }) { "$id: ragged rows" }
            require(rows.all { row -> row.all { it == '.' || it in key } }) { "$id: a character without a colour" }
        }

        override fun paint(r: Raster) {
            for ((y, row) in rows.withIndex()) for ((x, ch) in row.withIndex()) if (ch != '.') r.set(x, y, key.getValue(ch))
        }
    }

    /**
     * A see-through grid: [line] every [every] art pixels, [major] on the
     * image's own edges (every [width]), and optional scan lines [scan] every
     * [scanEvery] rows. Lines are ARGB with their own alpha.
     */
    class Grid(id: String, val line: Int, val every: Int, val major: Int, val scan: Int = 0, val scanEvery: Int = 0, size: Int = 128, tile: Int = 128) :
        PatternSpec(id, size, size, tile, true) {
        init {
            require(size % every == 0) { "$id: lines must meet across the edge" }
            require(scanEvery == 0 || size % scanEvery == 0) { "$id: scan lines must meet across the edge" }
        }

        override fun paint(r: Raster) {
            if (scanEvery > 0) for (y in 0 until height step scanEvery) for (x in 0 until width) r.set(x, y, scan)
            for (y in 0 until height) for (x in 0 until width) {
                when {
                    x == 0 || y == 0 -> r.set(x, y, major)
                    x % every == 0 || y % every == 0 -> r.set(x, y, line)
                }
            }
        }
    }

    /** Blocks of [colours] in turn along the line, [run] art pixels each: a line-pattern (kerb stripes). */
    class Stripes(id: String, val colours: List<Int>, val run: Int, height: Int = 4, tile: Int = 16) :
        PatternSpec(id, colours.size * run, height, tile, false) {
        override fun paint(r: Raster) {
            for (y in 0 until height) for (x in 0 until width) r.set(x, y, colours[x / run])
        }
    }

    /** A small ARGB canvas that wraps at its edges. */
    class Raster(val width: Int, val height: Int) {
        val px = IntArray(width * height)

        fun fill(argb: Int) = px.fill(opaque(argb))

        fun set(x: Int, y: Int, argb: Int) {
            px[Math.floorMod(y, height) * width + Math.floorMod(x, width)] = opaque(argb)
        }

        /** A 0xRRGGBB colour (no alpha byte) is opaque; 0xAARRGGBB with a non-zero alpha is kept. */
        private fun opaque(c: Int): Int = if (c ushr 24 == 0) c or OPAQUE else c
    }

    /** A small xorshift generator: the same scatter on every phone and in the tests. */
    class Noise(seed: Int) {
        private var s = if (seed == 0) 0x2545F491 else seed

        /** 0 (inclusive) to 1 (exclusive). */
        fun next(): Double {
            s = s xor (s shl 13)
            s = s xor (s ushr 17)
            s = s xor (s shl 5)
            return (s.toLong() and 0xFFFFFFFFL) / 4294967296.0
        }
    }

    companion object {
        const val OPAQUE = 0xFF000000.toInt()

        /** A transparent pixel. */
        const val CLEAR = 0

        /** The wave mark of [Ripples], one row offset per column. */
        private val WAVE = listOf(1, 0, 0, 1, 2, 2, 1)

        /** [rgb] (0xRRGGBB) with [alpha] (0..1). */
        fun argb(rgb: Int, alpha: Double): Int = ((alpha * 255).toInt().coerceIn(1, 255) shl 24) or (rgb and 0xFFFFFF)
    }
}
