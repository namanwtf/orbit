/**
 * Road features along the route, from Orbit's OSM features index
 * (infra/scripts/build-search-index.sh): speed cameras, toll booths, services,
 * motorway exits, plus car parks near the destination. Powers the camera
 * alert, the highway panel and parking suggestions.
 */
import { currentRegion, dataUrl } from '../regions';
import { haversine, type LngLat } from './geo';
import type { NavRoute } from './route';

export type FeatureKind = 'camera' | 'toll' | 'services' | 'rest_area' | 'exit' | 'parking' | 'fuel' | 'charging';

export interface RouteFeature {
  kind: FeatureKind;
  /** Distance along the route (m). */
  at: number;
  label: string;
  extra: string;
  position: LngLat;
}

export interface ParkingOption {
  label: string;
  extra: string;
  /** Straight-line distance from the destination (m). */
  distanceM: number;
  position: LngLat;
}

export interface RouteFeatures {
  ahead: RouteFeature[];
  parking: ParkingOption[];
}

type Row = [FeatureKind, number, number, string, string];

/** How far from the route line a feature may be and still count as "on" it. */
const MATCH_M: Partial<Record<FeatureKind, number>> = {
  camera: 30,
  toll: 45,
  exit: 25,
  services: 150,
  rest_area: 150,
};
const PARKING_RADIUS_M = 800;

const cache = new Map<string, Promise<Row[]>>();

function load(): Promise<Row[]> {
  const path = currentRegion().features;
  if (!path) return Promise.resolve([]);
  const url = dataUrl(path);
  const hit = cache.get(url);
  if (hit) return hit;
  const loading = fetch(url)
    .then((r) => {
      if (!r.ok) throw new Error(`features index: HTTP ${r.status}`);
      return r.json() as Promise<{ items: Row[] }>;
    })
    .then((d) => d.items)
    .catch((err) => {
      cache.delete(url);
      throw err;
    });
  cache.set(url, loading);
  return loading;
}

/** Nearest point on the route to p: distance from the line and distance along it. */
export function projectOnRoute(route: NavRoute, p: LngLat): { offset: number; at: number } {
  const kx = 111_320 * Math.cos((p[1] * Math.PI) / 180);
  const ky = 110_540;
  let best = { offset: Infinity, at: 0 };
  for (let i = 0; i < route.line.length - 1; i++) {
    const a = route.line[i]!;
    const b = route.line[i + 1]!;
    const ax = (a[0] - p[0]) * kx;
    const ay = (a[1] - p[1]) * ky;
    const bx = (b[0] - p[0]) * kx;
    const by = (b[1] - p[1]) * ky;
    const dx = bx - ax;
    const dy = by - ay;
    const len2 = dx * dx + dy * dy;
    const t = len2 > 0 ? Math.min(1, Math.max(0, -(ax * dx + ay * dy) / len2)) : 0;
    const off = Math.hypot(ax + t * dx, ay + t * dy);
    if (off < best.offset) {
      const segLen = route.cum[i + 1]! - route.cum[i]!;
      best = { offset: off, at: route.cum[i]! + t * segLen };
    }
  }
  return best;
}

export function matchFeatures(route: NavRoute, rows: Row[]): RouteFeatures {
  let minX = Infinity;
  let minY = Infinity;
  let maxX = -Infinity;
  let maxY = -Infinity;
  for (const [x, y] of route.line) {
    minX = Math.min(minX, x);
    minY = Math.min(minY, y);
    maxX = Math.max(maxX, x);
    maxY = Math.max(maxY, y);
  }
  const pad = 0.003; // ~300 m
  const dest = route.line[route.line.length - 1]!;
  const ahead: RouteFeature[] = [];
  const parking: ParkingOption[] = [];
  for (const [kind, lon, lat, label, extra] of rows) {
    const position: LngLat = [lon, lat];
    if (kind === 'parking') {
      const d = haversine(dest, position);
      if (d <= PARKING_RADIUS_M) parking.push({ label, extra, distanceM: d, position });
      continue;
    }
    const max = MATCH_M[kind];
    if (!max || lon < minX - pad || lon > maxX + pad || lat < minY - pad || lat > maxY + pad) continue;
    const { offset, at } = projectOnRoute(route, position);
    if (offset <= max && at > 5 && at < route.length - 5) ahead.push({ kind, at, label, extra, position });
  }
  ahead.sort((a, b) => a.at - b.at);
  // Two nodes for one toll plaza / camera pair within 60 m: keep one.
  const deduped = ahead.filter((f, i) => !ahead.slice(0, i).some((g) => g.kind === f.kind && Math.abs(g.at - f.at) < 60));
  parking.sort((a, b) => a.distanceM - b.distanceM);
  return { ahead: deduped, parking: parking.slice(0, 5) };
}

export async function loadRouteFeatures(route: NavRoute): Promise<RouteFeatures> {
  return matchFeatures(route, await load());
}

/** Next feature of the given kinds within `range` metres ahead of `travelled`. */
export function nextFeature(f: RouteFeatures | null, travelled: number, kinds: FeatureKind[], range: number): RouteFeature | undefined {
  return f?.ahead.find((x) => x.at > travelled && x.at - travelled <= range && kinds.includes(x.kind));
}

export interface CameraSign {
  value: number;
  unit: 'km/h' | 'mph';
}

/**
 * A speed camera's own limit as its sign reads. The index writes "maxspeed=50" or
 * "maxspeed=30;unit=mph"; indexes built before that carry the raw OSM value
 * ("maxspeed=30 mph", "maxspeed=30mph", "maxspeed=RU:urban", "maxspeed=none"). A value
 * that is not a number of km/h or mph is no limit.
 */
export function cameraSign(extra: string): CameraSign | undefined {
  let sign: CameraSign | undefined;
  let seen = false;
  let mph = false;
  for (const field of extra.split(';')) {
    const eq = field.indexOf('=');
    if (eq <= 0) continue;
    const key = field.slice(0, eq).trim();
    const v = field.slice(eq + 1).trim();
    if (key === 'unit' && v.toLowerCase() === 'mph') mph = true;
    if (key !== 'maxspeed' || seen) continue;
    seen = true;
    const m = /^(\d{1,3})\s*(mph|km\/h|kmh|kph)?$/i.exec(v);
    if (!m) return undefined;
    const value = Number(m[1]);
    if (value < 1 || value > 299) return undefined;
    sign = { value, unit: m[2]?.toLowerCase() === 'mph' ? 'mph' : 'km/h' };
  }
  if (sign && mph) sign.unit = 'mph';
  return sign;
}

/** The camera's limit in km/h (an mph sign converted), what the speed is compared with. */
export function cameraLimit(f: RouteFeature): number | undefined {
  const s = cameraSign(f.extra);
  if (!s) return undefined;
  return s.unit === 'mph' ? Math.round(s.value * 1.609344) : s.value;
}

/** The chip's text for the camera's sign: "30 mph", "50 km/h". */
export function cameraSignText(f: RouteFeature): string | undefined {
  const s = cameraSign(f.extra);
  return s ? `${s.value} ${s.unit}` : undefined;
}
