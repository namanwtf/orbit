import { describe, expect, it } from 'vitest';
import cp from '../sample/cp-noida18.json';
import najafgarh from '../sample/najafgarh-cyberhub.json';
import { routeGradient } from '../map/navController';
import { decodePolyline, haversine } from './geo';
import { formatDistance, progressAt } from './progress';
import { buildRoute, type OsrmRouteResponse, type TraceAttributesResponse } from './route';
import { DriveSimulator } from './simulator';

function load(sample: { route: unknown; attributes: unknown; presetId: string }) {
  return buildRoute(
    { id: sample.presetId, label: sample.presetId, destinationName: 'x', source: 'sample', sourceNote: '' },
    sample.route as OsrmRouteResponse,
    sample.attributes as TraceAttributesResponse,
  );
}

describe('geo', () => {
  it('decodes polyline6', () => {
    // Google's documented example: (38.5,-120.2), (40.7,-120.95), (43.252,-126.453) at precision 5.
    const pts = decodePolyline('_p~iF~ps|U_ulLnnqC_mqNvxq`@', 5);
    expect(pts[0]![0]).toBeCloseTo(-120.2, 5);
    expect(pts[0]![1]).toBeCloseTo(38.5, 5);
    expect(pts[2]![1]).toBeCloseTo(43.252, 5);
  });
  it('haversine is about right', () => {
    // Connaught Place → India Gate ≈ 2.4 km
    expect(haversine([77.2197, 28.6315], [77.2295, 28.6129])).toBeGreaterThan(2200);
    expect(haversine([77.2197, 28.6315], [77.2295, 28.6129])).toBeLessThan(2500);
  });
});

describe('route model (bundled Valhalla samples)', () => {
  const route = load(cp);

  it('parses geometry, steps and segments onto one distance axis', () => {
    expect(route.length).toBeGreaterThan(15_000);
    expect(route.length).toBeLessThan(20_000);
    expect(route.steps[0]!.type).toBe('depart');
    expect(route.steps.at(-1)!.type).toBe('arrive');
    expect(route.steps.at(-1)!.at).toBeCloseTo(route.length, -1);
    expect(route.segments[0]!.start).toBe(0);
    expect(route.segments.at(-1)!.end).toBeCloseTo(route.length, 3);
    for (let i = 1; i < route.steps.length; i++) expect(route.steps[i]!.at).toBeGreaterThanOrEqual(route.steps[i - 1]!.at);
  });

  it('goes over the DND Flyway with left-hand driving', () => {
    expect(route.segments.some((s) => s.name === 'DND Flyway')).toBe(true);
    expect(route.steps.every((s) => s.drivingSide === 'left')).toBe(true);
  });

  it('has speed limits from OSM on part of the route', () => {
    expect(route.segments.some((s) => s.speedLimit !== undefined)).toBe(true);
  });

  it('exposes lanes where OSM has turn:lanes (UER-II)', () => {
    const r = load(najafgarh);
    expect(r.lanePoints.length).toBeGreaterThan(0);
    const lp = r.lanePoints[0]!;
    expect(lp.lanes.some((l) => l.valid)).toBe(true);
    const p = progressAt(r, lp.at - 300);
    expect(p.lanes).toBeDefined();
    expect(p.distanceToLanes).toBeCloseTo(300, 0);
  });
});

describe('progress', () => {
  const route = load(cp);
  it('reports next maneuver, remaining distance and time', () => {
    const p = progressAt(route, 0);
    expect(p.next).toBeDefined();
    expect(p.remaining).toBeCloseTo(route.length, 3);
    expect(p.remainingTime).toBeCloseTo(route.duration, 0);
    const mid = progressAt(route, route.length / 2);
    expect(mid.remainingTime).toBeLessThan(route.duration);
    expect(mid.remainingTime).toBeGreaterThan(0);
    expect(progressAt(route, route.length).arrived).toBe(true);
  });
  it('formats distances like a driver reads them', () => {
    expect(formatDistance(347)).toEqual({ value: '350', unit: 'm' });
    expect(formatDistance(1234)).toEqual({ value: '1.2', unit: 'km' });
    expect(formatDistance(16_400)).toEqual({ value: '16', unit: 'km' });
  });
});

describe('simulator', () => {
  it('drives the whole route, stops at red lights, never exceeds limits', () => {
    const route = load(cp);
    const sim = new DriveSimulator(route);
    let stops = 0;
    let wasParked = false;
    let maxOver = 0;
    for (let i = 0; i < 20_000 && !sim.state.done; i++) {
      const s = sim.step(0.5);
      const parked = sim.parkedFor() > 0;
      if (parked && !wasParked) stops++;
      wasParked = parked;
      const seg = route.segments.find((x) => x.start <= s.d && s.d < x.end);
      if (seg?.speedLimit) maxOver = Math.max(maxOver, s.v * 3.6 - seg.speedLimit);
    }
    expect(sim.state.done).toBe(true);
    expect(stops).toBeGreaterThan(1);
    expect(maxOver).toBeLessThan(15); // braking from a faster segment takes a few metres
    // Simulated time in a plausible range vs Valhalla's estimate.
    expect(sim.state.t).toBeGreaterThan(route.duration * 0.8);
    expect(sim.state.t).toBeLessThan(route.duration * 3);
  });
});

describe('route gradient', () => {
  it('builds a valid ascending step expression', () => {
    const route = load(cp);
    for (const d of [0, 1234, route.length / 2, route.length]) {
      const expr = routeGradient(route, d) as unknown[];
      expect(expr[0]).toBe('step');
      const stops = expr.slice(3).filter((_, i) => i % 2 === 0) as number[];
      for (let i = 1; i < stops.length; i++) expect(stops[i]!).toBeGreaterThan(stops[i - 1]!);
      for (const s of stops) expect(s > 0 && s < 1).toBe(true);
    }
  });
});

describe('sun', () => {
  it('gives sunrise/sunset in Delhi close to published times', async () => {
    const { sunTimes, isNight } = await import('../theme/sun');
    // 21 June 2026, New Delhi: sunrise ≈ 05:24 IST, sunset ≈ 19:22 IST (UTC+5:30).
    const t = sunTimes(new Date(Date.UTC(2026, 5, 21, 6)), 28.61, 77.21)!;
    const ist = (ms: number) => new Date(ms + 5.5 * 3_600_000).toISOString().slice(11, 16);
    const mins = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3));
    expect(Math.abs(mins(ist(t.sunrise)) - mins('05:24'))).toBeLessThan(6);
    expect(Math.abs(mins(ist(t.sunset)) - mins('19:22'))).toBeLessThan(6);
    expect(isNight(new Date(Date.UTC(2026, 5, 21, 18)), 28.61, 77.21)).toBe(true); // 23:30 IST
    expect(isNight(new Date(Date.UTC(2026, 5, 21, 6)), 28.61, 77.21)).toBe(false); // 11:30 IST
  });

  it('uses the local solar day at far-east and polar latitudes', async () => {
    const { isNight } = await import('../theme/sun');
    // Tokyo (UTC+9), 21 June 2026: sunrise ≈ 04:26 JST = 19:26 UTC the day before.
    expect(isNight(new Date(Date.UTC(2026, 5, 20, 23)), 35.68, 139.69)).toBe(false); // 08:00 JST
    expect(isNight(new Date(Date.UTC(2026, 5, 20, 18)), 35.68, 139.69)).toBe(true); // 03:00 JST
    // Honolulu (UTC−10): 20:00 local on 21 June = 06:00 UTC on 22 June.
    expect(isNight(new Date(Date.UTC(2026, 5, 22, 6)), 21.31, -157.86)).toBe(true);
    // Tromsø polar night in December, midnight sun in June.
    expect(isNight(new Date(Date.UTC(2026, 11, 21, 11)), 69.65, 18.96)).toBe(true);
    expect(isNight(new Date(Date.UTC(2026, 5, 21, 23)), 69.65, 18.96)).toBe(false);
  });
});

describe('place search scoring', () => {
  it('ranks whole-name prefix over word prefix over substring', async () => {
    const { normalize, scoreEntry } = await import('../search/placeIndex');
    const e = (n: string) => ({ norm: normalize(n), words: normalize(n).split(' ') });
    const q = normalize('noida sec');
    expect(scoreEntry(e('Noida Sector 18'), q, q.split(' '))).toBe(3);
    expect(scoreEntry(e('Sector 18, Noida'), q, q.split(' '))).toBe(2);
    expect(scoreEntry(e('Big Noida Secret'), 'noida sec', ['noida', 'sec'])).toBe(2);
    expect(scoreEntry(e('Rajiv Chowk'), q, q.split(' '))).toBe(0);
    expect(normalize('  Hauz-Khás  Village ')).toBe('hauz khas village');
  });
});

describe('route options and road features', () => {
  it('tags fastest/shortest/fewest-lights/no-tolls uniquely', async () => {
    const { routeTags } = await import('./valhalla');
    const base = load(cp);
    const a = { ...base, id: 'a', duration: 1000, length: 17000, signals: [1, 2, 3] };
    const b = { ...base, id: 'b', duration: 900, length: 18000, signals: [1] };
    const c = { ...base, id: 'c', duration: 1100, length: 16000, signals: [1, 2], segments: base.segments.map((s) => ({ ...s, toll: true })) };
    const tags = routeTags([a, b, c]).map((t) => t.map((x) => x.kind));
    expect(tags[0]).toEqual(['recommended', 'tolls']);
    expect(tags[1]).toEqual(expect.arrayContaining(['fastest', 'lights', 'tolls']));
    expect(tags[2]).toEqual(['shortest']);
  });
  it('matches features near the route and parking near the destination', async () => {
    const { matchFeatures, nextFeature } = await import('./roadFeatures');
    const route = load(cp);
    const mid = route.line[Math.floor(route.line.length / 2)]!;
    const end = route.line[route.line.length - 1]!;
    const f = matchFeatures(route, [
      ['camera', mid[0], mid[1], '', 'maxspeed=70'],
      ['toll', mid[0] + 0.01, mid[1] + 0.01, 'Far away', ''],
      ['parking', end[0] + 0.002, end[1], 'Sector 18 parking', 'fee'],
    ]);
    expect(f.ahead.map((x) => x.kind)).toEqual(['camera']);
    expect(f.parking[0]!.label).toBe('Sector 18 parking');
    expect(nextFeature(f, f.ahead[0]!.at - 300, ['camera'], 800)).toBeDefined();
    expect(nextFeature(f, f.ahead[0]!.at + 10, ['camera'], 800)).toBeUndefined();
  });
  it('reads a camera limit in mph as mph, in old and new index forms', async () => {
    const { cameraSign, cameraLimit, cameraSignText } = await import('./roadFeatures');
    const cam = (extra: string) => ({ kind: 'camera' as const, at: 0, label: '', extra, position: [0, 51.5] as [number, number] });
    expect(cameraSign('maxspeed=30 mph')).toEqual({ value: 30, unit: 'mph' });
    expect(cameraSign('maxspeed=30mph')).toEqual({ value: 30, unit: 'mph' });
    expect(cameraSign('maxspeed=30;unit=mph')).toEqual({ value: 30, unit: 'mph' });
    expect(cameraSign('maxspeed=50')).toEqual({ value: 50, unit: 'km/h' });
    expect(cameraSign('maxspeed=80;enforcement=average_speed')).toEqual({ value: 80, unit: 'km/h' });
    for (const bad of ['maxspeed=RU:urban', 'maxspeed=none', 'maxspeed=signals', 'maxspeed=0', '']) {
      expect(cameraSign(bad)).toBeUndefined();
    }
    expect(cameraLimit(cam('maxspeed=30 mph'))).toBe(48);
    expect(cameraLimit(cam('maxspeed=50'))).toBe(50);
    expect(cameraLimit(cam('maxspeed=RU:urban'))).toBeUndefined();
    expect(cameraSignText(cam('maxspeed=30;unit=mph'))).toBe('30 mph');
  });
});
