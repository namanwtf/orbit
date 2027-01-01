/**
 * Orbit map styles for OpenMapTiles-schema vector tiles (Planetiler), generated
 * from theme tokens: one layer stack, several palettes ("night", "day").
 * Deliberately lean: flat fills, points of interest only from zoom 13 and
 * filtered to what people look for. The app picks night or day automatically
 * (sun + device setting) unless the user chooses one.
 *
 * Buildings: flat footprints by default (nothing to re-draw in 3D while the
 * camera follows the car), which is what the web prototype draws. With
 * `{ buildings3d: true }` ([StyleOptions]; the native export,
 * NATIVE_STYLE_OPTIONS) the style also has `building-3d`, pale extruded
 * blocks from OpenMapTiles' render_height / render_min_height that rise from
 * flat at zoom 15 to full height at 16, lit by the style's soft `light` so
 * roofs read lighter than walls; the flat `building` layer then starts
 * hidden, so one of the two draws at a time and the app can switch between
 * them with a visibility flip (Android: the "3D buildings" setting, off in
 * battery saver). The same option adds `flyover-deck`: raised road bridges
 * as slabs (flyoverDeckLayer), with the darkened ground under them
 * (`flyover-deck-shadow`) and their pillars (`flyover-pillar`), all switched
 * with the 3D buildings.
 *
 * Themes switch with setPaintProperty (applyTheme) plus a sprite swap rather
 * than setStyle, so runtime layers (route, 3D car) survive a switch. Both
 * themes' sprites carry the same image ids, so layout properties never change
 * with the theme.
 *
 * Points of interest: the catalogue (classes, icons, categories, zoom tiers,
 * colours) is in ./icons/poi.ts; scripts/export-sprites.mjs draws the badges.
 * One symbol layer per zoom tier, the most important tier on top, so it wins
 * collisions; inside a layer the tiles' `rank` decides. Minor tiers (z16+)
 * sit below the street names. While navigating by car a curated, zoom-tiered
 * set of landmarks stays and the rest is hidden (setNavigationPois, isDriveRule).
 *
 * Borders: state-level (admin_level 4), non-disputed boundaries are drawn.
 * Country borders only with `{ borders: view }` ([StyleOptions]; the native
 * export, NATIVE_STYLE_OPTIONS): four line layers, one view's visible
 * ([BORDER_VIEW_LAYERS]; Android: Settings > Map > Borders). The web
 * prototype draws none. See docs/data-sources.md ("India's borders").
 */
import type { ExpressionSpecification, LayerSpecification, LightSpecification, StyleSpecification } from 'maplibre-gl';
import { config } from '../config';
import { dataUrl, type Region } from '../regions';
import {
  POI_RULES,
  POI_THEMES,
  POI_TIERS,
  SHIELD_IMAGES,
  SHIELD_THEMES,
  isDriveRule,
  poiImageId,
  type PoiRule,
  type PoiTier,
} from './icons/poi';

export type ThemeId = 'night' | 'day';

const NIGHT = {
  background: '#0c111b',
  land: '#121826',
  // A readable deep blue, clearly apart from the land so rivers, lakes and the sea read as water
  // at night, while staying dark enough that HUD panels and water labels keep their contrast over it.
  water: '#103049',
  waterLine: '#1b4263',
  // Parks and woods read as green at night (they were all but invisible before): park a lit garden
  // green, wood a deeper forest green, both kept below the lightest area colour so panels stay legible.
  park: '#163a28',
  wood: '#143826',
  sand: '#1a1d22',
  // Institutional land (hospital, school and university grounds) and cemeteries lift off the land
  // enough to read as their own districts: institutional a cool slate, cemetery a muted green.
  institutional: '#1d2636',
  cemetery: '#1a3326',
  building: '#172230',
  buildingOutline: '#2b3a52',
  /** 3D buildings: muted slate, a little lighter than the land (the light shades walls darker). */
  building3d: '#232d44',
  /**
   * Low blocks (a storey or so) sink towards the land; tall ones (40 m and up) lighten well clear of it,
   * so a skyline reads by height — a wide low→tall spread gives the 3D city its relief. The light and the
   * vertical gradient then darken each block's walls towards its foot, so roofs read lighter than walls.
   */
  building3dLow: '#151b28',
  building3dTall: '#3f4d70',
  // Built-up land lifts a touch off the bare land, so a city's residential fabric reads at night.
  residential: '#161f30',
  rail: '#2a3346',
  path: '#2b3547',
  /** Cycle routes (cycleways, bicycle=designated): a bright teal, clearly apart from roads and water. */
  cycleway: '#39b89b',
  /**
   * Trail difficulty ramp (easy → hard), shared by hiking (`sac_scale` T1–T6) and cycling
   * (`mtb_scale` 0–6) so the legend reads the same for both. `mtb_scale` colouring works today;
   * `sac_scale` is not in the stock vector-tile schema yet (docs/data-sources.md), so the hiking
   * grade stays dormant — paths keep the plain `path` colour — until the tile build exposes it.
   */
  trailEasy: '#6fbf55',
  trailModerate: '#e0a93a',
  trailHard: '#e58142',
  trailExpert: '#e0573f',
  // Road network: minor roads stay muted and close to the land; major and highway
  // step up in lightness so the hierarchy reads at a glance, warmest/lightest on top.
  roadMinor: '#28303f',
  roadMinorCase: '#151c28',
  roadMajor: '#37445f',
  roadMajorCase: '#19212f',
  roadHighway: '#45588a',
  roadHighwayCase: '#1c2538',
  /** Bridges (flyovers): a wider casing a step lighter than the road's own, a rim the deck stands on. */
  bridgeMinorCase: '#323d52',
  bridgeMajorCase: '#3e4b66',
  bridgeHighwayCase: '#4b5d86',
  /** The soft ground shadow under a bridge (drawn at bridgeShadowOpacity, blurred). */
  bridgeShadow: '#000000',
  bridgeShadowOpacity: 0.55,
  /**
   * Flyover decks (3D, flyoverDeckLayer): clearly lighter than the bridge casing and the roads below
   * at night, so the slab and its sides stand out of the dark ground; the light shades the sides.
   */
  deckHighway: '#7686b0',
  deckMajor: '#66759b',
  /**
   * The pillars under long decks (flyoverPillarLayer): slim posts under the lit deck in a muted
   * grey-blue, close enough to the ground that the understructure reads as light supports rather
   * than a solid wall, the light shading their sides, so a panel over them still reads.
   */
  deckPillar: '#2a3450',
  /**
   * The ground under a deck (flyoverDeckShadowLayer), at deckShadowOpacity: the ground's own
   * colour by night, softly dimming the roads and lines under the deck so the deck reads as
   * grounded; never darker than the ground, so a panel over it reads as well as over the ground.
   */
  deckShadow: '#121826',
  deckShadowOpacity: 0.45,
  label: '#98a4ba',
  labelStrong: '#d3dcec',
  halo: '#0a0e17',
  boundary: '#3a4560',
  /** Country borders (borderLayers): a step stronger than the dashed state lines. */
  country: '#5a6684',
  waterLabel: '#5a8cb2',
};

export type Palette = typeof NIGHT;

const DAY: Palette = {
  background: '#ecedef',
  land: '#f4f2ec',
  water: '#a6d0ec',
  waterLine: '#80bae2',
  park: '#d2e7c3',
  wood: '#c7e2b4',
  sand: '#efe6cf',
  institutional: '#ece7df',
  cemetery: '#d8e6cf',
  building: '#e7e1d6',
  buildingOutline: '#c9c1b2',
  /** 3D buildings: very light cool grey, as pale as the land, so roofs and walls read by shading alone. */
  building3d: '#eef0f3',
  /** A wider low→tall spread by day too: low blocks a warm shade off the land, tall ones to white, so massing reads. */
  building3dLow: '#e4e2dd',
  building3dTall: '#ffffff',
  residential: '#edeae3',
  rail: '#b8bcc6',
  path: '#c9c3b8',
  /** Cycle routes: a deep teal that reads on the pale land without competing with the yellow roads. */
  cycleway: '#1f8a70',
  /** Trail difficulty ramp (easy → hard), shared by hiking (`sac_scale`) and cycling (`mtb_scale`); see the night palette. */
  trailEasy: '#4e8a3a',
  trailModerate: '#bf8a1e',
  trailHard: '#cf6a24',
  trailExpert: '#b5341f',
  roadMinor: '#ffffff',
  roadMinorCase: '#dadde3',
  roadMajor: '#fff4d2',
  roadMajorCase: '#e6cc7e',
  roadHighway: '#ffd484',
  roadHighwayCase: '#e0a63a',
  bridgeMinorCase: '#dfe2e8',
  bridgeMajorCase: '#ead693',
  bridgeHighwayCase: '#e6b558',
  bridgeShadow: '#4b5263',
  bridgeShadowOpacity: 0.3,
  /** By day a deck is darker than the pale ground (its sides darker still), so its edge reads. */
  deckHighway: '#d29a3c',
  deckMajor: '#cdb36a',
  deckPillar: '#d4cfc3',
  /** By day a soft grey band, no darker than the water (a panel over it reads as well). */
  deckShadow: '#c8cdd6',
  deckShadowOpacity: 0.45,
  label: '#4b5563',
  labelStrong: '#111827',
  halo: '#ffffff',
  boundary: '#9aa3b5',
  country: '#7c8599',
  waterLabel: '#3b6d99',
};

export const PALETTES: Record<ThemeId, Palette> = { night: NIGHT, day: DAY };

/**
 * Which country borders the map draws (Android: Settings > Map > Borders):
 *
 *  - `local`: OpenStreetMap's country lines as they are on the ground (region
 *    packs, the online map), disputed stretches (lines of control and the
 *    like, `disputed=1`) dashed;
 *  - `india`: India's borders as its official maps draw them: the world
 *    base's undisputed country lines plus the lines India's map adds to them
 *    (its `boundary_view` layer, `view=IN`: claim lines, from Natural Earth's
 *    India point of view); no de facto line that India's map does not show;
 *  - `neutral`: the world base's undisputed country lines only; a disputed
 *    stretch is left open.
 *
 * The india and neutral lines come from the world base alone (Natural Earth,
 * about 1 km accurate), never from OpenStreetMap: its de facto lines carry
 * `disputed=1` only where mappers tagged them, and OpenMapTiles' own low-zoom
 * Natural Earth lines mark only "Disputed" ones (a line of control is
 * `disputed=0` there). See docs/data-sources.md, "India's borders".
 */
export type BorderView = 'local' | 'india' | 'neutral';
export const BORDER_VIEWS: readonly BorderView[] = ['local', 'india', 'neutral'];

/** Undisputed country lines (the world base's admin_level 2 lines; the india and neutral views). */
export const BORDER_COUNTRY_LAYER = 'boundary-country';
/** The country lines India's map adds (the world base's boundary_view layer, view IN). */
export const BORDER_INDIA_LAYER = 'boundary-country-india';
/** OpenStreetMap's country lines on the ground, undisputed (the local view). */
export const BORDER_LOCAL_LAYER = 'boundary-country-local';
/** OpenStreetMap's disputed country lines on the ground, dashed (the local view). */
export const BORDER_LOCAL_DISPUTED_LAYER = 'boundary-disputed-local';
/** The source-layer of the country lines a point of view adds (world base only). */
export const BORDER_VIEW_SOURCE_LAYER = 'boundary_view';

/** The border layers each view shows; the others are hidden. */
export const BORDER_VIEW_LAYERS: Readonly<Record<BorderView, readonly string[]>> = {
  local: [BORDER_LOCAL_LAYER, BORDER_LOCAL_DISPUTED_LAYER],
  india: [BORDER_COUNTRY_LAYER, BORDER_INDIA_LAYER],
  neutral: [BORDER_COUNTRY_LAYER],
};
export const BORDER_LAYERS: readonly string[] = [
  BORDER_COUNTRY_LAYER,
  BORDER_INDIA_LAYER,
  BORDER_LOCAL_LAYER,
  BORDER_LOCAL_DISPUTED_LAYER,
];

/** Style options beyond the theme. */
export interface StyleOptions {
  /** Extruded 3D buildings (`building-3d`) instead of flat footprints, which stay in the style hidden. */
  buildings3d?: boolean;
  /** Country borders: the four border layers ([borderLayers]), this view's visible. None when unset. */
  borders?: BorderView;
}

/**
 * What scripts/export-style.mjs exports for the native apps: 3D buildings (the
 * app can switch them off) and the country borders in the neutral view (the
 * app shows the user's view before the style loads: Android map/Borders.kt).
 */
export const NATIVE_STYLE_OPTIONS: Readonly<StyleOptions> = { buildings3d: true, borders: 'neutral' };

const isCountry: ExpressionSpecification = ['==', ['get', 'admin_level'], 2];
const onLand: ExpressionSpecification = ['!=', ['get', 'maritime'], 1];

/**
 * The country border layers, [view]'s visible ([BORDER_VIEW_LAYERS]). One
 * look for every view: a thin solid line, a disputed stretch of the local
 * view dashed. The app draws the india and neutral layers from the world
 * base only and the local ones from the other sources (Android OrbitStyle).
 */
function borderLayers(palette: Palette, view: BorderView): LayerSpecification[] {
  const layout = (id: string) => ({
    'line-join': 'round' as const,
    ...(BORDER_VIEW_LAYERS[view].includes(id) ? {} : { visibility: 'none' as const }),
  });
  const paint = { 'line-color': palette.country, 'line-width': width([[0, 0.6], [5, 1], [10, 1.4], [14, 1.8]]) };
  const line = (id: string, sourceLayer: string, filter: ExpressionSpecification, dashed = false): LayerSpecification => ({
    id,
    type: 'line',
    source: 'omt',
    'source-layer': sourceLayer,
    filter,
    layout: layout(id),
    paint: dashed ? { ...paint, 'line-dasharray': [2, 1.5] } : paint,
  });
  const undisputed: ExpressionSpecification = ['all', isCountry, ['!=', ['get', 'disputed'], 1], onLand];
  return [
    line(BORDER_COUNTRY_LAYER, 'boundary', undisputed),
    line(BORDER_INDIA_LAYER, BORDER_VIEW_SOURCE_LAYER, ['all', ['==', ['get', 'view'], 'IN'], isCountry]),
    line(BORDER_LOCAL_LAYER, 'boundary', undisputed),
    line(BORDER_LOCAL_DISPUTED_LAYER, 'boundary', ['all', isCountry, ['==', ['get', 'disputed'], 1], onLand], true),
  ];
}

/** The flat building footprints and the 3D buildings: one of the two is visible. */
export const BUILDING_LAYER = 'building';
export const BUILDING_3D_LAYER = 'building-3d';

/**
 * Light of the 3D buildings and decks, per theme (it only shades
 * fill-extrusion layers). Fixed to the viewport, from the upper left and
 * fairly high, so roofs face it and stay near their colour while walls are
 * darker; MapLibre shades a face between 1 - intensity and 1 of its colour,
 * and the vertical gradient darkens each wall towards its foot, so a block
 * reads as soft massing (dark at the base, light at the roof) rather than
 * a flat-coloured box. Kept gentle (a lower intensity lifts the darkest
 * faces) so a deck's sides read as softly shaded flanks of a raised road,
 * not hard near-black walls, while still showing a deck's edge by day and a
 * roof off its walls at night.
 */
export const LIGHTS: Record<ThemeId, LightSpecification> = {
  day: { anchor: 'viewport', color: '#ffffff', intensity: 0.5, position: [1.2, 215, 36] },
  night: { anchor: 'viewport', color: '#ffffff', intensity: 0.5, position: [1.2, 215, 36] },
};

/**
 * Height in metres of a building whose source gives none (OpenMapTiles' 5 m default, or no
 * render_height at all, as the open buildings without heights): about one storey. Drawn at
 * three floors, the dense low-rise blocks of a city like Delhi stood up as a field of identical
 * cubes; low, they read as the footprints they are with a little relief, and the buildings
 * whose height is known stand up above them. Nothing is left out: every footprint is extruded.
 */
export const BUILDING_DEFAULT_HEIGHT = 4;
/** OpenMapTiles' render_height for a building with no height or levels tags. */
const OMT_UNKNOWN_HEIGHT = 5;
const rise = (full: ExpressionSpecification | number): ExpressionSpecification =>
  ['interpolate', ['linear'], ['zoom'], 15, 0, 16, full] as ExpressionSpecification;

/** A building's height in metres: render_height, or [BUILDING_DEFAULT_HEIGHT] where the data has none. */
const BUILDING_HEIGHT: ExpressionSpecification = [
  'case',
  ['==', ['get', 'render_height'], OMT_UNKNOWN_HEIGHT],
  BUILDING_DEFAULT_HEIGHT,
  ['coalesce', ['get', 'render_height'], BUILDING_DEFAULT_HEIGHT],
];

/** The 3D buildings' opacity: nearly solid, so blocks read as solid massing rather than glassy, and the streets behind show only faintly. */
export const BUILDING_3D_OPACITY = 0.9;

/**
 * How far, in metres, a 3D building's corners are cut off and replaced by a curve
 * (`fill-extrusion-rounded-corner-distance`): the single biggest step away from the hard "stack of
 * cubes" look toward a soft, modern city. It self-caps at a fifth of the shorter edge, so a small
 * footprint keeps its shape instead of turning into a blob. Kept modest. This rounding makes the
 * layer's geometry cost several times as much memory, so the app drops it in the flat/low-detail
 * map mode (map/MapWorldPaint), where buildings are not raised at all.
 */
export const BUILDING_ROUND_M = 5;
/** Corner rounding for the flat building footprints (`fill-rounded-corner-distance`, a 2D fill property): softens the plan view too. */
export const BUILDING_FILL_ROUND_M = 1.5;

/**
 * The 3D buildings: OpenMapTiles' render_height and render_min_height (a
 * storey where a source has none), easing in from flat at zoom 15 so they
 * rise instead of popping up. The colour eases with the height, from a
 * low block close to the land to a tall one a step lighter, so a skyline
 * reads by height instead of as one flat colour. Outlines of buildings
 * mapped with parts (hide_3d) are left out: their parts draw them. Slightly
 * see-through ([BUILDING_3D_OPACITY]): the streets behind a block show
 * faintly. No outline: edges read from the light and the gradient alone.
 */
function building3dLayer(palette: Palette): LayerSpecification {
  return {
    id: BUILDING_3D_LAYER,
    type: 'fill-extrusion',
    source: 'omt',
    'source-layer': 'building',
    minzoom: 15,
    filter: ['!=', ['get', 'hide_3d'], true],
    layout: { 'fill-extrusion-rounded-corner-distance': BUILDING_ROUND_M },
    paint: {
      'fill-extrusion-color': [
        'interpolate',
        ['linear'],
        BUILDING_HEIGHT,
        BUILDING_DEFAULT_HEIGHT,
        palette.building3dLow,
        15,
        palette.building3d,
        40,
        palette.building3dTall,
      ],
      'fill-extrusion-height': rise(BUILDING_HEIGHT),
      'fill-extrusion-base': rise(['coalesce', ['get', 'render_min_height'], 0]),
      'fill-extrusion-opacity': BUILDING_3D_OPACITY,
      'fill-extrusion-vertical-gradient': true,
    },
  };
}

const name: ExpressionSpecification = [
  'coalesce',
  ['get', 'name:en'],
  ['get', 'name_en'],
  ['get', 'name:latin'],
  ['get', 'name'],
];

/** The peak layer's id: the name over its height. */
export const PEAK_LAYER = 'peak';

/** A peak's label: its name, and under it the height in metres ("m") or feet ("ft"), when the tile has one. */
export function peakText(unit: 'm' | 'ft'): ExpressionSpecification {
  const height: ExpressionSpecification =
    unit === 'm'
      ? ['concat', ['to-string', ['round', ['to-number', ['get', 'ele']]]], ' m']
      : ['concat', ['to-string', ['round', ['*', ['to-number', ['get', 'ele']], 3.28084]]], ' ft'];
  return ['format', name, {}, '\n', {}, height, { 'font-scale': 0.85 }];
}

const FONT_REGULAR = ['Noto Sans Regular'];
const FONT_BOLD = ['Noto Sans Bold'];

const minor = ['minor', 'service', 'track'];
const major = ['primary', 'secondary', 'tertiary'];
const highway = ['motorway', 'trunk'];

const width = (stops: [number, number][]): ExpressionSpecification =>
  ['interpolate', ['exponential', 1.6], ['zoom'], ...stops.flat()] as ExpressionSpecification;

// A clear hierarchy ramp: highways stay the widest (just under the route ribbon),
// major roads a step down, minor roads muted thin. The gap between classes widens
// with zoom so big roads read as big and residential streets stay quiet.
const wHighway = width([[8, 1], [12, 3.2], [15, 9.5], [18, 28]]);
const wHighwayCase = width([[8, 1.6], [12, 4.7], [15, 12.5], [18, 34]]);
const wMajor = width([[10, 0.6], [13, 1.8], [15, 5], [18, 18]]);
const wMajorCase = width([[10, 1], [13, 2.7], [15, 7], [18, 22]]);
const wMinor = width([[13, 0.4], [15, 2], [18, 9]]);
const wMinorCase = width([[13, 0.9], [15, 3], [18, 11]]);
// Bridges: the deck keeps the road's width, the casing is wider (a rim about twice as thick from zoom 15).
const wHighwayBridgeCase = width([[8, 1.5], [12, 5], [15, 14], [18, 38]]);
const wMajorBridgeCase = width([[10, 1], [13, 3.6], [15, 9.5], [18, 30]]);
const wMinorBridgeCase = width([[13, 1], [15, 4.5], [18, 17]]);

const cls = (list: string[]): ExpressionSpecification => ['in', ['get', 'class'], ['literal', list]];
const isLine: ExpressionSpecification = ['==', ['geometry-type'], 'LineString'];

// Hiking and cycling trail rendering. The vector tiles' `transportation` layer (OpenMapTiles /
// Planetiler) carries `subclass` (path/footway/cycleway/steps/bridleway), `bicycle` and `mtb_scale`;
// `sac_scale` (hiking grade T1–T6) is NOT in the stock schema, so its colouring stays dormant and
// paths keep the plain `path` colour until the tile build exposes it (docs/data-sources.md). These
// attributes are read by the slimmer, so they are kept in the packs automatically.
const cyclewayTest: ExpressionSpecification = [
  'any',
  ['==', ['get', 'subclass'], 'cycleway'],
  ['==', ['get', 'bicycle'], 'designated'],
];
/** Hiking-path colour by OSM `sac_scale`; the plain path colour when it is absent (dormant today). */
const sacColor = (p: Palette): ExpressionSpecification =>
  [
    'match',
    ['get', 'sac_scale'],
    'hiking',
    p.trailEasy,
    'mountain_hiking',
    p.trailModerate,
    'demanding_mountain_hiking',
    p.trailHard,
    ['alpine_hiking', 'demanding_alpine_hiking', 'difficult_alpine_hiking'],
    p.trailExpert,
    p.path,
  ] as ExpressionSpecification;
/** Cycleway colour by OSM `mtb_scale` (0–6); the plain cycle colour below grade 2 or when absent. */
const mtbColor = (p: Palette): ExpressionSpecification =>
  [
    'step',
    ['to-number', ['get', 'mtb_scale'], -1],
    p.cycleway,
    2,
    p.trailModerate,
    3,
    p.trailHard,
    4,
    p.trailExpert,
  ] as ExpressionSpecification;
/** One path's colour: cycleways (by MTB grade), then hiking paths (by hiking grade), else the plain path colour. */
const pathColor = (p: Palette): ExpressionSpecification =>
  ['case', cyclewayTest, mtbColor(p), ['has', 'sac_scale'], sacColor(p), p.path] as ExpressionSpecification;

function roadLayers(brunnel: 'tunnel' | 'road' | 'bridge', palette: Palette): LayerSpecification[] {
  const brunnelFilter: ExpressionSpecification =
    brunnel === 'road'
      ? ['!', ['in', ['get', 'brunnel'], ['literal', ['tunnel', 'bridge']]]]
      : ['==', ['get', 'brunnel'], brunnel];
  const opacity = brunnel === 'tunnel' ? 0.45 : 1;
  const bridge = brunnel === 'bridge';
  const base = { type: 'line' as const, source: 'omt', 'source-layer': 'transportation' };
  // Bridges over bridges (stacked interchanges): the higher OSM `layer` is drawn last.
  const join = {
    'line-join': 'round' as const,
    'line-cap': 'round' as const,
    ...(bridge ? { 'line-sort-key': BRIDGE_LEVEL } : {}),
  };
  return [
    // Under the bridges' casings, above every ground road (roadLayers('road') comes first).
    ...(bridge ? [bridgeShadowLayer(palette)] : []),
    {
      ...base,
      id: `${brunnel}-minor-case`,
      minzoom: 13,
      filter: ['all', brunnelFilter, cls(minor)],
      layout: join,
      paint: {
        'line-color': bridge ? palette.bridgeMinorCase : palette.roadMinorCase,
        'line-width': bridge ? wMinorBridgeCase : wMinorCase,
        'line-opacity': opacity,
      },
    },
    {
      ...base,
      id: `${brunnel}-major-case`,
      minzoom: 10,
      filter: ['all', brunnelFilter, cls(major)],
      layout: join,
      paint: {
        'line-color': bridge ? palette.bridgeMajorCase : palette.roadMajorCase,
        'line-width': bridge ? wMajorBridgeCase : wMajorCase,
        'line-opacity': opacity,
      },
    },
    {
      ...base,
      id: `${brunnel}-highway-case`,
      filter: ['all', brunnelFilter, cls(highway)],
      layout: join,
      paint: {
        'line-color': bridge ? palette.bridgeHighwayCase : palette.roadHighwayCase,
        'line-width': bridge ? wHighwayBridgeCase : wHighwayCase,
        'line-opacity': opacity,
      },
    },
    {
      ...base,
      id: `${brunnel}-minor`,
      minzoom: 13,
      filter: ['all', brunnelFilter, cls(minor)],
      layout: join,
      paint: { 'line-color': palette.roadMinor, 'line-width': wMinor, 'line-opacity': opacity },
    },
    {
      ...base,
      id: `${brunnel}-major`,
      minzoom: 10,
      filter: ['all', brunnelFilter, cls(major)],
      layout: join,
      paint: { 'line-color': palette.roadMajor, 'line-width': wMajor, 'line-opacity': opacity },
    },
    {
      ...base,
      id: `${brunnel}-highway`,
      filter: ['all', brunnelFilter, cls(highway)],
      layout: join,
      paint: { 'line-color': palette.roadHighway, 'line-width': wHighway, 'line-opacity': opacity },
    },
  ];
}

/** Bridge level for line-sort-key: OpenMapTiles' `layer` (OSM layer=*), 1 where a bridge has none. */
const BRIDGE_LEVEL: ExpressionSpecification = ['coalesce', ['get', 'layer'], 1];

/** The soft ground shadow under every bridge: one layer, below the bridges' casings, above the ground roads. */
export const BRIDGE_SHADOW_LAYER = 'bridge-shadow';

/**
 * Flyovers read as lifted above the road beneath without 3D models: one
 * blurred, translucent line under each bridge, about as wide as its casing
 * and shifted a few pixels down and right on the screen (viewport-anchored,
 * like the buildings' light, so it falls the same way at any bearing or
 * tilt). It shows beside the deck, on the ground road the bridge crosses.
 * One line layer for every road class (the width by class), from zoom 13; a
 * flat layer, no extrusion. The Android app hides it in battery saver
 * (map/Flyovers), like the 3D buildings; the wider, lighter bridge casings
 * stay (they cost nothing extra).
 */
function bridgeShadowLayer(palette: Palette): LayerSpecification {
  const byClass = (h: number, m: number, n: number): ExpressionSpecification =>
    ['match', ['get', 'class'], highway, h, major, m, n] as ExpressionSpecification;
  return {
    id: BRIDGE_SHADOW_LAYER,
    type: 'line',
    source: 'omt',
    'source-layer': 'transportation',
    minzoom: 13,
    filter: ['all', ['==', ['get', 'brunnel'], 'bridge'], cls([...minor, ...major, ...highway])],
    layout: { 'line-join': 'round', 'line-cap': 'butt' },
    paint: {
      'line-color': palette.bridgeShadow,
      'line-opacity': palette.bridgeShadowOpacity,
      'line-width': [
        'interpolate',
        ['exponential', 1.6],
        ['zoom'],
        13,
        byClass(6, 3.6, 1),
        15,
        byClass(15, 10, 4.5),
        18,
        byClass(40, 31, 17),
      ] as ExpressionSpecification,
      'line-blur': ['interpolate', ['linear'], ['zoom'], 13, 1, 15, 3, 18, 8] as ExpressionSpecification,
      'line-translate': [
        'interpolate',
        ['linear'],
        ['zoom'],
        13,
        ['literal', [0.5, 1]],
        15,
        ['literal', [1.5, 3]],
        18,
        ['literal', [3, 7]],
      ] as unknown as ExpressionSpecification,
      'line-translate-anchor': 'viewport',
    },
  };
}

/** The raised flyover decks: one extrusion layer, switched with the 3D buildings (Android: map/Buildings). */
export const FLYOVER_DECK_LAYER = 'flyover-deck';
/** The ground under each deck, darkened (a flat fill), switched with the decks. */
export const FLYOVER_DECK_SHADOW_LAYER = 'flyover-deck-shadow';
/** The pillars under long decks (packs built since flyover_decks.py version 2), switched with the decks. */
export const FLYOVER_PILLAR_LAYER = 'flyover-pillar';
/** The tiles' deck layer (infra/scripts/flyover_decks.py, z14 tiles of packs built since it exists). */
export const FLYOVER_DECK_SOURCE_LAYER = 'flyover_deck';
/** The tiles' pillar layer (flyover_decks.py version 2 and later; older packs have none). */
export const FLYOVER_PILLAR_SOURCE_LAYER = 'flyover_pillar';

/*
 * Deck heights. One formula, mirrored in the Android app (map/DeckHeight, whose unit test reads
 * the exported style and checks it builds the very same expressions): the route's ribbon on a
 * deck and the lifted car must sit on the deck's top, so their heights may not drift apart.
 *
 * Elevated urban roads stand about 8-15 m up, but OpenStreetMap tags most of them layer=1 (the
 * deck's `level`), and 5.5 m a level drew a three-storey flyover as a kerb. So a deck's top is
 * DECK_TOP_M for its class (a motorway, trunk or primary road on a bridge is an elevated road:
 * about four storeys; other classes lower), DECK_M_PER_LEVEL more per level above the first
 * (a flyover over a flyover), times the ramp share near a landing (`ramp` in DECK_RAMP_UNITS).
 */
/** A level-1 deck's top, in metres: motorway, trunk and primary... */
export const DECK_TOP_HIGH_M = 11;
/** ...and the other classes (secondary, tertiary). */
export const DECK_TOP_LOW_M = 8.5;
/** The road classes whose decks stand DECK_TOP_HIGH_M up. */
export const DECK_HIGH_CLASSES: readonly string[] = ['motorway', 'trunk', 'primary'];
/** Height of each level above the first, in metres (a flyover over a road clears about 5 m). */
export const DECK_M_PER_LEVEL = 5;
/** A deck's thickness, in metres: the slab under the road. */
export const DECK_THICKNESS_M = 2.5;
/**
 * A ramp's `ramp` tile attribute is the share of the full height in these units (hundredths): a fine
 * unit so the short ramp pieces step up by small amounts and the incline reads as a smooth slope, not a
 * coarse staircase. Mirrored in the pack builder (infra/scripts/flyover_decks.py RAMP_UNITS) and the
 * Android app (map/DeckHeight RAMP_UNITS); change the three together, and it forces a map rebuild.
 */
export const DECK_RAMP_UNITS = 100;
/**
 * The decks' opacity: nearly solid, so a route passing under one still shows through it, dimmed
 * (with the deck's shadow on it), as passing beneath.
 */
export const DECK_OPACITY = 0.85;
/**
 * How far, in metres, the corners of the raised flyover decks are cut off and replaced by a curve
 * (`fill-extrusion-rounded-corner-distance`, a MapLibre Native layout property from 13.4.0, also in
 * the style spec and maplibre-gl-js): a deck's carriageway reads as a smooth kerb rather than a slab
 * with hard square ends. It self-caps at a fifth of the shorter edge, so a narrow deck stays in
 * proportion. Small, because a carriageway is only ~15 m wide. The property makes a layer's geometry
 * cost several times as much memory, so it is kept to the few deck/pillar features, not every road.
 */
export const DECK_ROUND_M = 1.5;
/** Corner rounding for the slim pillars under a deck: enough to read as round columns, not square posts. */
export const PILLAR_ROUND_M = 1;
/**
 * The decks' height by zoom, as [zoom, factor] stops (linear between them): flat at 14 (where the
 * tiles' decks start), then raised a little at 15 and back to true height at 17. At the follow
 * camera's highway zoom (15) a true 9 m is a few pixels; drawn a touch taller there it still reads
 * as a road up in the air without the thick stepped look a bigger lift gives at drive zoom, and
 * close in it is its own height.
 */
export const DECK_ZOOM_SCALE: readonly (readonly [number, number])[] = [
  [14, 0],
  [15, 1.2],
  [17, 1],
];

/** A deck's top in metres at true scale, from its tile properties (class, level, ramp). */
export const DECK_TOP: ExpressionSpecification = [
  '*',
  [
    '+',
    ['match', ['get', 'class'], [...DECK_HIGH_CLASSES], DECK_TOP_HIGH_M, DECK_TOP_LOW_M],
    ['*', DECK_M_PER_LEVEL, ['-', ['coalesce', ['get', 'level'], 1], 1]],
  ],
  ['/', ['coalesce', ['get', 'ramp'], DECK_RAMP_UNITS], DECK_RAMP_UNITS],
];

/** [metres] (an expression in metres at true scale) by zoom: DECK_ZOOM_SCALE's factor times it, minus [less] metres, never below 0. */
export function deckByZoom(metres: ExpressionSpecification, less = 0): ExpressionSpecification {
  const stop = (k: number): ExpressionSpecification | number => {
    if (k === 0) return 0;
    const scaled: ExpressionSpecification = k === 1 ? metres : ['*', k, metres];
    return less > 0 ? ['max', 0, ['-', scaled, less]] : scaled;
  };
  return ['interpolate', ['linear'], ['zoom'], ...DECK_ZOOM_SCALE.flatMap(([z, k]) => [z, stop(k)])] as ExpressionSpecification;
}

/** The decks and their pillars by class: the highway colour for motorways and trunk roads, else the major one. */
const deckColor = (palette: Palette): ExpressionSpecification =>
  ['match', ['get', 'class'], highway, palette.deckHighway, palette.deckMajor] as ExpressionSpecification;

/**
 * Raised flyovers. MapLibre draws every line layer on the ground, so a road
 * itself cannot be lifted; a fill-extrusion can. The pack pipeline writes
 * each raised road bridge's carriageway as a polygon (layer flyover_deck:
 * `class`, `level` = its OSM layer, and near a landing `ramp`, the share of
 * the full height in twentieths, so a deck steps down to the road it meets
 * instead of ending in a wall). This layer extrudes it as a DECK_THICKNESS_M
 * slab under DECK_TOP, from zoom 14 (deckByZoom), lighter than the ground
 * at night and darker by day so its edge reads; the style's light and the
 * vertical gradient shade its sides. It sits after the bridges' own lines (a
 * slab in front of them covers them, and the ground route under a flyover)
 * and before the buildings (the extrusions hide each other by depth), so
 * everything after it draws over it: the see-through route, the route's
 * own bridges and every label. Packs without the layer draw nothing here.
 */
function flyoverDeckLayer(palette: Palette): LayerSpecification {
  return {
    id: FLYOVER_DECK_LAYER,
    type: 'fill-extrusion',
    source: 'omt',
    'source-layer': FLYOVER_DECK_SOURCE_LAYER,
    minzoom: DECK_ZOOM_SCALE[0]![0],
    layout: { 'fill-extrusion-rounded-corner-distance': DECK_ROUND_M },
    paint: {
      'fill-extrusion-color': deckColor(palette),
      'fill-extrusion-height': deckByZoom(DECK_TOP),
      'fill-extrusion-base': deckByZoom(DECK_TOP, DECK_THICKNESS_M),
      'fill-extrusion-opacity': DECK_OPACITY,
      'fill-extrusion-vertical-gradient': true,
    },
  };
}

/**
 * The ground under a deck, dimmed: one flat fill of the deck polygons on the ground, nudged down
 * and right on the screen like the bridges' shadow (viewport-anchored, so it falls the same way
 * at any bearing). In the tilted view it shows as a band below the raised slab (by day a soft
 * grey; by night the roads and lines under the deck dimmed into the ground), the gap between the
 * two reading as height. No blur (a fill has none) and no extrusion: one cheap layer.
 */
function flyoverDeckShadowLayer(palette: Palette): LayerSpecification {
  return {
    id: FLYOVER_DECK_SHADOW_LAYER,
    type: 'fill',
    source: 'omt',
    'source-layer': FLYOVER_DECK_SOURCE_LAYER,
    minzoom: DECK_ZOOM_SCALE[0]![0],
    paint: {
      'fill-color': palette.deckShadow,
      'fill-opacity': palette.deckShadowOpacity,
      'fill-antialias': true,
      'fill-translate': [
        'interpolate',
        ['linear'],
        ['zoom'],
        14,
        ['literal', [1, 2]],
        15,
        ['literal', [2, 4]],
        17,
        ['literal', [4, 9]],
        18,
        ['literal', [6, 13]],
      ] as unknown as ExpressionSpecification,
      'fill-translate-anchor': 'viewport',
    },
  };
}

/**
 * Pillars under long decks: small square posts from the ground up to the deck's underside, from
 * the tiles' flyover_pillar layer (`class` and `level` of the deck they carry; packs built with
 * flyover_decks.py version 2 and later; older packs have none and draw nothing). Zoom 15 and
 * closer only: further out a post is under a pixel.
 */
function flyoverPillarLayer(palette: Palette): LayerSpecification {
  return {
    id: FLYOVER_PILLAR_LAYER,
    type: 'fill-extrusion',
    source: 'omt',
    'source-layer': FLYOVER_PILLAR_SOURCE_LAYER,
    minzoom: 15,
    layout: { 'fill-extrusion-rounded-corner-distance': PILLAR_ROUND_M },
    paint: {
      'fill-extrusion-color': palette.deckPillar,
      'fill-extrusion-height': deckByZoom(DECK_TOP, DECK_THICKNESS_M),
      'fill-extrusion-base': 0,
      'fill-extrusion-vertical-gradient': true,
    },
  };
}

// ---- Points of interest ------------------------------------------------------

/** A POI symbol layer: the rules of one zoom tier, either the driving set or the rest. */
export interface PoiLayerGroup {
  id: string;
  tier: PoiTier;
  drive: boolean;
  rules: PoiRule[];
}

/**
 * POI layers bottom → top. Higher tiers (fewer, more important places) sit on
 * top so MapLibre places them first; the driving set of a tier sits just above
 * the rest of that tier.
 */
export function poiLayerGroups(rules: readonly PoiRule[] = POI_RULES): PoiLayerGroup[] {
  const groups: PoiLayerGroup[] = [];
  for (const tier of [...POI_TIERS].sort((a, b) => b - a)) {
    for (const drive of [false, true]) {
      const inGroup = rules.filter((r) => r.minzoom === tier && isDriveRule(r) === drive);
      if (inGroup.length) groups.push({ id: `poi${drive ? '-drive' : ''}-z${tier}`, tier, drive, rules: inGroup });
    }
  }
  return groups;
}

/** Layers hidden while navigating by car: every POI layer but the driving ones. */
export const NAV_HIDDEN_LAYERS: readonly string[] = poiLayerGroups()
  .filter((g) => !g.drive)
  .map((g) => g.id);

/** Distinct values, in order. */
const uniq = (xs: string[]): string[] => [...new Set(xs)];

/**
 * ["match", subclass, …, ["match", class, …, fallback]] giving `value(rule)`
 * for the rules of a group. Subclasses win over classes, as in poiRuleFor.
 */
function ruleMatch<T extends string | number | boolean>(
  rules: readonly PoiRule[],
  value: (r: PoiRule) => T,
  fallback: T,
): ExpressionSpecification {
  const bySub: unknown[] = [];
  const byClass: unknown[] = [];
  for (const r of rules) {
    if (r.subclasses?.length) bySub.push(uniq(r.subclasses), value(r));
    if (r.classes?.length) byClass.push(uniq(r.classes), value(r));
  }
  const classExpr = byClass.length ? ['match', ['get', 'class'], ...byClass, fallback] : fallback;
  return (bySub.length ? ['match', ['get', 'subclass'], ...bySub, classExpr] : classExpr) as ExpressionSpecification;
}

/**
 * Filter for a group: the feature's subclass belongs to one of the group's
 * rules, or its subclass belongs to no rule at all and its class does.
 */
function poiFilter(group: PoiLayerGroup): ExpressionSpecification {
  const own = new Set(group.rules.flatMap((r) => r.subclasses ?? []));
  const other = uniq(POI_RULES.filter((r) => !group.rules.includes(r)).flatMap((r) => r.subclasses ?? [])).filter((s) => !own.has(s));
  const classes = uniq(group.rules.flatMap((r) => r.classes ?? []));
  const classTest: ExpressionSpecification = classes.length ? ['in', ['get', 'class'], ['literal', classes]] : ['boolean', false];
  const branches: unknown[] = [];
  if (own.size) branches.push([...own], true);
  if (other.length) branches.push(other, false);
  return (branches.length ? ['match', ['get', 'subclass'], ...branches, classTest] : classTest) as ExpressionSpecification;
}

/**
 * Tiers from this zoom on are minor places (shops, cafés, bus stops…): their
 * layers sit below the street names, so a street name wins over them.
 */
export const MINOR_POI_TIER = 16;

function poiLayers(theme: ThemeId, palette: Palette, which: 'minor' | 'major'): LayerSpecification[] {
  const colours = POI_THEMES[theme];
  const groups = poiLayerGroups().filter((g) => (g.tier >= MINOR_POI_TIER) === (which === 'minor'));
  return groups.map((g) => ({
    id: g.id,
    type: 'symbol',
    source: 'omt',
    'source-layer': 'poi',
    minzoom: g.tier,
    filter: poiFilter(g),
    layout: {
      'icon-image': ruleMatch(g.rules, (r) => poiImageId(r.icon), ''),
      'icon-size': ['interpolate', ['linear'], ['zoom'], 13, 0.7, 16, 0.85, 18, 1],
      'icon-padding': 1,
      'symbol-sort-key': ['coalesce', ['get', 'rank'], 99],
      'text-field': name,
      'text-font': FONT_REGULAR,
      'text-size': ['interpolate', ['linear'], ['zoom'], 14, 11, 18, 12.5],
      'text-anchor': 'top',
      'text-offset': [0, 0.9],
      'text-max-width': 8,
      'text-padding': 2,
      // The badge alone is enough when the name does not fit.
      'text-optional': true,
    },
    paint: {
      'text-color': ruleMatch(g.rules, (r) => colours.categories[r.category].label, palette.label),
      'text-halo-color': palette.halo,
      'text-halo-width': 1.4,
      'text-halo-blur': 0.4,
    },
  }));
}

/** Sprite sheet of a theme (public/sprites, written by scripts/export-sprites.mjs). */
export function spriteUrl(theme: ThemeId): string {
  const base = import.meta.env?.BASE_URL ?? '/';
  return new URL(`${base}sprites/orbit-${theme}`, globalThis.location?.href ?? 'http://localhost/').href;
}

/** First label layer: route layers are inserted below it so names stay readable. */
export const FIRST_LABEL_LAYER = 'road-label';

export function navStyle(
  withBasemap: boolean,
  theme: ThemeId = 'night',
  region?: Region,
  options: StyleOptions = {},
): StyleSpecification {
  const palette = PALETTES[theme];
  const buildings3d = options.buildings3d === true;
  const shields = SHIELD_THEMES[theme];
  const attribution =
    '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap</a> · <a href="https://openmaptiles.org/" target="_blank" rel="noopener noreferrer">OpenMapTiles</a>';
  if (!withBasemap) {
    return {
      version: 8,
      name: 'Orbit (no basemap)',
      glyphs: config.glyphsUrl,
      sources: {},
      layers: [
        { id: 'background', type: 'background', paint: { 'background-color': palette.background } },
        // Placeholder so route layers can still be inserted "below labels".
        { id: FIRST_LABEL_LAYER, type: 'background', paint: { 'background-opacity': 0 } },
      ],
    };
  }
  const majorNames = ['motorway', 'trunk', 'primary'];
  return {
    version: 8,
    name: `Orbit ${theme}`,
    glyphs: config.glyphsUrl,
    sprite: spriteUrl(theme),
    ...(buildings3d ? { light: LIGHTS[theme] } : {}),
    sources: {
      omt: { type: 'vector', url: `pmtiles://${region ? dataUrl(region.pmtiles) : ''}`, attribution },
    },
    layers: [
      { id: 'background', type: 'background', paint: { 'background-color': palette.land } },
      {
        id: 'landuse-residential',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landuse',
        filter: cls(['residential', 'suburb', 'neighbourhood']),
        paint: { 'fill-color': palette.residential },
      },
      {
        id: 'landuse-institutional',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landuse',
        minzoom: 12,
        filter: cls(['hospital', 'school', 'college', 'university', 'kindergarten', 'education']),
        paint: { 'fill-color': palette.institutional },
      },
      {
        id: 'landuse-cemetery',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landuse',
        minzoom: 12,
        filter: cls(['cemetery']),
        paint: { 'fill-color': palette.cemetery },
      },
      {
        id: 'park',
        type: 'fill',
        source: 'omt',
        'source-layer': 'park',
        // Not "protected_area": it can cover a whole historic centre.
        filter: cls(['national_park', 'nature_reserve']),
        paint: { 'fill-color': palette.park, 'fill-opacity': 0.6 },
      },
      {
        id: 'landcover-wood',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landcover',
        filter: cls(['wood', 'forest']),
        paint: { 'fill-color': palette.wood, 'fill-opacity': 0.8 },
      },
      {
        id: 'landcover-grass',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landcover',
        filter: cls(['grass', 'farmland']),
        paint: {
          'fill-color': palette.park,
          // Farmland is quieter than parks and lawns.
          'fill-opacity': ['match', ['get', 'class'], 'farmland', 0.45, 0.9],
        },
      },
      {
        id: 'landcover-sand',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landcover',
        minzoom: 10,
        filter: cls(['sand']),
        paint: { 'fill-color': palette.sand },
      },
      {
        id: 'water',
        type: 'fill',
        source: 'omt',
        'source-layer': 'water',
        paint: { 'fill-color': palette.water },
      },
      {
        id: 'waterway',
        type: 'line',
        source: 'omt',
        'source-layer': 'waterway',
        layout: { 'line-cap': 'round', 'line-join': 'round' },
        paint: {
          'line-color': palette.waterLine,
          'line-width': [
            'interpolate',
            ['exponential', 1.4],
            ['zoom'],
            10,
            ['match', ['get', 'class'], 'river', 0.8, 'canal', 0.4, 0.3],
            16,
            ['match', ['get', 'class'], 'river', 4, 'canal', 2.2, 1.2],
            18,
            ['match', ['get', 'class'], 'river', 9, 'canal', 5, 2],
          ],
        },
      },
      {
        // Flat footprints: a tilted, moving camera costs nothing extra. Hidden while building-3d draws.
        id: BUILDING_LAYER,
        type: 'fill',
        source: 'omt',
        'source-layer': 'building',
        minzoom: 15,
        ...(buildings3d ? { layout: { visibility: 'none' as const } } : {}),
        paint: {
          'fill-color': palette.building,
          'fill-outline-color': palette.buildingOutline,
          'fill-opacity': ['interpolate', ['linear'], ['zoom'], 15, 0.6, 16, 1],
          'fill-rounded-corner-distance': BUILDING_FILL_ROUND_M,
        },
      },
      {
        id: 'boundary-state',
        type: 'line',
        source: 'omt',
        'source-layer': 'boundary',
        filter: ['all', ['==', ['get', 'admin_level'], 4], ['!=', ['get', 'disputed'], 1], ['!=', ['get', 'maritime'], 1]],
        paint: { 'line-color': palette.boundary, 'line-width': 1, 'line-dasharray': [3, 2] },
      },
      ...roadLayers('tunnel', palette),
      // Over the tunnels (and, in the app, the route's tunnel level), under the ground roads.
      ...(options.borders ? borderLayers(palette, options.borders) : []),
      {
        id: 'path',
        type: 'line',
        source: 'omt',
        'source-layer': 'transportation',
        minzoom: 15,
        filter: ['all', isLine, cls(['path']), ['!=', ['get', 'brunnel'], 'tunnel']],
        layout: { 'line-cap': 'round', 'line-join': 'round' },
        // Foot/hiking paths keep the plain path colour; cycleways take the cycle colour, and a graded
        // hiking or MTB trail takes its difficulty colour (pathColor) — one layer, so the driving dim
        // and the map looks keep working unchanged.
        paint: { 'line-color': pathColor(palette), 'line-width': width([[15, 0.8], [18, 2.5]]) },
      },
      {
        id: 'rail',
        type: 'line',
        source: 'omt',
        'source-layer': 'transportation',
        minzoom: 12,
        filter: ['in', ['get', 'class'], ['literal', ['rail', 'transit']]],
        paint: { 'line-color': palette.rail, 'line-width': 1.2, 'line-dasharray': [2, 2] },
      },
      ...roadLayers('road', palette),
      ...roadLayers('bridge', palette),
      // Above every road, below the route and every label. MapLibre does not depth-test a 2D layer
      // drawn after the extrusions against them: placed here, a block hides the streets behind it in
      // a tilted view (clean blocks, no roads painted across their walls), while the route (inserted
      // below FIRST_LABEL_LAYER, so after this) and the names are always drawn over the buildings.
      // The raised decks first: the darkened ground under them, their pillars, then the slab, an
      // extrusion after the bridges' ground lines, so a slab in front covers them (and the ground
      // route under it), and the buildings after it.
      ...(buildings3d
        ? [flyoverDeckShadowLayer(palette), flyoverPillarLayer(palette), flyoverDeckLayer(palette), building3dLayer(palette)]
        : []),
      // Minor places: the first symbols, so the route (inserted below
      // FIRST_LABEL_LAYER) is drawn over them and every name beats them.
      ...poiLayers(theme, palette, 'minor'),
      {
        // Street names, the quietest labels after the minor places.
        id: FIRST_LABEL_LAYER,
        type: 'symbol',
        source: 'omt',
        'source-layer': 'transportation_name',
        minzoom: 15,
        filter: ['all', isLine, cls(['minor', 'service'])],
        layout: {
          'symbol-placement': 'line',
          'text-field': name,
          'text-font': FONT_REGULAR,
          'text-size': ['interpolate', ['linear'], ['zoom'], 15, 10.5, 18, 13],
          'text-max-angle': 30,
          'symbol-spacing': 300,
        },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.4, 'text-halo-blur': 0.4 },
      },
      {
        id: 'road-label-major',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'transportation_name',
        minzoom: 12,
        filter: ['all', isLine, cls([...highway, ...major])],
        layout: {
          'symbol-placement': 'line',
          'text-field': name,
          'text-font': FONT_REGULAR,
          'text-size': [
            'interpolate',
            ['linear'],
            ['zoom'],
            12,
            ['match', ['get', 'class'], majorNames, 11, 10],
            18,
            ['match', ['get', 'class'], majorNames, 15, 13.5],
          ],
          'text-max-angle': 30,
          'symbol-spacing': 400,
          'symbol-sort-key': ['match', ['get', 'class'], majorNames, 0, 1],
        },
        paint: {
          'text-color': ['match', ['get', 'class'], majorNames, palette.labelStrong, palette.label],
          'text-halo-color': palette.halo,
          'text-halo-width': 1.6,
          'text-halo-blur': 0.4,
        },
      },
      {
        id: 'waterway-label',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'waterway',
        minzoom: 13,
        filter: ['all', isLine, cls(['river', 'canal']), ['has', 'name']],
        layout: {
          'symbol-placement': 'line',
          'text-field': name,
          'text-font': FONT_REGULAR,
          'text-size': ['interpolate', ['linear'], ['zoom'], 13, 10, 18, 13],
          'text-letter-spacing': 0.05,
          'text-max-angle': 30,
          'symbol-spacing': 400,
        },
        paint: { 'text-color': palette.waterLabel, 'text-halo-color': palette.halo, 'text-halo-width': 1.2 },
      },
      {
        // Road numbers on a neutral shield (country sign styles come later).
        id: 'road-shield',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'transportation_name',
        minzoom: 9,
        filter: ['all', isLine, cls(majorNames), ['has', 'ref'], ['<=', ['coalesce', ['get', 'ref_length'], 99], 6]],
        layout: {
          'symbol-placement': 'line',
          'symbol-spacing': ['interpolate', ['linear'], ['zoom'], 9, 300, 16, 600],
          'text-field': ['get', 'ref'],
          'text-font': FONT_BOLD,
          'text-size': 10.5,
          'text-rotation-alignment': 'viewport',
          'icon-rotation-alignment': 'viewport',
          'icon-image': ['match', ['get', 'class'], highway, SHIELD_IMAGES.strong, SHIELD_IMAGES.plain],
          'icon-text-fit': 'both',
          'icon-text-fit-padding': [1, 3, 1, 3],
        },
        paint: { 'text-color': ['match', ['get', 'class'], highway, shields.strong.text, shields.plain.text] },
      },
      {
        id: 'water-label',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'water_name',
        layout: { 'text-field': name, 'text-font': FONT_REGULAR, 'text-size': 12 },
        paint: { 'text-color': palette.waterLabel, 'text-halo-color': palette.halo, 'text-halo-width': 1 },
      },
      ...poiLayers(theme, palette, 'major'),
      {
        // Peaks: the name with the height under it (metres here; the Android app switches the
        // unit to feet in place from the Units setting, PEAK_LAYER's text-field).
        id: PEAK_LAYER,
        type: 'symbol',
        source: 'omt',
        'source-layer': 'mountain_peak',
        minzoom: 11,
        filter: ['all', ['has', 'name'], ['has', 'ele']],
        layout: {
          'text-field': peakText('m'),
          'text-font': FONT_REGULAR,
          'text-size': ['interpolate', ['linear'], ['zoom'], 11, 10.5, 16, 12.5],
          'text-max-width': 8,
          'text-anchor': 'top',
          'text-offset': [0, 0.3],
          'symbol-sort-key': ['*', -1, ['coalesce', ['to-number', ['get', 'ele']], 0]],
        },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.4, 'text-halo-blur': 0.5 },
      },
      {
        // House numbers, close up only.
        id: 'housenumber',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'housenumber',
        minzoom: 17,
        layout: { 'text-field': ['get', 'housenumber'], 'text-font': FONT_REGULAR, 'text-size': 10.5, 'text-max-width': 4 },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.2, 'text-opacity': 0.9 },
      },
      {
        id: 'place-minor',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'place',
        minzoom: 12,
        filter: ['in', ['get', 'class'], ['literal', ['suburb', 'neighbourhood', 'quarter', 'village']]],
        layout: {
          'text-field': name,
          'text-font': FONT_REGULAR,
          'text-size': ['interpolate', ['linear'], ['zoom'], 12, 11, 16, 13.5],
          'text-transform': 'uppercase',
          'text-letter-spacing': 0.1,
          'text-max-width': 8,
        },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.4, 'text-halo-blur': 0.5, 'text-opacity': 0.85 },
      },
      {
        id: 'place-major',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'place',
        filter: ['in', ['get', 'class'], ['literal', ['city', 'town']]],
        layout: {
          'text-field': name,
          'text-font': FONT_BOLD,
          // A confident, well-spaced type scale: towns a little smaller than cities win at every zoom.
          'text-size': ['interpolate', ['linear'], ['zoom'], 6, 11, 10, 14, 14, 18, 16, 20],
          'text-letter-spacing': 0.01,
          'text-max-width': 7,
        },
        paint: { 'text-color': palette.labelStrong, 'text-halo-color': palette.halo, 'text-halo-width': 1.8, 'text-halo-blur': 0.5 },
      },
    ],
  };
}

/** Is the PMTiles archive reachable? (One tiny range request.) */
export async function basemapAvailable(region: Region): Promise<boolean> {
  try {
    const res = await fetch(dataUrl(region.pmtiles), { headers: { Range: 'bytes=0-6' } });
    if (!res.ok) return false;
    const magic = new TextDecoder().decode(await res.arrayBuffer());
    return magic.startsWith('PMTiles');
  } catch {
    return false;
  }
}

/**
 * Re-colour the basemap in place: copy every paint property of the target
 * theme's layers onto the live map and swap the sprite sheet (same image ids,
 * other colours). Layers added at runtime are untouched.
 */
export function applyTheme(
  map: import('maplibre-gl').Map,
  withBasemap: boolean,
  theme: ThemeId,
  options: StyleOptions = {},
): void {
  const style = navStyle(withBasemap, theme, undefined, options);
  if (style.light) map.setLight(style.light);
  for (const layer of style.layers) {
    if (!map.getLayer(layer.id) || !('paint' in layer) || !layer.paint) continue;
    for (const [prop, value] of Object.entries(layer.paint)) {
      map.setPaintProperty(layer.id, prop as Parameters<typeof map.setPaintProperty>[1], value);
    }
  }
  if (withBasemap) {
    const url = spriteUrl(theme);
    if (map.getSprite()[0]?.url !== url) map.setSprite(url);
  }
}

/**
 * Navigation mode: while navigating, hide the minor points of interest and keep
 * a curated, zoom-tiered set of landmarks a driver steers by (the driving set,
 * isDriveRule: transit hubs, hospitals, places of worship, schools and colleges,
 * malls and supermarkets, parks, and the driver's own stops — fuel, charging and
 * parking). The camera follows the route, so what is on screen is near it. Cheap:
 * a visibility flip on a few layers, never a style reload; layers already in the
 * wanted state are left alone. NavController turns it on when a trip starts, again
 * after a style load, and off at the end. The Android app applies the same set
 * (metadata["orbit:navigation-hidden-layers"] in the exported style).
 */
export function setNavigationPois(
  map: Pick<import('maplibre-gl').Map, 'getLayer' | 'getLayoutProperty' | 'setLayoutProperty'>,
  navigating: boolean,
): void {
  const want = navigating ? 'none' : 'visible';
  for (const id of NAV_HIDDEN_LAYERS) {
    if (!map.getLayer(id)) continue;
    if ((map.getLayoutProperty(id, 'visibility') ?? 'visible') !== want) map.setLayoutProperty(id, 'visibility', want);
  }
}
