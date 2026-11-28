/**
 * Orbit "night drive" style for OpenMapTiles-schema vector tiles (Planetiler).
 * Deliberately sparse: fewer layers and no 3D extrusions means less GPU work
 * per frame, and a dark palette is cheaper on OLED screens.
 *
 * Borders: only state-level (admin_level 4), non-disputed boundaries are drawn.
 * Country borders are never drawn from OSM/Natural Earth; see
 * docs/data-sources.md ("India's borders") for why and the plan.
 */
import type { ExpressionSpecification, LayerSpecification, StyleSpecification } from 'maplibre-gl';
import { config } from '../config';

export const palette = {
  background: '#0d121c',
  land: '#111827',
  water: '#0b2236',
  waterLine: '#123049',
  park: '#10231c',
  wood: '#0f2019',
  building: '#182131',
  buildingOutline: '#1f2a3d',
  residential: '#121a27',
  rail: '#2a3346',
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
};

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

function roadLayers(brunnel: 'tunnel' | 'road' | 'bridge'): LayerSpecification[] {
  const brunnelFilter: ExpressionSpecification =
    brunnel === 'road'
      ? ['!', ['in', ['get', 'brunnel'], ['literal', ['tunnel', 'bridge']]]]
      : ['==', ['get', 'brunnel'], brunnel];
  const cls = (list: string[]): ExpressionSpecification => ['in', ['get', 'class'], ['literal', list]];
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

/** First label layer: route layers are inserted below it so names stay readable. */
export const FIRST_LABEL_LAYER = 'road-label';

export function navStyle(withBasemap: boolean): StyleSpecification {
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
  return {
    version: 8,
    name: 'Orbit Night Drive',
    glyphs: config.glyphsUrl,
    sources: {
      omt: { type: 'vector', url: `pmtiles://${config.pmtilesUrl}`, attribution },
    },
    layers: [
      { id: 'background', type: 'background', paint: { 'background-color': palette.land } },
      {
        id: 'landuse-residential',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landuse',
        filter: ['in', ['get', 'class'], ['literal', ['residential', 'suburb', 'neighbourhood']]],
        paint: { 'fill-color': palette.residential },
      },
      {
        id: 'park',
        type: 'fill',
        source: 'omt',
        'source-layer': 'park',
        paint: { 'fill-color': palette.park },
      },
      {
        id: 'landcover-green',
        type: 'fill',
        source: 'omt',
        'source-layer': 'landcover',
        filter: ['in', ['get', 'class'], ['literal', ['grass', 'wood', 'farmland']]],
        paint: { 'fill-color': palette.wood, 'fill-opacity': 0.7 },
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
        paint: { 'line-color': palette.waterLine, 'line-width': width([[10, 0.5], [16, 3]]) },
      },
      {
        id: 'building',
        type: 'fill',
        source: 'omt',
        'source-layer': 'building',
        minzoom: 15,
        paint: { 'fill-color': palette.building, 'fill-outline-color': palette.buildingOutline },
      },
      {
        id: 'boundary-state',
        type: 'line',
        source: 'omt',
        'source-layer': 'boundary',
        filter: ['all', ['==', ['get', 'admin_level'], 4], ['!=', ['get', 'disputed'], 1], ['!=', ['get', 'maritime'], 1]],
        paint: { 'line-color': palette.boundary, 'line-width': 1, 'line-dasharray': [3, 2] },
      },
      ...roadLayers('tunnel'),
      {
        id: 'rail',
        type: 'line',
        source: 'omt',
        'source-layer': 'transportation',
        minzoom: 12,
        filter: ['in', ['get', 'class'], ['literal', ['rail', 'transit']]],
        paint: { 'line-color': palette.rail, 'line-width': 1.2, 'line-dasharray': [2, 2] },
      },
      ...roadLayers('road'),
      ...roadLayers('bridge'),
      {
        id: FIRST_LABEL_LAYER,
        type: 'symbol',
        source: 'omt',
        'source-layer': 'transportation_name',
        minzoom: 13,
        layout: {
          'symbol-placement': 'line',
          'text-field': name,
          'text-font': FONT_REGULAR,
          'text-size': ['interpolate', ['linear'], ['zoom'], 13, 10, 18, 14],
          'text-max-angle': 30,
          'symbol-spacing': 350,
        },
        paint: { 'text-color': palette.label, 'text-halo-color': palette.halo, 'text-halo-width': 1.5 },
      },
      {
        id: 'water-label',
        type: 'symbol',
        source: 'omt',
        'source-layer': 'water_name',
        layout: { 'text-field': name, 'text-font': FONT_REGULAR, 'text-size': 12 },
        paint: { 'text-color': '#4f7ea3', 'text-halo-color': palette.halo, 'text-halo-width': 1 },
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
export async function basemapAvailable(): Promise<boolean> {
  try {
    const res = await fetch(config.pmtilesUrl, { headers: { Range: 'bytes=0-6' } });
    if (!res.ok) return false;
    const magic = new TextDecoder().decode(await res.arrayBuffer());
    return magic.startsWith('PMTiles');
  } catch {
    return false;
  }
}
