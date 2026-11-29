/** Small geodesy helpers. Distances in metres, bearings in degrees clockwise from north. */

export type LngLat = [lng: number, lat: number];

const R = 6_371_008.8;
const toRad = (d: number) => (d * Math.PI) / 180;
const toDeg = (r: number) => (r * 180) / Math.PI;

export function haversine(a: LngLat, b: LngLat): number {
  const dLat = toRad(b[1] - a[1]);
  const dLng = toRad(b[0] - a[0]);
  const s =
    Math.sin(dLat / 2) ** 2 + Math.cos(toRad(a[1])) * Math.cos(toRad(b[1])) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.asin(Math.min(1, Math.sqrt(s)));
}

export function bearing(a: LngLat, b: LngLat): number {
  const φ1 = toRad(a[1]);
  const φ2 = toRad(b[1]);
  const Δλ = toRad(b[0] - a[0]);
  const y = Math.sin(Δλ) * Math.cos(φ2);
  const x = Math.cos(φ1) * Math.sin(φ2) - Math.sin(φ1) * Math.cos(φ2) * Math.cos(Δλ);
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

/** Signed smallest difference b − a in (−180, 180]. */
export function angleDelta(a: number, b: number): number {
  let d = (b - a) % 360;
  if (d > 180) d -= 360;
  if (d <= -180) d += 360;
  return d;
}

/** Decode a Google/OSRM encoded polyline (precision 6 for Valhalla). */
export function decodePolyline(str: string, precision = 6): LngLat[] {
  const factor = 10 ** precision;
  const out: LngLat[] = [];
  let index = 0;
  let lat = 0;
  let lng = 0;
  while (index < str.length) {
    for (const which of [0, 1] as const) {
      let result = 0;
      let shift = 0;
      let byte: number;
      do {
        byte = str.charCodeAt(index++) - 63;
        result |= (byte & 0x1f) << shift;
        shift += 5;
      } while (byte >= 0x20);
      const delta = result & 1 ? ~(result >> 1) : result >> 1;
      if (which === 0) lat += delta;
      else lng += delta;
    }
    out.push([lng / factor, lat / factor]);
  }
  return out;
}

/** Cumulative distance at each vertex of a line (first entry is 0). */
export function cumulativeDistances(line: LngLat[]): Float64Array {
  const cum = new Float64Array(line.length);
  for (let i = 1; i < line.length; i++) cum[i] = cum[i - 1]! + haversine(line[i - 1]!, line[i]!);
  return cum;
}

/** Index i such that cum[i] <= d < cum[i+1] (binary search). */
export function segmentIndexAt(cum: Float64Array, d: number): number {
  let lo = 0;
  let hi = cum.length - 1;
  if (d <= 0) return 0;
  if (d >= cum[hi]!) return Math.max(0, hi - 1);
  while (hi - lo > 1) {
    const mid = (lo + hi) >> 1;
    if (cum[mid]! <= d) lo = mid;
    else hi = mid;
  }
  return lo;
}

/** Point and segment bearing at distance d along the line. */
export function pointAlong(line: LngLat[], cum: Float64Array, d: number): { point: LngLat; bearing: number; index: number } {
  const i = segmentIndexAt(cum, d);
  const a = line[i]!;
  const b = line[Math.min(i + 1, line.length - 1)]!;
  const segLen = cum[Math.min(i + 1, cum.length - 1)]! - cum[i]!;
  const t = segLen > 0 ? Math.min(1, Math.max(0, (d - cum[i]!) / segLen)) : 0;
  return { point: [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t], bearing: bearing(a, b), index: i };
}

/** Sub-line between distances d0 and d1 (inclusive, with interpolated ends). */
export function sliceLine(line: LngLat[], cum: Float64Array, d0: number, d1: number): LngLat[] {
  const start = pointAlong(line, cum, d0);
  const end = pointAlong(line, cum, d1);
  const out: LngLat[] = [start.point];
  for (let i = start.index + 1; i <= end.index; i++) out.push(line[i]!);
  out.push(end.point);
  return out;
}
