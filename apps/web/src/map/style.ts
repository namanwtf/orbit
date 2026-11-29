/**
 * Orbit map styles for OpenMapTiles-schema vector tiles (Planetiler), generated
 * from theme tokens: one layer stack, several palettes ("night", "day").
 * Deliberately lean: flat fills, no 3D extrusions (nothing to re-draw in 3D
 * while the camera follows the car), points of interest only from zoom 13 and
 * filtered to what people look for. The app picks night or day automatically
 * (sun + device setting) unless the user chooses one.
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
 * sit below the street names. While navigating by car only fuel, charging
 * and parking stay (setNavigationPois).
 *
 * Borders: only state-level (admin_level 4), non-disputed boundaries are drawn.
 * Country borders are never drawn from OSM/Natural Earth; see
 * docs/data-sources.md ("India's borders") for why and the plan.
 */
import type { ExpressionSpecification, LayerSpecification, StyleSpecification } from 'maplibre-gl';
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
  background: '#0d121c',
  land: '#111827',
  water: '#0b2236',
  waterLine: '#123049',
  park: '#10231c',
  wood: '#0f2019',
  sand: '#1a1d22',
  institutional: '#151b29',
  cemetery: '#12201c',
  building: '#182131',
  buildingOutline: '#1f2a3d',
  residential: '#121a27',
  rail: '#2a3346',
  path: '#2b3547',
  roadMinor: '#222b3b',
  roadMinorCase: '#151c28',
  roadMajor: '#2c3850',
  roadMajorCase: '#18202e',
  roadHighway: '#37466a',
  roadHighwayCase: '#1b2336',
  label: '#8e9ab0',
  labelStrong: '#c4cddc',
  halo: '#0d121c',
  boundary: '#3a4560',
  waterLabel: '#4f7ea3',
};

export type Palette = typeof NIGHT;

const DAY: Palette = {
  background: '#eef1f5',
  land: '#f2f0eb',
  water: '#a9cbe8',
  waterLine: '#8fb8dd',
  park: '#d3e8c8',
  wood: '#c6e0b8',
  sand: '#f1e9d2',
  institutional: '#ece6de',
  cemetery: '#dbe5d3',
  building: '#e2ddd5',
  buildingOutline: '#d2ccc2',
  residential: '#ebe8e2',
  rail: '#b8bcc6',
  path: '#c9c3b8',
  roadMinor: '#ffffff',
  roadMinorCase: '#d6d9df',
  roadMajor: '#fff6d8',
  roadMajorCase: '#e2c97c',
  roadHighway: '#ffd98a',
  roadHighwayCase: '#d9a43c',
  label: '#4b5563',
  labelStrong: '#1f2937',
  halo: '#ffffff',
  boundary: '#9aa3b5',
  waterLabel: '#3b6d99',
};

export const PALETTES: Record<ThemeId, Palette> = { night: NIGHT, day: DAY };

const name: ExpressionSpecification = [
  'coalesce',
  ['get', 'name:en'],
  ['get', 'name_en'],
  ['get', 'name:latin'],
  ['get', 'name'],
];

const FONT_REGULAR = ['Noto Sans Regular'];
const FONT_BOLD = ['Noto Sans Bold'];

const minor = ['minor', 'service', 'track'];
const major = ['primary', 'secondary', 'tertiary'];
const highway = ['motorway', 'trunk'];

const width = (stops: [number, number][]): ExpressionSpecification =>
  ['interpolate', ['exponential', 1.6], ['zoom'], ...stops.flat()] as ExpressionSpecification;

const wHighway = width([[8, 1], [12, 3], [15, 9], [18, 28]]);
const wHighwayCase = width([[8, 1.5], [12, 4.5], [15, 12], [18, 34]]);
const wMajor = width([[10, 0.6], [13, 2], [15, 6], [18, 22]]);
const wMajorCase = width([[10, 1], [13, 3], [15, 8], [18, 26]]);
const wMinor = width([[13, 0.5], [15, 2.5], [18, 12]]);
const wMinorCase = width([[13, 1], [15, 3.5], [18, 14]]);

const cls = (list: string[]): ExpressionSpecification => ['in', ['get', 'class'], ['literal', list]];
const isLine: ExpressionSpecification = ['==', ['geometry-type'], 'LineString'];

function roadLayers(brunnel: 'tunnel' | 'road' | 'bridge', palette: Palette): LayerSpecification[] {
  const brunnelFilter: ExpressionSpecification =
    brunnel === 'road'
      ? ['!', ['in', ['get', 'brunnel'], ['literal', ['tunnel', 'bridge']]]]
      : ['==', ['get', 'brunnel'], brunnel];
  const opacity = brunnel === 'tunnel' ? 0.45 : 1;
  const base = { type: 'line' as const, source: 'omt', 'source-layer': 'transportation' };
  const join = { 'line-join': 'round' as const, 'line-cap': 'round' as const };
  return [
    {
      ...base,
      id: `${brunnel}-minor-case`,
      minzoom: 13,
      filter: ['all', brunnelFilter, cls(minor)],
      layout: join,
      paint: { 'line-color': palette.roadMinorCase, 'line-width': wMinorCase, 'line-opacity': opacity },
    },
    {
      ...base,
      id: `${brunnel}-major-case`,
      minzoom: 10,
      filter: ['all', brunnelFilter, cls(major)],
      layout: join,
      paint: { 'line-color': palette.roadMajorCase, 'line-width': wMajorCase, 'line-opacity': opacity },
    },
    {
      ...base,
      id: `${brunnel}-highway-case`,
      filter: ['all', brunnelFilter, cls(highway)],
      layout: join,
      paint: { 'line-color': palette.roadHighwayCase, 'line-width': wHighwayCase, 'line-opacity': opacity },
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
      'text-size': ['interpolate', ['linear'], ['zoom'], 14, 10.5, 18, 12.5],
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

export function navStyle(withBasemap: boolean, theme: ThemeId = 'night', region?: Region): StyleSpecification {
  const palette = PALETTES[theme];
  const shields = SHIELD_THEMES[theme];
  const attribution =
    '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">© OpenStreetMap</a> · <a href="https://openmaptiles.org/" target="_blank" rel="noopener">OpenMapTiles</a>';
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
        // Flat footprints only: no 3D extrusion, so a tilted, moving camera costs nothing extra.
        id: 'building',
        type: 'fill',
        source: 'omt',
        'source-layer': 'building',
        minzoom: 15,
        paint: {
          'fill-color': palette.building,
          'fill-outline-color': palette.buildingOutline,
          'fill-opacity': ['interpolate', ['linear'], ['zoom'], 15, 0.6, 16, 1],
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
      {
        id: 'path',
        type: 'line',
        source: 'omt',
        'source-layer': 'transportation',
        minzoom: 15,
        filter: ['all', isLine, cls(['path']), ['!=', ['get', 'brunnel'], 'tunnel']],
        layout: { 'line-cap': 'round', 'line-join': 'round' },
        paint: { 'line-color': palette.path, 'line-width': width([[15, 0.8], [18, 2.5]]) },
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
          'text-size': ['interpolate', ['linear'], ['zoom'], 15, 10, 18, 13],
          'text-max-angle': 30,
          'symbol-spacing': 300,
        },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.5 },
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
        id: 'place-minor',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'place',
        minzoom: 12,
        filter: ['in', ['get', 'class'], ['literal', ['suburb', 'neighbourhood', 'quarter', 'village']]],
        layout: {
          'text-field': name,
          'text-font': FONT_REGULAR,
          'text-size': ['interpolate', ['linear'], ['zoom'], 12, 11, 16, 14],
          'text-transform': 'uppercase',
          'text-letter-spacing': 0.08,
          'text-max-width': 8,
        },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.5, 'text-opacity': 0.8 },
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
          'text-size': ['interpolate', ['linear'], ['zoom'], 8, 12, 14, 18],
        },
        paint: { 'text-color': palette.labelStrong, 'text-halo-color': palette.halo, 'text-halo-width': 2 },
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
export function applyTheme(map: import('maplibre-gl').Map, withBasemap: boolean, theme: ThemeId): void {
  for (const layer of navStyle(withBasemap, theme, undefined).layers) {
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
 * Navigation mode: while navigating, hide every point of interest except fuel,
 * charging and parking (the camera follows the route, so what is on screen is
 * what is near it). Cheap: a visibility flip on a few layers, never a style
 * reload; layers already in the wanted state are left alone. NavController
 * turns it on when a trip starts, again after a style load, and off at the end.
 * The Android app applies the same set (metadata["orbit:navigation-hidden-layers"]
 * in the exported style).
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
