/**
 * Placeholder "traffic" colors. Orbit has no live traffic yet (no open data
 * source exists for Delhi), so the route and the progress bar are colored by
 * the *expected free-flow speed* of each stretch: the posted limit when OSM has
 * one, otherwise Valhalla's road-class speed. The UI labels this as such.
 * Milestone 4 replaces it with anonymous speed reports (docs/roadmap.md).
 */
import type { RoadSegment } from './route';

// A calmer, deeper ramp than the old neon Tailwind-500 set: lower saturation and
// brightness read as premium, the four speed steps stay distinct, the hue meaning
// is unchanged. Kept in step with apps/android …/nav/RouteInfo.kt.
export const SPEED_COLORS = {
  fast: '#35a46b', // ≥ 60 km/h — deep emerald
  good: '#8fb84b', // 40–60 — calm pear-green (was neon lime)
  slow: '#d8a33a', // 25–40 — muted gold
  crawl: '#dd7c3c', // < 25 — warm orange
  travelled: '#4b5563',
} as const;

export function expectedSpeed(s: RoadSegment): number {
  return s.speedLimit ?? s.speed;
}

export function segmentColor(s: RoadSegment): string {
  const v = expectedSpeed(s);
  if (v >= 60) return SPEED_COLORS.fast;
  if (v >= 40) return SPEED_COLORS.good;
  if (v >= 25) return SPEED_COLORS.slow;
  return SPEED_COLORS.crawl;
}

export interface ColorRun {
  start: number;
  end: number;
  color: string;
}

/** Collapse segments into runs of the same color (fewer DOM nodes / gradient stops). */
export function colorRuns(segments: RoadSegment[]): ColorRun[] {
  const runs: ColorRun[] = [];
  for (const s of segments) {
    const color = segmentColor(s);
    const prev = runs[runs.length - 1];
    if (prev && prev.color === color) prev.end = s.end;
    else runs.push({ start: s.start, end: s.end, color });
  }
  return runs;
}
