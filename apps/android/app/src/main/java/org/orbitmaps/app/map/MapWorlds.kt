package org.orbitmaps.app.map

import org.orbitmaps.app.map.MapWorld.Area
import org.orbitmaps.app.map.PatternSpec.Companion.argb

/**
 * The built-in worlds: map styles that change the map's feel, not only its
 * colours ([MapWorld]). Each is Orbit's own design after a broad kind of
 * picture (an old adventure map, a neon night city, a night-vision screen, a
 * cartoon, pixel art, a racing circuit); names, palettes and every texture
 * are original, and the textures are drawn in code ([PatternArt]).
 *
 * Like every look, a world stands on one of the two themes ([MapLook.base]):
 * the route, the puck, the pins, the warnings and the panels keep that
 * theme's colours, and the checks of MapLookTest and MapWorldsTest (labels,
 * the route on the ground and its textures) hold for every world.
 */
object MapWorlds {
    // ---- Quest Map: parchment, ink and rippled water ------------------------------------------

    private const val PARCHMENT = 0xF6EDD2
    private const val INK_BROWN = 0x4A3219
    private const val QUEST_WATER = 0xA9CFCB

    val QUEST_MAP = MapLook(
        "quest-map", "Quest Map", "Parchment, inked woods and rippled seas.", MapTheme.DAY,
        LookPalette(
            land = PARCHMENT, landuse = 0xEFE2BF, park = 0xE2E3B4, water = QUEST_WATER, building = 0xEADBB5,
            motorway = 0xC7834A, primary = 0xFBF3DC, minor = 0xFFF9E8,
            casing = 0x9C7A52, casingMajor = INK_BROWN, casingHighway = 0x4A2E17,
            label = INK_BROWN, labelStrong = 0x3A2412, halo = PARCHMENT,
            wood = 0xDCDDA9, sand = 0xF0DDB0, waterLine = 0x6E9C98, buildingOutline = INK_BROWN, building3d = 0xEADBB5,
            trunk = 0xD49A5E, secondary = 0xFBF3DC, service = 0xFFF9E8, path = 0x8C6A45, rail = INK_BROWN, boundary = 0x9B4A3A,
            country = 0x7A2E25, waterLabel = 0x2F5E66, poi = INK_BROWN, shadow = INK_BROWN,
        ),
        world = MapWorld(
            patterns = listOf(
                PatternSpec.Grain("quest-paper", PARCHMENT, listOf(0xECDFBC, 0xE8D8B0, 0xFBF5E3), density = 0.16, seed = 7),
                PatternSpec.Hatch("quest-woods", 0xDCDDA9, 0x6E7442, spacing = 8, cross = true),
                PatternSpec.Ripples("quest-water", QUEST_WATER, 0x7FAEA8),
            ),
            ground = "quest-paper",
            fills = mapOf(Area.WOOD to "quest-woods", Area.WATER to "quest-water"),
            landuseOpacity = 0.45,
            roads = MapWorld.RoadLines(casingScale = 1.15),
            outlines = listOf(
                MapWorld.Outline("water", 0x4A6B68, 1.4),
                MapWorld.Outline("building", INK_BROWN, 0.9, overBlocks = true),
            ),
            boundaryDash = listOf(4.0, 2.0, 1.0, 2.0),
            blocks = MapWorld.Blocks(flat = true),
            labels = MapWorld.Labels(uppercase = true, spacing = 0.22, bold = true, haloWidth = 1.8, haloBlur = 0.2),
        ),
    )

    // ---- Neon Grid: glowing lines on a dark grid ---------------------------------------------

    private const val NEON_GROUND = 0x07060D
    private const val NEON_MAGENTA = 0xFF2BD6
    private const val NEON_CYAN = 0x22E5F2

    val NEON_GRID = MapLook(
        "neon-grid", "Neon Grid", "Glowing roads over a dark grid.", MapTheme.NIGHT,
        LookPalette(
            land = NEON_GROUND, landuse = 0x0A0814, park = 0x061418, water = 0x160A33, building = 0x100D1E,
            motorway = NEON_MAGENTA, primary = NEON_CYAN, minor = 0x3B3F6E,
            casing = NEON_GROUND, casingMajor = NEON_GROUND, casingHighway = NEON_GROUND,
            label = 0x7FF3FF, labelStrong = 0xE6FDFF, halo = 0x0E3A4A,
            wood = 0x05161A, sand = 0x0D0B16, waterLine = 0x3B1F8A, buildingOutline = 0x6A3BFF, building3d = 0x1A1533,
            trunk = 0xFF5AE0, secondary = 0x1FB8D6, service = 0x221D3A, path = 0x3A2F5E, rail = 0x4A3F75, boundary = 0xC23BFF,
            country = 0xFF4FD8, waterLabel = 0xB79CFF, poi = 0xD6A6FF,
        ),
        world = MapWorld(
            patterns = listOf(PatternSpec.Grid("neon-grid", argb(0x5B2BD9, 0.22), every = 32, major = argb(0x8A4BFF, 0.3))),
            overlay = MapWorld.Overlay("neon-grid"),
            landuseOpacity = 0.5,
            roads = MapWorld.RoadLines(fillScale = 0.55, casingScale = 0.6),
            glow = MapWorld.Glow(highway = NEON_MAGENTA, major = NEON_CYAN, scale = 3.2, opacity = 0.25),
            boundaryDash = listOf(3.0, 2.0),
            blocks = MapWorld.Blocks(byHeight = listOf(0.0 to 0x1A1533, 15.0 to 0x2A1E52, 30.0 to 0x46207A, 60.0 to 0x6E2AA8), verticalGradient = true),
            light = MapWorld.Light(0xFF4FD8, 0.45, listOf(1.2, 200.0, 50.0)),
            labels = MapWorld.Labels(haloWidth = 2.0, haloBlur = 1.4),
        ),
    )

    // ---- Tactical: phosphor green on black ---------------------------------------------------

    private const val PHOSPHOR = 0x2BD95A
    private const val TACTICAL_WATER_LINE = 0x1A7FA0

    val TACTICAL = MapLook(
        "tactical", "Tactical", "Green phosphor on black, with a grid.", MapTheme.NIGHT,
        LookPalette(
            land = 0x000A03, landuse = 0x000E05, park = 0x001A0A, water = 0x001C2B, building = 0x001508,
            motorway = 0x5CFF8A, primary = 0x1FAF4A, minor = 0x0C5A22,
            casing = 0x000A03, casingMajor = 0x00200A, casingHighway = 0x003A14,
            label = 0x6CFF96, labelStrong = 0xC8FFD9, halo = 0x000A03,
            wood = 0x001F0C, sand = 0x0A120A, waterLine = TACTICAL_WATER_LINE, buildingOutline = 0x1FB04A, building3d = 0x001508,
            trunk = 0x3FE070, secondary = 0x178C3A, service = 0x0A4A1C, path = 0x0E6B2A, rail = 0x1A8C3E, boundary = PHOSPHOR,
            country = 0x5CFF8A, waterLabel = 0x5CD6F0, poi = 0x6CFF96, shadow = 0x000000,
        ),
        world = MapWorld(
            patterns = listOf(
                PatternSpec.Grid(
                    "tactical-grid", argb(PHOSPHOR, 0.12), every = 64, major = argb(PHOSPHOR, 0.14),
                    scan = argb(PHOSPHOR, 0.05), scanEvery = 4,
                ),
            ),
            overlay = MapWorld.Overlay("tactical-grid"),
            roads = MapWorld.RoadLines(fillScale = 0.8, casingScale = 0.8, cap = "butt", join = "miter"),
            outlines = listOf(
                MapWorld.Outline("water", TACTICAL_WATER_LINE, 1.0),
                MapWorld.Outline("building", 0x1FB04A, 1.0, overBlocks = true),
            ),
            boundaryDash = listOf(3.0, 3.0),
            blocks = MapWorld.Blocks(flat = true),
            labels = MapWorld.Labels(uppercase = true, spacing = 0.3, haloWidth = 1.4, haloBlur = 0.0),
        ),
    )

    // ---- Cartoon: flat bright colours, bold outlines -----------------------------------------

    private const val OUTLINE_NAVY = 0x25304A

    val CARTOON = MapLook(
        "cartoon", "Cartoon", "Bright flat colours with bold outlines.", MapTheme.DAY,
        LookPalette(
            land = 0xF4FAE8, landuse = 0xECF5DA, park = 0x8FD86B, water = 0x4CC2F5, building = 0xFFD6A5,
            motorway = 0xFF7A5C, primary = 0xFFE14D, minor = 0xFFFFFF,
            casing = OUTLINE_NAVY, casingMajor = OUTLINE_NAVY, casingHighway = OUTLINE_NAVY,
            label = OUTLINE_NAVY, labelStrong = 0x141A2B, halo = 0xFFFFFF,
            wood = 0x5DBB4C, sand = 0xFFE39A, waterLine = 0x2A9AD6, buildingOutline = OUTLINE_NAVY, building3d = 0xFFD6A5,
            trunk = 0xFF9B6B, secondary = 0xFFF08A, service = 0xFFFFFF, path = 0xC08A5A, rail = 0x6B6F80, boundary = 0x9B5FD6,
            country = 0x7A3FC0, waterLabel = 0x0F5C8A, poi = OUTLINE_NAVY, shadow = OUTLINE_NAVY,
        ),
        world = MapWorld(
            roads = MapWorld.RoadLines(fillScale = 1.25, casingScale = 1.6, cap = "round", join = "round"),
            outlines = listOf(
                MapWorld.Outline("park", OUTLINE_NAVY, 2.2),
                MapWorld.Outline("landcover-wood", OUTLINE_NAVY, 2.2),
                MapWorld.Outline("landcover-grass", OUTLINE_NAVY, 1.6),
                MapWorld.Outline("water", OUTLINE_NAVY, 2.4, minZoom = 14.0),
                MapWorld.Outline("building", OUTLINE_NAVY, 1.4),
            ),
            blocks = MapWorld.Blocks(
                heightScale = 0.45,
                byHeight = listOf(0.0 to 0xFFC9A8, 12.0 to 0xB8E0FF, 25.0 to 0xFFE8A3, 45.0 to 0xD7C2FF),
                verticalGradient = false,
            ),
            light = MapWorld.Light(0xFFFFFF, 0.6, listOf(1.3, 225.0, 45.0)),
            labels = MapWorld.Labels(bold = true, haloWidth = 2.4, haloBlur = 0.0),
        ),
    )

    // ---- Pixel Land: sixteen colours, chunky tiles -------------------------------------------

    /** Pixel Land's whole palette: every colour it paints is one of these sixteen. */
    val PIXEL_COLOURS: List<Int> = listOf(
        0x10141F, 0x5F6F8F, 0x9A6640, 0xC77B48, 0xE8C170, 0xF7EFC9, 0x2E7D32, 0x4FA34A,
        0xA6DD6B, 0x3366CC, 0x3A86D4, 0x8FD0F0, 0xC23B3B, 0xF08A3C, 0x8A8F99, 0xFFFFFF,
    )

    private val PIXEL_GRASS = PatternSpec.Pixels(
        "pixel-grass",
        listOf(
            "gggggggggggggggg",
            "ggggggggggGggggg",
            "gggGggggggGgGggg",
            "ggGgGgggggggGggg",
            "gggggggggggggggg",
            "gggggggggggggggg",
            "ggggggyggggggggG",
            "gggggggggggggggG",
            "ggggggggggggGgGg",
            "gGgggggggggggggg",
            "gGgGgggggggggggg",
            "gggGgggggggggggg",
            "ggggggggggggyggg",
            "gggggggggggggggg",
            "ggggggGggggggggg",
            "gggggGgGgggggggg",
        ),
        mapOf('g' to 0xA6DD6B, 'G' to 0x4FA34A, 'y' to 0xF7EFC9),
        tile = 32,
    )

    private val PIXEL_TREES = PatternSpec.Pixels(
        "pixel-trees",
        listOf(
            "gggggggggggggggg",
            "gggdddgggggggggg",
            "ggdllddggggggggg",
            "gdllddddgggggggg",
            "gdldddddgggglggg",
            "ggdddddggggggggg",
            "ggggtggggggggggg",
            "ggggtggggggggggg",
            "gggggggggggdddgg",
            "ggggggggggdllddg",
            "gggggggggdlldddd",
            "gggggggggdlddddd",
            "gglgggggggdddddg",
            "ggggggggggggtggg",
            "ggggggggggggtggg",
            "gggggggggggggggg",
        ),
        mapOf('g' to 0x4FA34A, 'd' to 0x2E7D32, 'l' to 0xA6DD6B, 't' to 0x9A6640),
        tile = 32,
    )

    private val PIXEL_WATER = PatternSpec.Pixels(
        "pixel-water",
        listOf(
            "bbbbbbbbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbwwbbbbbbbbbbbb",
            "bwbbwbbbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbbbbdbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbbbbbbbbwwbbbb",
            "bbbbbbbbbwbbwbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbbbbbbbbbbbbbb",
            "bbbdbbbbbbbbbbdb",
            "bbbbbbbbbbbbbbbb",
        ),
        mapOf('b' to 0x3A86D4, 'w' to 0x8FD0F0, 'd' to 0x3366CC),
        tile = 32,
    )

    private val PIXEL_SAND = PatternSpec.Pixels(
        "pixel-sand",
        listOf(
            "ssssssssssssssss",
            "ssssssssssosssss",
            "ssosssssssssssss",
            "ssssssscssssssss",
            "ssssssssssssssos",
            "ssssssssssssssss",
            "sssssossssssssss",
            "ssssssssssscssss",
            "scssssssssssssss",
            "ssssssssssssssss",
            "ssssssssosssssss",
            "ssssssssssssssss",
            "sssosssssssssscs",
            "ssssssssssssssss",
            "sssssssscsssssss",
            "ssssssssssssssss",
        ),
        mapOf('s' to 0xE8C170, 'o' to 0xC77B48, 'c' to 0xF7EFC9),
        tile = 32,
    )

    private val PIXEL_GROUND = PatternSpec.Pixels(
        "pixel-ground",
        listOf(
            "cccccccccccccccc",
            "cccccccccccccccc",
            "cccccccccccccccc",
            "cccccscccccccccc",
            "cccccccccccccccc",
            "cccccccccccccccc",
            "cccccccccccccccc",
            "cccccccccccccscc",
            "cccccccccccccccc",
            "cccccccccccccccc",
            "cccccccccccccccc",
            "ccsccccccccccccc",
            "cccccccccccccccc",
            "cccccccccccccccc",
            "cccccccccscccccc",
            "cccccccccccccccc",
        ),
        mapOf('c' to 0xF7EFC9, 's' to 0xE8C170),
        tile = 32,
    )

    val PIXEL_LAND = MapLook(
        "pixel-land", "Pixel Land", "Chunky pixel tiles in sixteen colours.", MapTheme.DAY,
        LookPalette(
            land = 0xF7EFC9, landuse = 0xF7EFC9, park = 0xA6DD6B, water = 0x3A86D4, building = 0xC23B3B,
            motorway = 0xF08A3C, primary = 0xE8C170, minor = 0xFFFFFF,
            casing = 0x8A8F99, casingMajor = 0x9A6640, casingHighway = 0xC23B3B,
            label = 0x10141F, labelStrong = 0x10141F, halo = 0xFFFFFF,
            wood = 0x4FA34A, sand = 0xE8C170, waterLine = 0x3366CC, buildingOutline = 0x10141F, building3d = 0xC23B3B,
            trunk = 0xF08A3C, secondary = 0xE8C170, service = 0xFFFFFF, path = 0xC77B48, rail = 0x5F6F8F, boundary = 0x9A6640,
            country = 0xC23B3B, waterLabel = 0x3366CC, poi = 0x10141F, shadow = 0x10141F,
            building3dLow = 0xC23B3B, building3dTall = 0xC23B3B,
            deckHighway = 0xF08A3C, deckMajor = 0xE8C170, deckPillar = 0x8A8F99, deckShadow = 0x8A8F99,
        ),
        world = MapWorld(
            patterns = listOf(PIXEL_GROUND, PIXEL_GRASS, PIXEL_TREES, PIXEL_WATER, PIXEL_SAND),
            ground = "pixel-ground",
            fills = mapOf(Area.GRASS to "pixel-grass", Area.WOOD to "pixel-trees", Area.WATER to "pixel-water", Area.SAND to "pixel-sand"),
            roads = MapWorld.RoadLines(cap = "butt", join = "miter"),
            outlines = listOf(
                MapWorld.Outline("water", 0x3366CC, 1.5, minZoom = 14.0),
                MapWorld.Outline("building", 0x10141F, 1.0, overBlocks = true),
            ),
            boundaryDash = listOf(2.0, 2.0),
            blocks = MapWorld.Blocks(flat = true),
            labels = MapWorld.Labels(uppercase = true, spacing = 0.12, bold = true, haloWidth = 2.0, haloBlur = 0.0),
        ),
    )

    // ---- Rally: asphalt, lane paint and kerbs ------------------------------------------------

    // Warm grey asphalt: as light as a night ground may be (luminance ≤ 0.045, so the route's blue still stands out),
    // only slightly warm, so the map stays grey with the yellow paint on it.
    private const val ASPHALT = 0x353331
    private const val KERB_RED = 0xC8102E
    private const val KERB_WHITE = 0xF2F2F2
    private const val LANE_YELLOW = 0xF5C518

    val RALLY = MapLook(
        "rally", "Rally", "Dark asphalt, painted lanes and kerbs.", MapTheme.NIGHT,
        LookPalette(
            land = ASPHALT, landuse = 0x393735, park = 0x15241A, water = 0x102C4A, building = 0x2A2826,
            motorway = 0x70747E, primary = 0x62666F, minor = 0x4E5057,
            casing = 0x1C1B19, casingMajor = 0x9C9C9C, casingHighway = KERB_RED,
            label = 0xEDEDED, labelStrong = 0xFFFFFF, halo = 0x0B0B0D,
            wood = 0x13221A, sand = 0x22201C, waterLine = 0x1E4A6E, buildingOutline = 0x3A3632, building3d = 0x4A423B,
            trunk = 0x62666F, secondary = 0x5A5E66, service = 0x46484D, path = 0x56554F, rail = 0x6A6D76, boundary = 0x8A6A3A,
            country = 0xC8A03A, waterLabel = 0x8FB8D9, poi = 0xD0D0D0,
        ),
        world = MapWorld(
            patterns = listOf(
                PatternSpec.Grain("rally-asphalt", ASPHALT, listOf(0x3C3A38, 0x2A2826, 0x242220), density = 0.4, seed = 11, smooth = false),
            ),
            ground = "rally-asphalt",
            // The grain shows through the residential areas, which cover most of a city.
            landuseOpacity = 0.35,
            roads = MapWorld.RoadLines(fillScale = 1.25, casingScale = 1.5),
            // Paint from the city overview (at zoom 12 a main road is about 2 px wide): solid yellow edges
            // on the primary roads and red ones on the motorways (the casings), white dashes down the
            // middle of the main roads and motorways, white kerb stripes over the red edges. Yellow on
            // every main road would tint the whole overview.
            edges = MapWorld.Edges(listOf("primary"), LANE_YELLOW),
            centre = MapWorld.CentreLines(highway = 0xFFFFFF, major = 0xFFFFFF, scale = 0.16, minZoom = 12.0, minWidth = 1.2),
            kerb = KERB_WHITE,
            blocks = MapWorld.Blocks(byHeight = listOf(0.0 to 0x3A3430, 20.0 to 0x4A403A, 50.0 to 0x5E5047), verticalGradient = true),
            light = MapWorld.Light(0xFFB266, 0.5, listOf(1.5, 250.0, 75.0)),
            labels = MapWorld.Labels(uppercase = true, spacing = 0.06, bold = true, haloWidth = 1.6, haloBlur = 0.2),
        ),
    )

    /** In gallery order. */
    val ALL: List<MapLook> = listOf(QUEST_MAP, NEON_GRID, TACTICAL, CARTOON, PIXEL_LAND, RALLY)
}
