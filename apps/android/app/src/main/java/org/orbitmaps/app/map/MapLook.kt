package org.orbitmaps.app.map

import org.orbitmaps.app.settings.ThemeMode

/**
 * The colours of a map style ([MapLook]), by what they paint. Colours are
 * 0xRRGGBB. The less common roles default to a close relative (a wood is a
 * park, a trunk road a motorway), so a look only names what it changes.
 * [MapLookPaint] maps the style's layers onto these roles; the gallery's
 * preview (ui/MapStyleScreen) draws its little street block from them.
 */
data class LookPalette(
    /** The ground under everything (the style's background). */
    val land: Int,
    /** Residential and institutional areas. */
    val landuse: Int,
    /** Parks, grass, cemeteries. */
    val park: Int,
    val water: Int,
    val building: Int,
    /** Motorway fill. */
    val motorway: Int,
    /** Primary road fill. */
    val primary: Int,
    /** Minor (residential, unclassified) street fill. */
    val minor: Int,
    /** The minor streets' edge. */
    val casing: Int,
    /** Edge of primary, secondary and tertiary roads. */
    val casingMajor: Int,
    /** Edge of motorways and trunk roads. */
    val casingHighway: Int,
    /** Place, street and house-number labels. */
    val label: Int,
    /** City names and major road names. */
    val labelStrong: Int,
    /** The outline round every label. */
    val halo: Int,
    val wood: Int = park,
    val sand: Int = landuse,
    val waterLine: Int = water,
    val buildingOutline: Int = building,
    val building3d: Int = building,
    val trunk: Int = motorway,
    val secondary: Int = primary,
    val service: Int = minor,
    val path: Int = casing,
    val rail: Int = casingMajor,
    val boundary: Int = label,
    /** Country borders (every view's, [Borders]); a look without one draws them in its state-line colour. */
    val country: Int = boundary,
    val waterLabel: Int = label,
    /** Points-of-interest names. */
    val poi: Int = label,
    /** The soft shadow under a bridge deck. */
    val shadow: Int = 0x000000,
    /**
     * The 3D buildings by height: low (unknown-height) blocks a shade darker than [building3d],
     * tall ones lighter.
     */
    val building3dLow: Int = mix(building3d, 0x000000, if (dark(land)) 0.12 else 0.03),
    val building3dTall: Int = mix(building3d, 0xFFFFFF, if (dark(land)) 0.12 else 0.4),
    /**
     * Raised flyover decks, by the road they carry: its casing lifted off it, lighter on a dark
     * map and darker on a light one, so a deck's sides stand out from the ground and the
     * bridges' own lines.
     */
    val deckHighway: Int = lifted(casingHighway, land),
    val deckMajor: Int = lifted(casingMajor, land),
    /** The pillars under the decks: the major decks' colour sunk halfway into the ground. */
    val deckPillar: Int = mix(deckMajor, land, 0.45),
    /** The decks' shadow on the ground (drawn see-through). */
    val deckShadow: Int = mix(land, shadow, 0.5),
) {
    /** Every colour of the palette (what a recoloured style may contain). */
    val all: Set<Int>
        get() = setOf(
            land, landuse, park, water, building, motorway, primary, minor, casing, casingMajor, casingHighway, label, labelStrong, halo,
            wood, sand, waterLine, buildingOutline, building3d, trunk, secondary, service, path, rail, boundary, country, waterLabel, poi,
            shadow, building3dLow, building3dTall, deckHighway, deckMajor, deckPillar, deckShadow,
        )

    companion object {
        /** "#rrggbb" for a style. */
        fun hex(rgb: Int): String = "#%06x".format(rgb and 0xFFFFFF)

        /** A dark map: its [land] darker than mid-grey. */
        fun dark(land: Int): Boolean =
            (0.2126 * (land shr 16 and 0xFF) + 0.7152 * (land shr 8 and 0xFF) + 0.0722 * (land and 0xFF)) / 255 < 0.5

        /** [a] moved [t] of the way to [b], per channel. */
        fun mix(a: Int, b: Int, t: Double): Int {
            fun ch(shift: Int): Int {
                val x = a shr shift and 0xFF
                val y = b shr shift and 0xFF
                return Math.round(x + (y - x) * t).toInt().coerceIn(0, 255) shl shift
            }
            return ch(16) or ch(8) or ch(0)
        }

        /** [c] lifted off a map of [land]: lighter on a dark one, darker on a light one. */
        fun lifted(c: Int, land: Int): Int = if (dark(land)) mix(c, 0xFFFFFF, 0.3) else mix(c, 0x000000, 0.12)
    }
}

/**
 * A map style the user can pick (Settings › Map › Map style). Every look
 * stands on one of the two themes ([base]): the style template, the sprite
 * (POI badges, road shields), the UI panels and every overlay (route, track,
 * lanes, pins, terrain, the puck) keep that theme's colours, so the route's
 * accent and the safety colours never change. Only the base map's own layers
 * are recoloured from [palette] ([MapLookPaint]).
 *
 * Behaviour:
 *  - [auto] (Auto, the default) is Orbit as it always was: the Theme setting
 *    decides, and in Auto the map turns dark at sunset or with the phone's
 *    dark mode ([org.orbitmaps.app.theme.ThemeResolver]).
 *  - Any other look is fixed: it stays the same day and night, on the browse
 *    map and while navigating. If a light look is chosen and it gets dark
 *    during a drive, the look is kept: the user's choice wins over the
 *    sunset switch. (The route, the turn card and the puck keep their own
 *    contrast on either base, see MapLookTest.)
 *  - The car screen does not use looks: it keeps the day/night switch
 *    (car/CarServices), so a car display is always Orbit's tested day or
 *    night map.
 */
data class MapLook(
    val id: String,
    val name: String,
    /** One line for the gallery card. */
    val description: String,
    val base: MapTheme,
    val palette: LookPalette,
    /** Follows the day/night switch (Auto) instead of a fixed base. */
    val auto: Boolean = false,
    /** Draws the base template's own colours: no recolour pass (Auto, Orbit Day, Orbit Night). */
    val ownColours: Boolean = false,
    /** A world ([MapWorlds]): textures, line shapes, extra lines and labels on top of the palette. */
    val world: MapWorld? = null,
) {
    /** What the loaded style depends on besides the theme: looks with the template's own colours share one style. */
    val styleKey: String get() = if (ownColours) "" else id
}

/** The built-in looks. Names and palettes are Orbit's own. */
object MapLooks {
    const val AUTO_ID = "auto"

    /** The day template's colours (assets/styles/orbit-day.json), for the preview and the tests. */
    val DAY_PALETTE = LookPalette(
        land = 0xF4F2EC, landuse = 0xEDEAE3, park = 0xD2E7C3, water = 0xA6D0EC, building = 0xE7E1D6,
        motorway = 0xFFD484, primary = 0xFFF4D2, minor = 0xFFFFFF,
        casing = 0xDADDE3, casingMajor = 0xE6CC7E, casingHighway = 0xE0A63A,
        label = 0x4B5563, labelStrong = 0x111827, halo = 0xFFFFFF,
        wood = 0xC7E2B4, sand = 0xEFE6CF, waterLine = 0x80BAE2, buildingOutline = 0xD3CCBF, building3d = 0xEEF0F3,
        path = 0xC9C3B8, rail = 0xB8BCC6, boundary = 0x9AA3B5, country = 0x7C8599, waterLabel = 0x3B6D99, poi = 0x4B5563,
        shadow = 0x4B5263, building3dLow = 0xEAE9E5, building3dTall = 0xF7F8FA,
        deckHighway = 0xD29A3C, deckMajor = 0xCDB36A, deckPillar = 0xD4CFC3, deckShadow = 0xC8CDD6,
    )

    /** The night template's colours (assets/styles/orbit-night.json). */
    val NIGHT_PALETTE = LookPalette(
        land = 0x121826, landuse = 0x121A27, park = 0x112A1F, water = 0x0B2135, building = 0x172230,
        motorway = 0x45588A, primary = 0x37445F, minor = 0x28303F,
        casing = 0x151C28, casingMajor = 0x19212F, casingHighway = 0x1C2538,
        label = 0x98A4BA, labelStrong = 0xD3DCEC, halo = 0x0A0E17,
        wood = 0x102A1E, sand = 0x1A1D22, waterLine = 0x16364F, buildingOutline = 0x243247, building3d = 0x1B2333,
        path = 0x2B3547, rail = 0x2A3346, boundary = 0x3A4560, country = 0x5A6684, waterLabel = 0x5A8CB2, poi = 0x98A4BA,
        shadow = 0x000000, building3dLow = 0x171E2C, building3dTall = 0x2E3A52,
        deckHighway = 0x7686B0, deckMajor = 0x66759B, deckPillar = 0x2A3450, deckShadow = 0x121826,
    )

    val AUTO = MapLook(
        AUTO_ID, "Auto", "Light by day, dark at night or in the phone's dark mode.",
        MapTheme.DAY, DAY_PALETTE, auto = true, ownColours = true,
    )

    val ORBIT_DAY = MapLook("orbit-day", "Orbit Day", "The classic light map, kept on day and night.", MapTheme.DAY, DAY_PALETTE, ownColours = true)

    val ORBIT_NIGHT = MapLook("orbit-night", "Orbit Night", "The classic dark map, kept on day and night.", MapTheme.NIGHT, NIGHT_PALETTE, ownColours = true)

    val INK = MapLook(
        "ink", "Ink", "True-black land and grey roads. Gentle on OLED batteries.", MapTheme.NIGHT,
        LookPalette(
            land = 0x000000, landuse = 0x0A0A0A, park = 0x0E1410, water = 0x1D2226, building = 0x141414,
            motorway = 0x8F8F8F, primary = 0x5E5E5E, minor = 0x333333,
            casing = 0x0A0A0A, casingMajor = 0x141414, casingHighway = 0x1A1A1A,
            label = 0xBDBDBD, labelStrong = 0xEDEDED, halo = 0x000000,
            wood = 0x0C120E, sand = 0x111111, waterLine = 0x2A3036, buildingOutline = 0x242424, building3d = 0x1C1C1C,
            trunk = 0x7A7A7A, secondary = 0x4A4A4A, service = 0x2A2A2A, path = 0x2E2E2E, rail = 0x3A3A3A, boundary = 0x555555,
            waterLabel = 0x8FA3B3, poi = 0xB3B3B3,
        ),
    )

    val PAPER = MapLook(
        "paper", "Paper", "Quiet greys on white, like a printed sketch.", MapTheme.DAY,
        LookPalette(
            land = 0xFAFAFA, landuse = 0xF2F2F2, park = 0xE4E6E3, water = 0xC8CFD6, building = 0xE8E8E8,
            motorway = 0xA3A3A3, primary = 0xFFFFFF, minor = 0xFFFFFF,
            casing = 0xD4D4D4, casingMajor = 0xA6A6A6, casingHighway = 0x7D7D7D,
            label = 0x3D3D3D, labelStrong = 0x111111, halo = 0xFFFFFF,
            wood = 0xDCDEDB, sand = 0xEFEFEF, waterLine = 0xB3BCC4, buildingOutline = 0xD0D0D0, building3d = 0xEDEDED,
            trunk = 0xB0B0B0, service = 0xFBFBFB, path = 0xC4C4C4, rail = 0xA8A8A8, boundary = 0x9E9E9E,
            waterLabel = 0x4F5B66, poi = 0x474747, shadow = 0x5C5C5C,
        ),
    )

    val BLUEPRINT = MapLook(
        "blueprint", "Blueprint", "White linework on deep drafting blue.", MapTheme.NIGHT,
        LookPalette(
            land = 0x0B2545, landuse = 0x0D284A, park = 0x0E2F4C, water = 0x12406B, building = 0x10305A,
            motorway = 0xFFFFFF, primary = 0xBCD3F2, minor = 0x6F8FBA,
            casing = 0x0B2545, casingMajor = 0x163D6B, casingHighway = 0x1D4A80,
            label = 0xD2E2F7, labelStrong = 0xF4F8FF, halo = 0x0B2545,
            wood = 0x0E2F4C, sand = 0x11294A, waterLine = 0x2A5D8F, buildingOutline = 0x3B6496, building3d = 0x143762,
            trunk = 0xE3EEFF, secondary = 0x9FBBE0, service = 0x56769F, path = 0x4C6F9C, rail = 0x6F8FBA, boundary = 0x8FB0DC,
            waterLabel = 0xA9CDF0, poi = 0xBCD3F2,
        ),
    )

    val ATLAS = MapLook(
        "atlas", "Atlas", "Warm cream paper and brick-red highways.", MapTheme.DAY,
        LookPalette(
            land = 0xF7F0DE, landuse = 0xF1E7D2, park = 0xDFE3BF, water = 0xB4CCD6, building = 0xE9DCC2,
            motorway = 0xB8473A, primary = 0xECC46E, minor = 0xFFFAF0,
            casing = 0xD9C9A8, casingMajor = 0xB78A45, casingHighway = 0x7E2A22,
            label = 0x5A4632, labelStrong = 0x2E2115, halo = 0xFFFAF0,
            wood = 0xD3DAB0, sand = 0xF1E2C0, waterLine = 0x9CB8C4, buildingOutline = 0xD3C2A0, building3d = 0xEFE4CC,
            trunk = 0xCC6A45, secondary = 0xF3D391, service = 0xFBF4E6, path = 0xC9B48F, rail = 0xA08C70, boundary = 0xA07C8C,
            waterLabel = 0x36606F, poi = 0x694C2E, shadow = 0x5A4632,
        ),
    )

    val MONSOON = MapLook(
        "monsoon", "Monsoon", "Rain-washed greens and slate water.", MapTheme.DAY,
        LookPalette(
            land = 0xEEF2EF, landuse = 0xE6ECE8, park = 0xBFDCAE, water = 0x8FA4B5, building = 0xDDE4DF,
            motorway = 0xD9893B, primary = 0xF2CF7E, minor = 0xFFFFFF,
            casing = 0xCFD8D3, casingMajor = 0xC6A560, casingHighway = 0xA8642A,
            label = 0x3D4B44, labelStrong = 0x18231E, halo = 0xFFFFFF,
            wood = 0xA9CF98, sand = 0xE8E6D6, waterLine = 0x7890A3, buildingOutline = 0xC6D0CA, building3d = 0xE5EBE7,
            trunk = 0xE3A75A, secondary = 0xFBE8B8, service = 0xF7F9F8, path = 0xBCC7C1, rail = 0x9AA7A1, boundary = 0x8A9AA8,
            waterLabel = 0x34506A, poi = 0x3C5747, shadow = 0x4B5A52,
        ),
    )

    val DESERT_ROAD = MapLook(
        "desert-road", "Desert Road", "Sun-baked sand with terracotta roads.", MapTheme.DAY,
        LookPalette(
            land = 0xF9F0E3, landuse = 0xF3E6D0, park = 0xDFE0B2, water = 0x9CC7C9, building = 0xEEDFC6,
            motorway = 0xC0532E, primary = 0xE3955C, minor = 0xFFFAF2,
            casing = 0xE0CBA9, casingMajor = 0xC98B55, casingHighway = 0x8E3A1E,
            label = 0x5B3F2A, labelStrong = 0x2F1D10, halo = 0xFFFAF2,
            wood = 0xCFD39C, sand = 0xF0D9B0, waterLine = 0x7FB2B5, buildingOutline = 0xDBC6A4, building3d = 0xF2E5CF,
            trunk = 0xD46D3F, secondary = 0xEFBD85, service = 0xFBF3E6, path = 0xD1B88F, rail = 0xA88F73, boundary = 0xB07A5A,
            waterLabel = 0x2A5C5E, poi = 0x6E4528, shadow = 0x5B3F2A,
        ),
    )

    val NEON_NIGHT = MapLook(
        "neon-night", "Neon Night", "Magenta highways and aqua streets after dark.", MapTheme.NIGHT,
        LookPalette(
            land = 0x0D0B14, landuse = 0x120F1C, park = 0x0F1A1A, water = 0x0B1A3A, building = 0x17131F,
            motorway = 0xFF2FB4, primary = 0x2DE2C8, minor = 0x3A3550,
            casing = 0x0D0B14, casingMajor = 0x0B3A40, casingHighway = 0x4A0F38,
            label = 0xC9C3E6, labelStrong = 0xF2EEFF, halo = 0x0D0B14,
            wood = 0x0F1A1A, sand = 0x15121E, waterLine = 0x16306A, buildingOutline = 0x2A2238, building3d = 0x1D1828,
            trunk = 0xE04AD8, secondary = 0x1AA3A0, service = 0x2E2A40, path = 0x352F4A, rail = 0x4B4566, boundary = 0x7A5EA8,
            waterLabel = 0x7CB8FF, poi = 0xD6A6FF,
        ),
    )

    val MINT = MapLook(
        "mint", "Mint", "Soft pastels on a cool mint ground.", MapTheme.DAY,
        LookPalette(
            land = 0xF4FBF8, landuse = 0xECF6F2, park = 0xCDEEDD, water = 0xB3DAEE, building = 0xE6F2ED,
            motorway = 0xEF8FA8, primary = 0xFBD9A0, minor = 0xFFFFFF,
            casing = 0xD5E6DF, casingMajor = 0xDCB877, casingHighway = 0xC96882,
            label = 0x3E5952, labelStrong = 0x1C302B, halo = 0xFFFFFF,
            wood = 0xBFE6D0, sand = 0xF6F0DC, waterLine = 0x93C6E0, buildingOutline = 0xCFE3DA, building3d = 0xEEF7F3,
            trunk = 0xF3AD97, secondary = 0xFDEBC5, service = 0xFBFDFC, path = 0xC4DBD2, rail = 0xA9C2B9, boundary = 0xA8A3CF,
            waterLabel = 0x2C6079, poi = 0x3B6457, shadow = 0x3E5952,
        ),
    )

    val HIGH_CONTRAST = MapLook(
        "high-contrast", "High Contrast", "Black, white and yellow roads, for the clearest view.", MapTheme.NIGHT,
        LookPalette(
            land = 0x000000, landuse = 0x000000, park = 0x062B10, water = 0x0A3A8C, building = 0x262626,
            motorway = 0xFFD400, primary = 0xFFE866, minor = 0xFFFFFF,
            casing = 0x000000, casingMajor = 0x000000, casingHighway = 0x000000,
            label = 0xFFFFFF, labelStrong = 0xFFFFFF, halo = 0x000000,
            wood = 0x062B10, sand = 0x1A1A1A, waterLine = 0x2F6FD0, buildingOutline = 0x8C8C8C, building3d = 0x303030,
            trunk = 0xFFD400, secondary = 0xFFF3A8, service = 0xBFBFBF, path = 0x9A9A9A, rail = 0xBFBFBF, boundary = 0xD0D0D0,
            waterLabel = 0xA8D4FF, poi = 0xFFFFFF,
        ),
    )

    /** The colour looks in gallery order: Auto first (the default), then the two classics, then the rest. */
    val COLOURS: List<MapLook> = listOf(AUTO, ORBIT_DAY, ORBIT_NIGHT, INK, PAPER, BLUEPRINT, ATLAS, MONSOON, DESERT_ROAD, NEON_NIGHT, MINT, HIGH_CONTRAST)

    /** The worlds ([MapWorlds]): the gallery shows them first, as their own group. */
    val WORLDS: List<MapLook> = MapWorlds.ALL

    /** Every map style: the colour looks (Auto first), then the worlds. */
    val ALL: List<MapLook> = COLOURS + WORLDS

    /** The look saved as [id]; an unknown or removed id (or none, an older install) is Auto. */
    fun byId(id: String?): MapLook = ALL.firstOrNull { it.id == id } ?: AUTO

    /**
     * The theme mode the map follows with [look]: the user's Theme setting
     * ([chosen]) for Auto, else the look's base, fixed (no sunset switch, also
     * while navigating: the chosen look wins).
     */
    fun themeMode(look: MapLook, chosen: ThemeMode): ThemeMode = when {
        look.auto -> chosen
        look.base == MapTheme.NIGHT -> ThemeMode.NIGHT
        else -> ThemeMode.DAY
    }
}
