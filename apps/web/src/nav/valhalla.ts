/**
 * Valhalla client. Requests a route in OSRM format (lanes + banner
 * instructions, the same shape Ferrostar consumes on mobile) and per-edge
 * attributes, then builds a NavRoute. Falls back to a bundled sample.
 */
import { config } from '../config';
import presets from './presets.json';
import templates from './valhallaRequests.json';
import {
  buildRoute,
  type NavRoute,
  type OsrmRouteResponse,
  type TraceAttributesResponse,
} from './route';

export interface Place {
  name: string;
  lon: number;
  lat: number;
}
export interface Preset {
  id: string;
  label: string;
  via: string;
  from: Place;
  to: Place;
}

const PRESETS_BY_REGION = presets as Record<string, Preset[]>;
const ALL_PRESETS = Object.values(PRESETS_BY_REGION).flat();

/** Demo trips for a region (empty for regions without curated trips). */
export function presetsFor(regionId: string): Preset[] {
  return PRESETS_BY_REGION[regionId] ?? [];
}

interface SampleFile {
  presetId: string;
  source: string;
  fetchedAt: string;
  route: OsrmRouteResponse;
  attributes: TraceAttributesResponse;
}

// Lazy chunks: samples are only downloaded when Valhalla is unreachable.
const samples = import.meta.glob<SampleFile>('../sample/*.json', { import: 'default' });

async function post<T>(endpoint: string, body: unknown, signal?: AbortSignal): Promise<T> {
  const res = await fetch(`${config.valhallaUrl}/${endpoint}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body),
    signal,
  });
  if (!res.ok) throw new Error(`Valhalla ${endpoint}: HTTP ${res.status}`);
  return (await res.json()) as T;
}

/** Up to three routes (Valhalla's best plus alternates), each with edge attributes. */
export async function fetchValhallaRoutes(preset: Preset, signal?: AbortSignal): Promise<NavRoute[]> {
  const locations = [preset.from, preset.to].map(({ lat, lon }) => ({ lat, lon }));
  const timeout = AbortSignal.timeout(config.valhallaTimeoutMs);
  const s = signal ? AbortSignal.any([signal, timeout]) : timeout;
  const osrm = await post<OsrmRouteResponse>('route', { ...templates.route, alternates: 2, locations }, s);
  if (!osrm.routes.length) throw new Error('Valhalla returned no route');
  return Promise.all(
    osrm.routes.map(async (r, i) => {
      const attrs = await post<TraceAttributesResponse>(
        'trace_attributes',
        { ...templates.trace_attributes, encoded_polyline: r.geometry },
        s,
      );
      return buildRoute(
        {
          id: i === 0 ? preset.id : `${preset.id}#${i}`,
          label: preset.label,
          destinationName: preset.to.name,
          source: 'valhalla',
          sourceNote: 'Live route from Valhalla',
        },
        { routes: [r] },
        attrs,
      );
    }),
  );
}

export async function fetchValhallaRoute(preset: Preset, signal?: AbortSignal): Promise<NavRoute> {
  return (await fetchValhallaRoutes(preset, signal))[0]!;
}

export async function loadSampleRoute(preset: Preset): Promise<NavRoute> {
  const loader = samples[`../sample/${preset.id}.json`];
  if (!loader) {
    throw new Error('Valhalla is not reachable, and only the demo trips have bundled routes. Start the stack (infra/README.md).');
  }
  const sample = await loader();
  const p = ALL_PRESETS.find((x) => x.id === sample.presetId) ?? preset;
  return buildRoute(
    {
      id: p.id,
      label: p.label,
      destinationName: p.to.name,
      source: 'sample',
      sourceNote: `Valhalla not reachable — bundled sample (${sample.source}, ${sample.fetchedAt.slice(0, 10)})`,
    },
    sample.route,
    sample.attributes,
  );
}

/** Live Valhalla routes (best + alternates), or the bundled sample if Valhalla can't be reached. */
export async function getRoutes(preset: Preset, signal?: AbortSignal): Promise<NavRoute[]> {
  if (!config.forceSample) {
    try {
      return await fetchValhallaRoutes(preset, signal);
    } catch (err) {
      if (signal?.aborted) throw err;
      console.warn('[orbit] Valhalla unavailable, using bundled sample route:', err);
    }
  }
  return [await loadSampleRoute(preset)];
}

export interface RouteTag {
  label: string;
  kind: 'recommended' | 'fastest' | 'shortest' | 'lights' | 'tolls';
}

/** Comparison tags for the route-options cards (Fastest, Shortest, Fewest lights, No tolls). */
export function routeTags(routes: NavRoute[]): RouteTag[][] {
  const tags: RouteTag[][] = routes.map(() => []);
  if (routes.length < 2) return tags;
  // Valhalla's first route is its own best (cost-optimal) pick.
  tags[0]!.push({ label: 'Recommended', kind: 'recommended' });
  const best = (f: (r: NavRoute) => number) => {
    const vals = routes.map(f);
    const min = Math.min(...vals);
    const idx = vals.indexOf(min);
    return vals.filter((v) => v === min).length === 1 ? idx : -1;
  };
  const fastest = best((r) => r.duration);
  if (fastest >= 0) tags[fastest]!.push({ label: 'Fastest', kind: 'fastest' });
  const shortest = best((r) => r.length);
  if (shortest >= 0) tags[shortest]!.push({ label: 'Shortest', kind: 'shortest' });
  const lights = best((r) => r.signals.length);
  if (lights >= 0) tags[lights]!.push({ label: 'Fewest lights', kind: 'lights' });
  const tolled = routes.map(routeHasToll);
  if (tolled.some(Boolean)) tolled.forEach((t, i) => !t && tags[i]!.push({ label: 'No tolls', kind: 'tolls' }));
  return tags;
}

export function routeHasToll(r: NavRoute): boolean {
  return r.segments.some((s) => s.toll);
}
