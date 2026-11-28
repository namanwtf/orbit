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

export const PRESETS = presets as Preset[];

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

export async function fetchValhallaRoute(preset: Preset, signal?: AbortSignal): Promise<NavRoute> {
  const locations = [preset.from, preset.to].map(({ lat, lon }) => ({ lat, lon }));
  const timeout = AbortSignal.timeout(config.valhallaTimeoutMs);
  const s = signal ? AbortSignal.any([signal, timeout]) : timeout;
  const osrm = await post<OsrmRouteResponse>('route', { ...templates.route, locations }, s);
  const geometry = osrm.routes[0]?.geometry;
  if (!geometry) throw new Error('Valhalla returned no route');
  const attrs = await post<TraceAttributesResponse>(
    'trace_attributes',
    { ...templates.trace_attributes, encoded_polyline: geometry },
    s,
  );
  return buildRoute(
    {
      id: preset.id,
      label: preset.label,
      destinationName: preset.to.name,
      source: 'valhalla',
      sourceNote: 'Live route from Valhalla',
    },
    osrm,
    attrs,
  );
}

export async function loadSampleRoute(preset: Preset): Promise<NavRoute> {
  const loader = samples[`../sample/${preset.id}.json`];
  if (!loader) {
    throw new Error('Valhalla is not reachable, and only the demo trips have bundled routes. Start the stack (infra/README.md).');
  }
  const sample = await loader();
  const p = PRESETS.find((x) => x.id === sample.presetId) ?? preset;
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

/** Live Valhalla route, or the bundled sample if Valhalla can't be reached. */
export async function getRoute(preset: Preset, signal?: AbortSignal): Promise<NavRoute> {
  if (!config.forceSample) {
    try {
      return await fetchValhallaRoute(preset, signal);
    } catch (err) {
      if (signal?.aborted) throw err;
      console.warn('[orbit] Valhalla unavailable, using bundled sample route:', err);
    }
  }
  return loadSampleRoute(preset);
}
