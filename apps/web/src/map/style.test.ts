import { describe, expect, it } from 'vitest';
import { createExpression, featureFilter, validateStyleMin } from '@maplibre/maplibre-gl-style-spec';
import type { FillExtrusionLayerSpecification, LayerSpecification, LineLayerSpecification, StyleSpecification } from 'maplibre-gl';
import {
  BORDER_COUNTRY_LAYER,
  BORDER_INDIA_LAYER,
  BORDER_LAYERS,
  BORDER_LOCAL_DISPUTED_LAYER,
  BORDER_LOCAL_LAYER,
  BORDER_VIEW_LAYERS,
  BORDER_VIEWS,
  BRIDGE_SHADOW_LAYER,
  BUILDING_3D_LAYER,
  BUILDING_LAYER,
  BUILDING_3D_OPACITY,
  BUILDING_DEFAULT_HEIGHT,
  DECK_M_PER_LEVEL,
  DECK_OPACITY,
  DECK_RAMP_UNITS,
  DECK_THICKNESS_M,
  DECK_TOP_HIGH_M,
  DECK_TOP_LOW_M,
  FLYOVER_DECK_LAYER,
  FLYOVER_DECK_SHADOW_LAYER,
  FLYOVER_DECK_SOURCE_LAYER,
  FLYOVER_PILLAR_LAYER,
  FLYOVER_PILLAR_SOURCE_LAYER,
  PEAK_LAYER,
  FIRST_LABEL_LAYER,
  MINOR_POI_TIER,
  NATIVE_STYLE_OPTIONS,
  NAV_HIDDEN_LAYERS,
  PALETTES,
  navStyle,
  peakText,
  poiLayerGroups,
  setNavigationPois,
  type ThemeId,
} from './style';
import {
  DRIVE_ICONS,
  POI_CATEGORIES,
  POI_RULES,
  POI_THEMES,
  SHIELD_IMAGES,
  isDriveRule,
  poiImageId,
  poiRuleFor,
} from './icons/poi';

// Files checked here, collected by Vite at test time (no Node APIs in the app's type program).
type SpriteIndex = Record<string, { pixelRatio: number; width: number }>;
const glyphFiles = Object.keys(import.meta.glob('./icons/*.svg', { query: '?raw' }));
const spriteIndexes = import.meta.glob<SpriteIndex>(
  ['../../public/sprites/*.json', '../../../android/app/src/main/assets/sprites/*.json'],
  { eager: true, import: 'default' },
);
const spritePngs = Object.keys(
  import.meta.glob(['../../public/sprites/*.png', '../../../android/app/src/main/assets/sprites/*.png'], { query: '?url' }),
);
const androidStyles = import.meta.glob<StyleSpecification>('../../../android/app/src/main/assets/styles/*.json', {
  eager: true,
  import: 'default',
});
const themes = Object.keys(PALETTES) as ThemeId[];
const layersOf = (s: StyleSpecification) => s.layers;
const byId = (s: StyleSpecification, id: string) => s.layers.find((l) => l.id === id)!;

type Props = Record<string, string | number>;
const point = (properties: Props) => ({ type: 1 as const, properties, geometry: [] });

/** POI layers of a style that would draw a feature at a zoom, with the icon each would use. */
function poiHits(style: StyleSpecification, props: Props, zoom: number): { id: string; icon: string }[] {
  const hits: { id: string; icon: string }[] = [];
  for (const layer of layersOf(style)) {
    if (layer.type !== 'symbol' || !('source-layer' in layer) || layer['source-layer'] !== 'poi') continue;
    if ((layer.minzoom ?? 0) > zoom) continue;
    if (!featureFilter(layer.filter, `${layer.id}.filter`).filter({ zoom }, point(props))) continue;
    const expr = createExpression(layer.layout!['icon-image'], `${layer.id}.layout.icon-image`);
    if (expr.result !== 'success') throw new Error(`bad icon-image in ${layer.id}`);
    hits.push({ id: layer.id, icon: String(expr.value.evaluate({ zoom }, point(props))) });
  }
  return hits;
}

describe('map style', () => {
  it('is a valid MapLibre style in every theme, with and without a basemap', () => {
    for (const theme of themes) {
      for (const withBasemap of [true, false]) {
        for (const options of [{}, NATIVE_STYLE_OPTIONS]) {
          const errors = validateStyleMin(navStyle(withBasemap, theme, undefined, options) as never);
          expect(errors.map((e) => e.message), `${theme} ${withBasemap} ${JSON.stringify(options)}`).toEqual([]);
        }
      }
    }
  });

  it('themes differ only in paint and sprite, so applyTheme can switch in place', () => {
    const strip = (s: StyleSpecification) =>
      s.layers.map((l) => ({ ...l, paint: undefined }) as LayerSpecification);
    for (const options of [{}, NATIVE_STYLE_OPTIONS]) {
      const [a, b] = themes.map((t) => navStyle(true, t, undefined, options));
      expect(strip(a!)).toEqual(strip(b!));
      expect(a!.sprite).not.toEqual(b!.sprite);
    }
  });

  it('never draws international boundaries, and extrudes nothing by default (the web prototype)', () => {
    for (const layer of navStyle(true, 'night').layers) {
      expect(layer.type).not.toBe('fill-extrusion');
      if ('source-layer' in layer && layer['source-layer'] === 'boundary') {
        expect(JSON.stringify(layer.filter)).toContain('["==",["get","admin_level"],4]');
      }
    }
    expect(navStyle(true, 'night').light).toBeUndefined();
  });

  it('country borders (the native export): four layers, one view visible at a time', () => {
    for (const theme of themes) {
      for (const view of BORDER_VIEWS) {
        const style = navStyle(true, theme, undefined, { ...NATIVE_STYLE_OPTIONS, borders: view });
        const borders = style.layers.filter((l) => BORDER_LAYERS.includes(l.id)) as LineLayerSpecification[];
        expect(borders.map((l) => l.id)).toEqual([...BORDER_LAYERS]);
        const visible = borders.filter((l) => (l.layout?.visibility ?? 'visible') === 'visible').map((l) => l.id);
        expect(visible, view).toEqual([...BORDER_VIEW_LAYERS[view]]);
        for (const l of borders) expect(l.paint?.['line-color'], l.id).toBe(PALETTES[theme].country);
        // Over the land and water fills, under the roads.
        const ids = style.layers.map((l) => l.id);
        for (const id of BORDER_LAYERS) {
          expect(ids.indexOf(id)).toBeGreaterThan(ids.indexOf('water'));
          expect(ids.indexOf(id)).toBeLessThan(ids.indexOf('road-minor'));
        }
      }
    }
    // The export starts in the neutral view; the app sets the user's.
    expect(NATIVE_STYLE_OPTIONS.borders).toBe('neutral');
  });

  it('border filters: what each view draws of a line', () => {
    const style = navStyle(true, 'night', undefined, NATIVE_STYLE_OPTIONS);
    const line = (props: Props) => ({ type: 2 as const, properties: props, geometry: [] });
    const drawnBy = (sourceLayer: string, props: Props) =>
      (style.layers as LineLayerSpecification[])
        .filter((l) => BORDER_LAYERS.includes(l.id) && l['source-layer'] === sourceLayer)
        .filter((l) => featureFilter(l.filter, `${l.id}.filter`).filter({ zoom: 6 }, line(props)))
        .map((l) => l.id);
    const views = (ids: string[]) => BORDER_VIEWS.filter((v) => ids.some((id) => BORDER_VIEW_LAYERS[v].includes(id)));
    // An undisputed country line: every view.
    const plain = drawnBy('boundary', { admin_level: 2, disputed: 0, maritime: 0 });
    expect(plain).toEqual([BORDER_COUNTRY_LAYER, BORDER_LOCAL_LAYER]);
    expect(views(plain)).toEqual(['local', 'india', 'neutral']);
    // A disputed line on the ground (a line of control): the local view only, dashed.
    const disputed = drawnBy('boundary', { admin_level: 2, disputed: 1, maritime: 0, claimed_by: 'IN' });
    expect(disputed).toEqual([BORDER_LOCAL_DISPUTED_LAYER]);
    expect(views(disputed)).toEqual(['local']);
    expect((byId(style, BORDER_LOCAL_DISPUTED_LAYER) as LineLayerSpecification).paint?.['line-dasharray']).toBeDefined();
    // A line India's map adds (a claim line): the india view only.
    const claim = drawnBy('boundary_view', { view: 'IN', admin_level: 2 });
    expect(claim).toEqual([BORDER_INDIA_LAYER]);
    expect(views(claim)).toEqual(['india']);
    expect(drawnBy('boundary_view', { view: 'CN', admin_level: 2 })).toEqual([]);
    // Maritime and state lines: no country border layer.
    expect(drawnBy('boundary', { admin_level: 2, disputed: 0, maritime: 1 })).toEqual([]);
    expect(drawnBy('boundary', { admin_level: 4, disputed: 0, maritime: 0 })).toEqual([]);
  });

  it('3D buildings (the native export): an extrusion layer above the roads, the flat one hidden', () => {
    for (const theme of themes) {
      const style = navStyle(true, theme, undefined, NATIVE_STYLE_OPTIONS);
      const ids = style.layers.map((l) => l.id);
      const extrusions = style.layers.filter((l) => l.type === 'fill-extrusion');
      expect(extrusions.map((l) => l.id)).toEqual([FLYOVER_PILLAR_LAYER, FLYOVER_DECK_LAYER, BUILDING_3D_LAYER]);
      const b3d = byId(style, BUILDING_3D_LAYER) as FillExtrusionLayerSpecification;
      expect(b3d.minzoom).toBe(15);
      expect(b3d.layout?.visibility ?? 'visible').toBe('visible');
      expect(byId(style, BUILDING_LAYER).layout?.visibility).toBe('none');
      expect(style.light?.anchor).toBe('viewport');
      // Above every road (they hide behind blocks), below the route's insertion point and the labels.
      expect(ids.indexOf(BUILDING_3D_LAYER)).toBeGreaterThan(ids.indexOf('bridge-highway'));
      expect(ids.indexOf(BUILDING_3D_LAYER)).toBeLessThan(style.layers.findIndex((l) => l.type === 'symbol'));
      expect(ids.indexOf(BUILDING_3D_LAYER)).toBeLessThan(ids.indexOf(FIRST_LABEL_LAYER));
      const paint = b3d.paint as Record<string, unknown>;
      expect(paint['fill-extrusion-vertical-gradient']).toBe(true);
      // Nearly solid: solid massing, the streets behind show only faintly.
      expect(paint['fill-extrusion-opacity']).toBe(BUILDING_3D_OPACITY);
      expect(BUILDING_3D_OPACITY).toBeGreaterThanOrEqual(0.6);
      expect(BUILDING_3D_OPACITY).toBeLessThanOrEqual(0.9);
      // Heights rise from flat at zoom 15 to render_height at 16 (a low 4 m block where a source has
      // none or OpenMapTiles' 5 m default: no block of unknown height stands as a tall cube).
      const height = createExpression(paint['fill-extrusion-height'], 'height');
      const base = createExpression(paint['fill-extrusion-base'], 'base');
      if (height.result !== 'success' || base.result !== 'success') throw new Error('bad height expression');
      const tall = { type: 3 as const, properties: { render_height: 40, render_min_height: 10 }, geometry: [] };
      const bare = { type: 3 as const, properties: {}, geometry: [] };
      expect(height.value.evaluate({ zoom: 15 }, tall)).toBe(0);
      expect(height.value.evaluate({ zoom: 15.5 }, tall)).toBeCloseTo(20);
      expect(height.value.evaluate({ zoom: 16 }, tall)).toBe(40);
      expect(BUILDING_DEFAULT_HEIGHT).toBe(4);
      expect(height.value.evaluate({ zoom: 17 }, bare)).toBe(BUILDING_DEFAULT_HEIGHT);
      const untagged = { type: 3 as const, properties: { render_height: 5, render_min_height: 0 }, geometry: [] };
      expect(height.value.evaluate({ zoom: 16 }, untagged)).toBe(BUILDING_DEFAULT_HEIGHT);
      // Every building still draws (none is filtered out for its height), even a flat one.
      expect(height.value.evaluate({ zoom: 16 }, { ...bare, properties: { render_height: 0 } })).toBe(0);
      // Coloured by height: low blocks a shade into the ground, the theme's colour at 15 m, tall ones lighter.
      const P = PALETTES[theme];
      const colour = paint['fill-extrusion-color'] as unknown[];
      expect(colour.slice(0, 2)).toEqual(['interpolate', ['linear']]);
      expect(colour.slice(3)).toEqual([BUILDING_DEFAULT_HEIGHT, P.building3dLow, 15, P.building3d, 40, P.building3dTall]);
      // Its input is the building's height as drawn (an unknown height reads as the low default).
      const by = createExpression(colour[2], 'height');
      if (by.result !== 'success') throw new Error('bad colour input');
      expect(by.value.evaluate({ zoom: 16 }, bare)).toBe(BUILDING_DEFAULT_HEIGHT);
      expect(by.value.evaluate({ zoom: 16 }, untagged)).toBe(BUILDING_DEFAULT_HEIGHT);
      expect(by.value.evaluate({ zoom: 16 }, tall)).toBe(40);
      // Low blocks a shade darker than the theme's colour, tall ones lighter.
      const luma = (c: string) => {
        const n = parseInt(c.slice(1), 16);
        return 0.2126 * ((n >> 16) & 255) + 0.7152 * ((n >> 8) & 255) + 0.0722 * (n & 255);
      };
      expect(luma(P.building3dLow)).toBeLessThan(luma(P.building3d));
      expect(luma(P.building3dTall)).toBeGreaterThan(luma(P.building3d));
      const low = { type: 3 as const, properties: { render_height: 4 }, geometry: [] };
      expect(height.value.evaluate({ zoom: 16 }, low)).toBe(4);
      expect(base.value.evaluate({ zoom: 16 }, tall)).toBe(10);
      expect(base.value.evaluate({ zoom: 16 }, bare)).toBe(0);
      // Outlines of buildings drawn by their parts are left out.
      const filter = featureFilter(b3d.filter, 'filter');
      expect(filter.filter({ zoom: 16 }, { ...tall, properties: { hide_3d: true } } as never)).toBe(false);
      expect(filter.filter({ zoom: 16 }, tall as never)).toBe(true);
    }
    // Without a basemap there is nothing to extrude.
    expect(navStyle(false, 'day', undefined, NATIVE_STYLE_OPTIONS).layers.some((l) => l.type === 'fill-extrusion')).toBe(false);
  });

  it('flyovers: a blurred ground shadow and a wider, lighter casing lift bridges above the roads they cross', () => {
    const line = (props: Props) => ({ type: 2 as const, properties: props, geometry: [] });
    for (const theme of themes) {
      for (const options of [{}, NATIVE_STYLE_OPTIONS]) {
        const style = navStyle(true, theme, undefined, options);
        const ids = style.layers.map((l) => l.id);
        const shadow = byId(style, BRIDGE_SHADOW_LAYER) as LineLayerSpecification;
        expect(shadow.type).toBe('line');
        expect(shadow.minzoom).toBe(13);
        // Above every ground road, below every bridge casing and deck.
        const s = ids.indexOf(BRIDGE_SHADOW_LAYER);
        for (const id of ids.filter((i) => /^(road|tunnel)-(minor|major|highway)/.test(i))) expect(s).toBeGreaterThan(ids.indexOf(id));
        for (const id of ids.filter((i) => i.startsWith('bridge-') && i !== BRIDGE_SHADOW_LAYER)) {
          expect(s).toBeLessThan(ids.indexOf(id));
        }
        // Bridges of every road class only, never ground roads, tunnels or rail bridges.
        const f = featureFilter(shadow.filter, 'filter');
        const at = (props: Props) => f.filter({ zoom: 16 }, line(props) as never);
        for (const cls of ['motorway', 'trunk', 'primary', 'secondary', 'tertiary', 'minor', 'service']) {
          expect(at({ class: cls, brunnel: 'bridge' }), cls).toBe(true);
          expect(at({ class: cls }), cls).toBe(false);
          expect(at({ class: cls, brunnel: 'tunnel' }), cls).toBe(false);
        }
        expect(at({ class: 'rail', brunnel: 'bridge' })).toBe(false);
        const paint = shadow.paint as Record<string, unknown>;
        expect(paint['line-color']).toBe(PALETTES[theme].bridgeShadow);
        expect(paint['line-translate-anchor']).toBe('viewport');
        const blur = createExpression(paint['line-blur'], 'blur');
        const translate = createExpression(paint['line-translate'], 'translate');
        if (blur.result !== 'success' || translate.result !== 'success') throw new Error('bad shadow expression');
        expect(blur.value.evaluate({ zoom: 17 }, line({}))).toBeGreaterThan(2);
        const [dx, dy] = translate.value.evaluate({ zoom: 17 }, line({})) as number[];
        expect(dy!).toBeGreaterThan(dx!);
        expect(dy!).toBeGreaterThan(0);
        // The bridge casing: wider than the ground road's at every zoom, in its own (lighter) colour.
        for (const cls of ['minor', 'major', 'highway']) {
          const bridge = byId(style, `bridge-${cls}-case`).paint as Record<string, unknown>;
          const road = byId(style, `road-${cls}-case`).paint as Record<string, unknown>;
          expect(bridge['line-color']).not.toBe(road['line-color']);
          const bw = createExpression(bridge['line-width'], 'w');
          const rw = createExpression(road['line-width'], 'w');
          if (bw.result !== 'success' || rw.result !== 'success') throw new Error('bad width');
          for (const z of [15, 16, 17, 18]) {
            expect(bw.value.evaluate({ zoom: z }, line({})) as number).toBeGreaterThan(rw.value.evaluate({ zoom: z }, line({})) as number);
          }
          // Stacked bridges: the higher OSM layer is drawn last.
          expect((byId(style, `bridge-${cls}`) as LineLayerSpecification).layout?.['line-sort-key']).toEqual(['coalesce', ['get', 'layer'], 1]);
        }
      }
    }
    // Without a basemap there are no roads to lift.
    expect(navStyle(false, 'day').layers.some((l) => l.id === BRIDGE_SHADOW_LAYER)).toBe(false);
  });

  it('flyover decks (the native export): raised slabs from the tiles\' deck layer, after the bridges, before the buildings', () => {
    const poly = (properties: Props) => ({ type: 3 as const, properties, geometry: [] });
    for (const theme of themes) {
      const style = navStyle(true, theme, undefined, NATIVE_STYLE_OPTIONS);
      const ids = style.layers.map((l) => l.id);
      const deck = byId(style, FLYOVER_DECK_LAYER);
      expect(deck.type).toBe('fill-extrusion');
      expect('source-layer' in deck && deck['source-layer']).toBe(FLYOVER_DECK_SOURCE_LAYER);
      // Zoom 14 and closer (flat at 14, standing at 15: the highway follow zoom), visible whenever the
      // 3D buildings are (the app switches both).
      expect(deck.minzoom).toBe(14);
      expect(deck.layout?.visibility ?? 'visible').toBe('visible');
      // After every road line (a slab covers its own bridge's ground lines and the ground route under it),
      // just before the buildings, before the first symbol and the route's raised level (FIRST_LABEL_LAYER).
      for (const id of ids.filter((i) => /^(road|tunnel|bridge)-(minor|major|highway|shadow)/.test(i))) {
        expect(ids.indexOf(FLYOVER_DECK_LAYER), id).toBeGreaterThan(ids.indexOf(id));
      }
      // The ground shadow, the pillars and the decks, just before the buildings.
      const b = ids.indexOf(BUILDING_3D_LAYER);
      expect(ids.slice(b - 3, b)).toEqual([FLYOVER_DECK_SHADOW_LAYER, FLYOVER_PILLAR_LAYER, FLYOVER_DECK_LAYER]);
      expect(ids.indexOf(FLYOVER_DECK_LAYER)).toBeLessThan(style.layers.findIndex((l) => l.type === 'symbol'));
      expect(ids.indexOf(FLYOVER_DECK_LAYER)).toBeLessThan(ids.indexOf(FIRST_LABEL_LAYER));
      const paint = deck.paint as Record<string, unknown>;
      const height = createExpression(paint['fill-extrusion-height'], 'height');
      const base = createExpression(paint['fill-extrusion-base'], 'base');
      const color = createExpression(paint['fill-extrusion-color'], 'color');
      if (height.result !== 'success' || base.result !== 'success' || color.result !== 'success') {
        throw new Error('bad deck expression');
      }
      // A level-1 elevated road (motorway, trunk, primary): its top well up (11 m) on a
      // 2.5 m slab at true scale (zoom 17); lesser roads' decks at 8.5 m.
      const one = poly({ class: 'trunk', level: 1 });
      expect(DECK_TOP_HIGH_M).toBe(11);
      expect(DECK_TOP_LOW_M).toBe(8.5);
      expect(DECK_THICKNESS_M).toBe(2.5);
      expect(height.value.evaluate({ zoom: 17 }, one)).toBeCloseTo(DECK_TOP_HIGH_M);
      expect(base.value.evaluate({ zoom: 17 }, one)).toBeCloseTo(DECK_TOP_HIGH_M - DECK_THICKNESS_M);
      expect(height.value.evaluate({ zoom: 17 }, poly({ class: 'secondary', level: 1 }))).toBeCloseTo(DECK_TOP_LOW_M);
      expect(height.value.evaluate({ zoom: 17 }, poly({ class: 'primary' }))).toBeCloseTo(DECK_TOP_HIGH_M);
      // Flat at zoom 14, a touch taller at 15 (where a highway is followed, a true 9 m is a few
      // pixels), its true height from 17 on.
      expect(height.value.evaluate({ zoom: 14 }, one)).toBe(0);
      expect(base.value.evaluate({ zoom: 14 }, one)).toBe(0);
      expect(height.value.evaluate({ zoom: 15 }, one)).toBeCloseTo(1.2 * DECK_TOP_HIGH_M);
      expect(height.value.evaluate({ zoom: 16 }, one)).toBeCloseTo(1.1 * DECK_TOP_HIGH_M);
      // Stacked decks: each OSM layer above the first 5 m higher (Delhi's Barapullah, trunk level 2: 16 m).
      const two = poly({ class: 'trunk', level: 2 });
      expect(height.value.evaluate({ zoom: 17 }, two)).toBeCloseTo(DECK_TOP_HIGH_M + DECK_M_PER_LEVEL);
      expect(base.value.evaluate({ zoom: 17 }, two)).toBeCloseTo(DECK_TOP_HIGH_M + DECK_M_PER_LEVEL - DECK_THICKNESS_M);
      // Ramps step down to the landing in hundredths of the full height (fine enough to read as a smooth
      // incline, not a coarse staircase), never below the ground.
      const low = poly({ class: 'trunk', level: 1, ramp: 1 });
      expect(height.value.evaluate({ zoom: 17 }, low)).toBeCloseTo(DECK_TOP_HIGH_M / DECK_RAMP_UNITS);
      expect(base.value.evaluate({ zoom: 17 }, low)).toBe(0);
      expect(height.value.evaluate({ zoom: 17 }, poly({ class: 'trunk', level: 2, ramp: DECK_RAMP_UNITS / 2 }))).toBeCloseTo((DECK_TOP_HIGH_M + DECK_M_PER_LEVEL) / 2);
      // By class, never the bridge casing's colour (its sides would melt into the bridge lines): lighter
      // than the ground by night, darker by day; the sides shaded.
      const P = PALETTES[theme];
      expect(P.deckHighway).not.toBe(P.bridgeHighwayCase);
      expect(P.deckMajor).not.toBe(P.bridgeMajorCase);
      const luma = (c: string) => {
        const n = parseInt(c.slice(1), 16);
        return 0.2126 * ((n >> 16) & 255) + 0.7152 * ((n >> 8) & 255) + 0.0722 * (n & 255);
      };
      for (const c of [P.deckHighway, P.deckMajor]) {
        if (theme === 'night') expect(luma(c)).toBeGreaterThan(luma(P.background) + 60);
        else expect(luma(c)).toBeLessThan(luma(P.background) - 40);
      }
      const rgb = (props: Props) => String(color.value.evaluate({ zoom: 16 }, poly(props)));
      expect(rgb({ class: 'trunk' })).toBe(rgb({ class: 'motorway' }));
      expect(rgb({ class: 'primary' })).toBe(rgb({ class: 'tertiary' }));
      expect(rgb({ class: 'trunk' })).not.toBe(rgb({ class: 'primary' }));
      expect(paint['fill-extrusion-vertical-gradient']).toBe(true);
      // Nearly solid: a route passing under it still shows through, dimmed.
      expect(paint['fill-extrusion-opacity']).toBe(DECK_OPACITY);
      expect(DECK_OPACITY).toBeGreaterThanOrEqual(0.75);
      expect(DECK_OPACITY).toBeLessThan(1);
      // Nothing animates when the map is idle: no transitions, no change with the zoom past 16.
      expect(JSON.stringify(deck)).not.toContain('transition');
      expect(height.value.evaluate({ zoom: 18 }, one)).toBeCloseTo(height.value.evaluate({ zoom: 17 }, one) as number);
      // The pillars stand from the ground to the deck's underside, from the tiles' own pillar layer.
      const pillar = byId(style, FLYOVER_PILLAR_LAYER);
      expect(pillar.type).toBe('fill-extrusion');
      expect('source-layer' in pillar && pillar['source-layer']).toBe(FLYOVER_PILLAR_SOURCE_LAYER);
      const pp = pillar.paint as Record<string, unknown>;
      expect(JSON.stringify(pp['fill-extrusion-height'])).toBe(JSON.stringify(paint['fill-extrusion-base']));
      expect(pp['fill-extrusion-base']).toBe(0);
      // The deck's shadow: one flat fill, shifted down the screen, see-through.
      const shadow = byId(style, FLYOVER_DECK_SHADOW_LAYER);
      expect(shadow.type).toBe('fill');
      expect('source-layer' in shadow && shadow['source-layer']).toBe(FLYOVER_DECK_SOURCE_LAYER);
      const sp = shadow.paint as Record<string, unknown>;
      expect(sp['fill-translate-anchor']).toBe('viewport');
      expect(sp['fill-opacity']).toBe(P.deckShadowOpacity);
      expect(JSON.stringify(shadow)).not.toContain('transition');
    }
    // Not in the web prototype's flat style, nor without a basemap.
    expect(navStyle(true, 'night').layers.some((l) => l.id === FLYOVER_DECK_LAYER)).toBe(false);
    expect(navStyle(false, 'night', undefined, NATIVE_STYLE_OPTIONS).layers.some((l) => l.id === FLYOVER_DECK_LAYER)).toBe(false);
  });

  it('keeps labels above the roads, with only minor places below the first label layer', () => {
    const layers = navStyle(true, 'day').layers;
    const ids = layers.map((l) => l.id);
    const first = ids.indexOf(FIRST_LABEL_LAYER);
    const firstSymbol = layers.findIndex((l) => l.type === 'symbol');
    expect(ids.indexOf('bridge-highway')).toBeLessThan(firstSymbol);
    // Below the route's insertion point: only the minor POI tiers.
    for (const l of layers.slice(firstSymbol, first)) {
      expect(l.id).toMatch(/^poi(-drive)?-z\d+$/);
      expect(l.minzoom).toBeGreaterThanOrEqual(MINOR_POI_TIER);
    }
    // Placement priority (top first): places, major POIs, shields, road names, minor POIs.
    expect(ids.indexOf('place-major')).toBeGreaterThan(ids.indexOf('poi-drive-z13'));
    expect(ids.indexOf('poi-z15')).toBeGreaterThan(ids.indexOf('road-shield'));
    expect(ids.indexOf('road-shield')).toBeGreaterThan(ids.indexOf('road-label-major'));
    expect(ids.indexOf('road-label-major')).toBeGreaterThan(first);
    expect(first).toBeGreaterThan(ids.indexOf('poi-z16'));
  });
});

describe('points of interest', () => {
  const style = navStyle(true, 'day');

  it('lists every OpenMapTiles value under one rule and every icon once', () => {
    const subs = POI_RULES.flatMap((r) => r.subclasses ?? []);
    const classes = POI_RULES.flatMap((r) => r.classes ?? []);
    expect(new Set(subs).size).toBe(subs.length);
    expect(new Set(classes).size).toBe(classes.length);
    const icons = POI_RULES.map((r) => r.icon);
    expect(new Set(icons).size).toBe(icons.length);
    for (const r of POI_RULES) expect(POI_CATEGORIES).toContain(r.category);
  });

  it('has a glyph file for every icon and colours for every category in every theme', () => {
    for (const r of POI_RULES) expect(glyphFiles, r.glyph).toContain(`./icons/${r.glyph}.svg`);
    for (const t of Object.values(POI_THEMES)) {
      for (const c of POI_CATEGORIES) expect(t.categories[c].badge).toMatch(/^#[0-9a-f]{6}$/);
    }
  });

  it('puts every rule in exactly one layer, most important tier on top', () => {
    const groups = poiLayerGroups();
    const seen = groups.flatMap((g) => g.rules.map((r) => r.icon));
    expect(seen.sort()).toEqual(POI_RULES.map((r) => r.icon).sort());
    const ids = style.layers.map((l) => l.id);
    // Most important (lowest-zoom) tier on top. The z13 tier is all driving-set landmarks (transit hubs).
    expect(ids.indexOf('poi-drive-z13')).toBeGreaterThan(ids.indexOf('poi-drive-z14'));
    expect(ids.indexOf('poi-drive-z14')).toBeGreaterThan(ids.indexOf('poi-z15'));
    expect(ids.indexOf('poi-z15')).toBeGreaterThan(ids.indexOf('poi-z16'));
    expect(ids.indexOf('poi-z16')).toBeGreaterThan(ids.indexOf('poi-z17'));
  });

  it('draws each kind of place in one layer with the right icon, from its zoom', () => {
    const cases: [Props, number, string, string][] = [
      [{ class: 'fuel', subclass: 'fuel', rank: 3 }, 14, 'poi-drive-z14', 'poi-fuel'],
      [{ class: 'fuel', subclass: 'charging_station' }, 16, 'poi-drive-z16', 'poi-charging'],
      // Supermarkets and malls are large destinations in the driving set; a greengrocer is not.
      [{ class: 'grocery', subclass: 'supermarket' }, 15, 'poi-drive-z15', 'poi-supermarket'],
      [{ class: 'grocery', subclass: 'greengrocer' }, 16, 'poi-z16', 'poi-grocery'],
      // Hospitals are a driving-set landmark; a clinic (drawn as a doctor) is not.
      [{ class: 'hospital', subclass: 'hospital' }, 14, 'poi-drive-z14', 'poi-hospital'],
      [{ class: 'hospital', subclass: 'clinic' }, 16, 'poi-z16', 'poi-doctor'],
      // Transit hubs lead the driving set from the lowest zoom tier.
      [{ class: 'railway', subclass: 'station' }, 13, 'poi-drive-z13', 'poi-rail'],
      [{ class: 'railway', subclass: 'subway' }, 13, 'poi-drive-z13', 'poi-metro'],
      [{ class: 'library', subclass: 'books' }, 16, 'poi-z16', 'poi-books'],
      [{ class: 'place_of_worship', subclass: 'hindu' }, 15, 'poi-drive-z15', 'poi-worship'],
      [{ class: 'parking', subclass: 'parking' }, 16, 'poi-drive-z16', 'poi-parking'],
      // Bicycle parking stays out of the driving set (no use to a driver).
      [{ class: 'bicycle_parking', subclass: 'bicycle_parking' }, 17, 'poi-z17', 'poi-bicycle-parking'],
    ];
    for (const [props, zoom, layer, icon] of cases) {
      expect(poiHits(style, props, zoom), JSON.stringify(props)).toEqual([{ id: layer, icon }]);
      expect(poiHits(style, props, zoom - 1), `${JSON.stringify(props)} below its zoom`).toEqual([]);
      expect(poiImageId(poiRuleFor(props)!.icon)).toBe(icon);
    }
  });

  it('leaves street furniture, offices and gardens out', () => {
    for (const props of [
      { class: 'gate', subclass: 'gate' },
      { class: 'bollard', subclass: 'bollard' },
      { class: 'waste_basket', subclass: 'waste_basket' },
      { class: 'garden', subclass: 'garden' },
      { class: 'office', subclass: 'company' },
      { class: 'information', subclass: 'guidepost' },
      { class: 'post', subclass: 'parcel_locker' },
    ]) {
      expect(poiHits(style, props, 18), JSON.stringify(props)).toEqual([]);
      expect(poiRuleFor(props)).toBeUndefined();
    }
  });

  it('keeps the curated landmark driving set while navigating and hides the rest', () => {
    const groups = poiLayerGroups();
    expect(NAV_HIDDEN_LAYERS).toEqual(groups.filter((g) => !g.drive).map((g) => g.id));
    const kept = groups.filter((g) => g.drive).flatMap((g) => g.rules);
    // Exactly the curated set, no more, no less; each icon belongs to one rule, so they line up.
    expect(kept.map((r) => r.icon).sort()).toEqual([...DRIVE_ICONS].sort());
    expect(POI_RULES.filter(isDriveRule).length).toBe(kept.length);
    // The driver's own stops are still in the set.
    for (const icon of ['fuel', 'charging', 'parking']) expect(kept.map((r) => r.icon)).toContain(icon);
    // The driving set spans tiers z13–z16, so it thins out with distance (transit hubs from z13).
    expect([...new Set(kept.map((r) => r.minzoom))].sort((a, b) => a - b)).toEqual([13, 14, 15, 16]);
  });

  it('switches navigation mode with layer visibility only, and back', () => {
    const style = navStyle(true, 'night');
    const layout = new Map<string, string | undefined>(style.layers.map((l) => [l.id, undefined]));
    const writes: string[] = [];
    const map = {
      getLayer: (id: string) => (layout.has(id) ? ({ id } as never) : undefined),
      getLayoutProperty: (id: string) => layout.get(id),
      setLayoutProperty: (id: string, _prop: string, value: string) => {
        writes.push(id);
        layout.set(id, value);
        return map as never;
      },
    };
    setNavigationPois(map as never, true);
    expect([...writes].sort()).toEqual([...NAV_HIDDEN_LAYERS].sort());
    for (const g of poiLayerGroups()) expect(layout.get(g.id), g.id).toBe(g.drive ? undefined : 'none');
    // Already hidden (e.g. turned on again after a style load): nothing to write.
    writes.length = 0;
    setNavigationPois(map as never, true);
    expect(writes).toEqual([]);
    setNavigationPois(map as never, false);
    for (const id of NAV_HIDDEN_LAYERS) expect(layout.get(id)).toBe('visible');
    // A style without the layers (no basemap) is left alone.
    expect(() => setNavigationPois({ ...map, getLayer: () => undefined } as never, true)).not.toThrow();
  });

  it('the Android styles list the same navigation set', () => {
    const exported = Object.entries(androidStyles).filter(([name]) => !name.includes('nobasemap'));
    expect(exported.length).toBeGreaterThan(0);
    for (const [name, s] of exported) {
      expect((s.metadata as Record<string, unknown>)['orbit:navigation-hidden-layers'], name).toEqual(NAV_HIDDEN_LAYERS);
    }
  });

  it('colours labels by category in each theme', () => {
    for (const theme of themes) {
      const layer = byId(navStyle(true, theme), 'poi-z15');
      const expr = createExpression(layer.paint!['text-color' as keyof typeof layer.paint], 'poi-z15.paint.text-color');
      if (expr.result !== 'success') throw new Error('bad text-color');
      const colour = expr.value.evaluate({ zoom: 15 }, point({ class: 'lodging', subclass: 'hotel' }));
      expect(colour).toBe(POI_THEMES[theme].categories.lodging.label);
    }
  });
});

describe('peaks and house numbers', () => {
  it('draws peaks with their height and house numbers close up', () => {
    for (const theme of themes) {
      const peak = byId(navStyle(true, theme), PEAK_LAYER);
      expect('source-layer' in peak && peak['source-layer']).toBe('mountain_peak');
      expect(JSON.stringify(peak.layout!['text-field' as keyof typeof peak.layout])).toContain('" m"');
      const houses = byId(navStyle(true, theme), 'housenumber');
      expect('source-layer' in houses && houses['source-layer']).toBe('housenumber');
      expect(houses.minzoom).toBe(17);
    }
  });

  it('can show a peak height in feet', () => {
    expect(JSON.stringify(peakText('ft'))).toContain('" ft"');
    expect(JSON.stringify(peakText('m'))).not.toContain('ft');
  });
});

describe('exported assets', () => {
  const spriteDirs = ['../../public/sprites', '../../../android/app/src/main/assets/sprites'];

  it('sprite sheets (web and Android) hold every image the style uses, at 1x and 2x', () => {
    const needed = [...POI_RULES.map((r) => poiImageId(r.icon)), ...Object.values(SHIELD_IMAGES)];
    for (const dir of spriteDirs) {
      for (const theme of themes) {
        for (const [suffix, ratio] of [['', 1], ['@2x', 2]] as const) {
          const file = `${dir}/orbit-${theme}${suffix}.json`;
          const index = spriteIndexes[file];
          expect(index, file).toBeDefined();
          expect(Object.keys(index!).sort(), file).toEqual([...needed].sort());
          for (const img of Object.values(index!)) expect(img.pixelRatio).toBe(ratio);
          expect(spritePngs).toContain(file.replace(/\.json$/, '.png'));
        }
      }
    }
  });

  it('Android styles are the current export of this style (run scripts/export-style.mjs)', () => {
    for (const theme of themes) {
      for (const withBasemap of [true, false]) {
        const name = `orbit-${theme}${withBasemap ? '' : '-nobasemap'}.json`;
        const asset = androidStyles[`../../../android/app/src/main/assets/styles/${name}`];
        expect(asset, name).toBeDefined();
        const exported = JSON.parse(JSON.stringify(asset));
        const fresh = JSON.parse(JSON.stringify(navStyle(withBasemap, theme, undefined, NATIVE_STYLE_OPTIONS)));
        // The runtime values the exporter replaces with placeholders.
        delete fresh.glyphs;
        delete exported.glyphs;
        delete exported.metadata;
        if (fresh.sprite) fresh.sprite = `asset://sprites/orbit-${theme}`;
        if (fresh.sources.omt) fresh.sources.omt.url = exported.sources.omt.url;
        expect(exported, name).toEqual(fresh);
      }
    }
  });
});
