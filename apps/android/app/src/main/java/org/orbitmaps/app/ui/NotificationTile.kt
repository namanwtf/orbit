package org.orbitmaps.app.ui

import org.orbitmaps.app.nav.Maneuver

/**
 * The look of the navigation notification's large icon ([ManeuverPainter.notificationTile]) and
 * the small cache that keeps one tile per maneuver: the notification is rebuilt on every
 * location fix, the arrow only changes at a maneuver.
 */
object NotificationTile {
    /** The drive screen's dark glass (GlassTurnCard), opaque. */
    const val FILL: Int = 0xFF0F1522.toInt()
    /** A faint light rim so the tile's edge shows on a black shade too. */
    const val RIM: Int = 0x40FFFFFF
    /** The turn card's white glyph ink. */
    const val INK: Int = 0xFFFFFFFF.toInt()
    /** Share of the tile the 48-unit glyph grid takes: the ink stays well clear of the edges. */
    const val GLYPH_FRACTION = 0.72f
    /** Corner radius as a share of the tile side. */
    const val CORNER_FRACTION = 0.22f

    /**
     * What the tile's pixels depend on: the glyph (type, modifier, driving side, a U-turn's side, a
     * roundabout exit's drawn angle in whole degrees) and the size.
     * The exit number is not drawn (the text says "Take the 2nd exit"), so it is left out and the
     * tiles of one roundabout share an entry; the tile looks the same by day and by night.
     */
    data class Key(
        val type: String,
        val modifier: String?,
        val leftHandTraffic: Boolean,
        val sizePx: Int,
        val uturnToLeft: Boolean? = null,
        val exitAngle: Int? = null,
    )

    fun key(m: Maneuver, sizePx: Int) =
        Key(m.type, m.modifier, m.leftHandTraffic, sizePx, if (m.modifier == "uturn") m.uturnToLeft else null, m.exitAngle?.let { Math.round(it).toInt() })
}

/** A tiny least-recently-used memo: at most [max] values, the oldest dropped first. */
class LruMemo<K, V>(private val max: Int) {
    private val map = object : LinkedHashMap<K, V>(max + 1, 1f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
    }

    @Synchronized
    fun getOrPut(key: K, make: () -> V): V = map[key] ?: make().also { map[key] = it }

    @Synchronized
    fun size(): Int = map.size
}
