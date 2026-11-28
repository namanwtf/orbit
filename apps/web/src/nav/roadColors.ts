/**
 * Placeholder "traffic" colors. Orbit has no live traffic yet (no open data
 * source exists for Delhi), so the route and the progress bar are colored by
 * the *expected free-flow speed* of each stretch: the posted limit when OSM has
 * one, otherwise Valhalla's road-class speed. The UI labels this as such.
 * Milestone 4 replaces it with anonymous speed reports (docs/roadmap.md).
 */
import type { RoadSegment } from './route';

export const SPEED_COLORS = {
  fast: '#22c55e', // ≥ 60 km/h
  good: '#84cc16', // 40–60
  slow: '#eab308', // 25–40
  crawl: '#f97316', // < 25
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
