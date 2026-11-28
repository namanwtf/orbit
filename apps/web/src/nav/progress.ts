/** Derives what the UI shows (next maneuver, lanes, ETA…) from a distance along the route. */
import { pointAlong, type LngLat } from './geo';
import { segmentAt, timeAt, type Lane, type NavRoute, type NavStep, type RoadSegment } from './route';

export interface TripProgress {
  /** Distance driven so far (m). */
  travelled: number;
  remaining: number;
  /** Expected seconds to arrival. */
  remainingTime: number;
  position: LngLat;
  /** Route bearing at the car. */
  routeBearing: number;
  /** Step the car is currently on. */
  current: NavStep;
  /** Upcoming maneuver (undefined after arrival). */
  next?: NavStep;
  distanceToNext: number;
  /** Maneuver right after `next`, when it follows closely ("then …"). */
  then?: NavStep;
  /** Lanes to show for the upcoming maneuver, if OSM has turn:lanes there. */
  lanes?: Lane[];
  distanceToLanes?: number;
  segment: RoadSegment;
  /** Road name to show (current road). */
  road: string;
  arrived: boolean;
}

const LANE_LOOKAHEAD_M = 1500;
const THEN_WINDOW_M = 300;

export function stepIndexAt(route: NavRoute, d: number): number {
  const steps = route.steps;
  let lo = 0;
  let hi = steps.length - 1;
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1;
    if (steps[mid]!.at <= d + 0.5) lo = mid;
    else hi = mid - 1;
  }
  return lo;
}

export function progressAt(route: NavRoute, travelled: number): TripProgress {
  const d = Math.min(Math.max(0, travelled), route.length);
  const i = stepIndexAt(route, d);
  const current = route.steps[i]!;
  const next = route.steps[i + 1];
  const distanceToNext = next ? Math.max(0, next.at - d) : 0;
  const afterNext = route.steps[i + 2];
  const then = next && afterNext && afterNext.at - next.at < THEN_WINDOW_M ? afterNext : undefined;

  // Lanes: the first lane point ahead within the lookahead, but not beyond the
  // maneuver after next (lanes belong to the intersection they precede).
  const limit = Math.min(d + LANE_LOOKAHEAD_M, afterNext?.at ?? Infinity);
  const lp = route.lanePoints.find((p) => p.at >= d - 5 && p.at <= limit);

  const { segment } = segmentAt(route, d);
  const { point, bearing } = pointAlong(route.line, route.cum, d);
  const arrived = route.length - d < 3;
  return {
    travelled: d,
    remaining: route.length - d,
    remainingTime: Math.max(0, route.duration - timeAt(route, d)),
    position: point,
    routeBearing: bearing,
    current,
    next: arrived ? undefined : next,
    distanceToNext,
    then,
    lanes: lp?.lanes,
    distanceToLanes: lp ? Math.max(0, lp.at - d) : undefined,
    segment,
    // Edge names are per road piece, so they're more precise than step names.
    road: segment.name || current.name || current.ref || '',
    arrived,
  };
}

/** "350 m", "1.2 km", "12 km" — rounded the way drivers read them. */
export function formatDistance(m: number): { value: string; unit: string } {
  if (m < 1000) {
    const step = m < 100 ? 10 : m < 300 ? 25 : 50;
    return { value: String(Math.max(0, Math.round(m / step) * step)), unit: 'm' };
  }
  const km = m / 1000;
  return { value: km < 10 ? km.toFixed(1) : String(Math.round(km)), unit: 'km' };
}

export function formatDuration(s: number): string {
  const min = Math.max(0, Math.round(s / 60));
  if (min < 60) return `${min} min`;
  const h = Math.floor(min / 60);
  return `${h} h ${min % 60} min`;
}

export function formatClock(date: Date): string {
  return date.toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit', hour12: false });
}
