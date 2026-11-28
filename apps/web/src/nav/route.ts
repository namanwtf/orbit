/**
 * Orbit's internal route model, built from Valhalla's OSRM-format route
 * response plus a trace_attributes response for the same shape.
 * All distances are metres measured along the decoded route geometry.
 */
import { cumulativeDistances, decodePolyline, haversine, type LngLat } from './geo';

export interface Lane {
  /** OSM turn:lanes indications for this lane, e.g. ["slight left"], ["straight"]. */
  indications: string[];
  /** Lane can be used for the upcoming maneuver. */
  valid: boolean;
  /** Lane is the preferred one (Valhalla's "active"). */
  active: boolean;
  /** Which of the indications applies to the route (Valhalla "valid_indication"). */
  validIndication?: string;
}

export interface LanePoint {
  /** Distance along the route where these lanes apply. */
  at: number;
  lanes: Lane[];
}

export interface NavStep {
  index: number;
  /** OSRM maneuver type: depart, turn, continue, fork, merge, on ramp, off ramp, rotary, roundabout, exit rotary, end of road, new name, arrive… */
  type: string;
  modifier?: string;
  /** Roundabout exit number, when given. */
  exit?: number;
  /** Distance along the route where the maneuver happens. */
  at: number;
  length: number;
  /** Road you are on after the maneuver. */
  name: string;
  ref?: string;
  /** Banner text (what to show on the turn card). */
  banner: string;
  instruction?: string;
  location: LngLat;
  drivingSide: 'left' | 'right';
}

/** Coarse road class, used for the placeholder "traffic" colors and simulation speed caps. */
export type RoadClass =
  | 'motorway'
  | 'trunk'
  | 'primary'
  | 'secondary'
  | 'tertiary'
  | 'unclassified'
  | 'residential'
  | 'service_other';

export interface RoadSegment {
  start: number;
  end: number;
  roadClass: RoadClass;
  /** Valhalla edge use: road, ramp, turn_channel, driveway, service_road… */
  use: string;
  /** Posted limit in km/h, when OSM has a maxspeed for the edge. */
  speedLimit?: number;
  /** Valhalla's expected free-flow speed in km/h (from road class / maxspeed). */
  speed: number;
  bridge: boolean;
  tunnel: boolean;
  toll: boolean;
  laneCount?: number;
  name?: string;
}

export interface VoicePrompt {
  /** Distance along the route at which to speak. */
  at: number;
  text: string;
}

export interface NavRoute {
  id: string;
  label: string;
  destinationName: string;
  source: 'valhalla' | 'sample';
  /** Human-readable note about where the route came from. */
  sourceNote: string;
  summary?: string;
  line: LngLat[];
  cum: Float64Array;
  length: number;
  /** Valhalla's duration estimate in seconds. */
  duration: number;
  steps: NavStep[];
  lanePoints: LanePoint[];
  segments: RoadSegment[];
  /** Distances along the route of OSM traffic signals (highway=traffic_signals). */
  signals: number[];
  /** Spoken prompts from Valhalla's voiceInstructions, sorted by distance. */
  voice: VoicePrompt[];
  /** Cumulative expected time (s) at each segment start, scaled to `duration`. */
  segmentTimes: Float64Array;
}

// ---- Raw response shapes (only the fields we read) -------------------------

export interface OsrmLane {
  indications: string[];
  valid: boolean;
  active?: boolean;
  valid_indication?: string;
}
export interface OsrmStep {
  distance: number;
  duration: number;
  name: string;
  ref?: string;
  driving_side?: string;
  maneuver: {
    type: string;
    modifier?: string;
    exit?: number;
    location: LngLat;
    instruction?: string;
  };
  intersections: { location: LngLat; lanes?: OsrmLane[] }[];
  bannerInstructions?: { primary: { text: string } }[];
  /** distanceAlongGeometry = metres before the end of this step. */
  voiceInstructions?: { distanceAlongGeometry: number; announcement: string }[];
}
export interface OsrmRouteResponse {
  code?: string;
  routes: {
    distance: number;
    duration: number;
    geometry: string;
    legs: { steps: OsrmStep[]; summary?: string }[];
  }[];
}
export interface TraceEdge {
  length: number; // km
  speed?: number;
  speed_limit?: number;
  road_class?: string;
  use?: string;
  names?: string[];
  bridge?: boolean;
  tunnel?: boolean;
  toll?: boolean;
  lane_count?: number;
  end_node?: { traffic_signal?: boolean };
}
export interface TraceAttributesResponse {
  edges: TraceEdge[];
}

// ---- Parsing ----------------------------------------------------------------

const ROAD_CLASSES: RoadClass[] = [
  'motorway',
  'trunk',
  'primary',
  'secondary',
  'tertiary',
  'unclassified',
  'residential',
  'service_other',
];

function toRoadClass(v: string | undefined): RoadClass {
  return (ROAD_CLASSES as string[]).includes(v ?? '') ? (v as RoadClass) : 'unclassified';
}

/**
 * Valhalla lists route refs ("AH1", "NH44") among edge names. Prefer a real
 * name ("DND Flyway") and fall back to the ref.
 */
export function bestName(names: string[] | undefined): string | undefined {
  if (!names?.length) return undefined;
  return names.find((n) => /[a-z]/.test(n)) ?? names[0];
}

/** Distance along `line` of the vertex nearest to `p`, searching [from, to]. */
function locateOnLine(line: LngLat[], cum: Float64Array, p: LngLat, from: number, to: number): number {
  let best = from;
  let bestD = Infinity;
  for (let i = 0; i < line.length; i++) {
    const d = cum[i]!;
    if (d < from - 1) continue;
    if (d > to + 1) break;
    const dist = haversine(line[i]!, p);
    if (dist < bestD) {
      bestD = dist;
      best = d;
    }
  }
  return best;
}

export interface RouteMeta {
  id: string;
  label: string;
  destinationName: string;
  source: NavRoute['source'];
  sourceNote: string;
  /** Main roads of this route, e.g. "AH1, Mahatma Gandhi Marg". */
  summary?: string;
}

/**
 * Valhalla fills the banner with an instruction sentence ("Take the exit.",
 * "Bear left.") when a road has no name or signposted destination. That is
 * not a place to show after "onto"/"towards", so drop sentences.
 */
function signText(text: string | undefined): string {
  if (!text) return '';
  return /\.$/.test(text.trim()) ? '' : text;
}

export function buildRoute(
  meta: RouteMeta,
  osrm: OsrmRouteResponse,
  attrs: TraceAttributesResponse | null,
): NavRoute {
  const r = osrm.routes[0];
  if (!r) throw new Error('Valhalla returned no route');
  const line = decodePolyline(r.geometry, 6);
  const cum = cumulativeDistances(line);
  const length = cum[cum.length - 1] ?? 0;
  // OSRM step distances are Valhalla's edge lengths; rescale onto the decoded
  // geometry so markers, steps and segments share one distance axis.
  const scale = r.distance > 0 ? length / r.distance : 1;

  const rawSteps = r.legs.flatMap((l) => l.steps);
  const steps: NavStep[] = [];
  const lanePoints: LanePoint[] = [];
  const voice: VoicePrompt[] = [];
  let acc = 0;
  rawSteps.forEach((s, index) => {
    const at = Math.min(length, acc * scale);
    const stepLength = s.distance * scale;
    steps.push({
      index,
      type: s.maneuver.type,
      modifier: s.maneuver.modifier,
      exit: s.maneuver.exit,
      at,
      length: stepLength,
      name: s.name ?? '',
      ref: s.ref,
      banner: signText(s.bannerInstructions?.[0]?.primary.text) || s.name || s.ref || '',
      instruction: s.maneuver.instruction,
      location: s.maneuver.location,
      drivingSide: s.driving_side === 'right' ? 'right' : 'left',
    });
    for (const v of s.voiceInstructions ?? []) {
      if (v.announcement) voice.push({ at: Math.max(0, at + stepLength - v.distanceAlongGeometry * scale), text: v.announcement });
    }
    for (const x of s.intersections) {
      if (!x.lanes?.length) continue;
      lanePoints.push({
        at: locateOnLine(line, cum, x.location, at, at + stepLength),
        lanes: x.lanes.map((l) => ({
          indications: l.indications,
          valid: l.valid,
          active: l.active ?? false,
          validIndication: l.valid_indication,
        })),
      });
    }
    acc += s.distance;
  });
  lanePoints.sort((a, b) => a.at - b.at);
  voice.sort((a, b) => a.at - b.at);
  const signals: number[] = [];

  const segments: RoadSegment[] = [];
  if (attrs?.edges.length) {
    const total = attrs.edges.reduce((s, e) => s + e.length, 0) * 1000;
    const k = total > 0 ? length / total : 1;
    let d = 0;
    for (const e of attrs.edges) {
      const len = e.length * 1000 * k;
      const seg: RoadSegment = {
        start: d,
        end: d + len,
        roadClass: toRoadClass(e.road_class),
        use: e.use ?? 'road',
        speedLimit: e.speed_limit && e.speed_limit > 0 && e.speed_limit < 200 ? e.speed_limit : undefined,
        speed: e.speed ?? 40,
        bridge: !!e.bridge,
        tunnel: !!e.tunnel,
        toll: !!e.toll,
        laneCount: e.lane_count,
        name: bestName(e.names),
      };
      d += len;
      if (e.end_node?.traffic_signal && d < length - 5) signals.push(d);
      // Merge consecutive edges that look the same to keep the bar/gradient small.
      const prev = segments[segments.length - 1];
      if (
        prev &&
        prev.roadClass === seg.roadClass &&
        prev.use === seg.use &&
        prev.speedLimit === seg.speedLimit &&
        prev.bridge === seg.bridge &&
        prev.tunnel === seg.tunnel &&
        Math.abs(prev.speed - seg.speed) < 1 &&
        prev.name === seg.name
      ) {
        prev.end = seg.end;
      } else {
        segments.push(seg);
      }
    }
  } else {
    // No attributes (shouldn't happen with Valhalla): one neutral segment.
    segments.push({
      start: 0,
      end: length,
      roadClass: 'unclassified',
      use: 'road',
      speed: length / Math.max(1, r.duration) * 3.6,
      bridge: false,
      tunnel: false,
      toll: false,
    });
  }

  // Expected time per segment from its free-flow speed, scaled to Valhalla's total.
  const raw = segments.map((s) => (s.end - s.start) / (Math.max(5, s.speed) / 3.6));
  const rawTotal = raw.reduce((a, b) => a + b, 0) || 1;
  const segmentTimes = new Float64Array(segments.length + 1);
  for (let i = 0; i < segments.length; i++) {
    segmentTimes[i + 1] = segmentTimes[i]! + (raw[i]! / rawTotal) * r.duration;
  }

  return {
    ...meta,
    summary: meta.summary ?? r.legs[0]?.summary,
    line,
    cum,
    length,
    duration: r.duration,
    steps,
    lanePoints,
    segments,
    signals,
    voice,
    segmentTimes,
  };
}

export function segmentAt(route: NavRoute, d: number): { segment: RoadSegment; index: number } {
  const segs = route.segments;
  let lo = 0;
  let hi = segs.length - 1;
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1;
    if (segs[mid]!.start <= d) lo = mid;
    else hi = mid - 1;
  }
  return { segment: segs[lo]!, index: lo };
}

/** Expected seconds from the start of the route to distance d. */
export function timeAt(route: NavRoute, d: number): number {
  const { segment, index } = segmentAt(route, d);
  const t0 = route.segmentTimes[index]!;
  const t1 = route.segmentTimes[index + 1]!;
  const len = segment.end - segment.start;
  const f = len > 0 ? Math.min(1, Math.max(0, (d - segment.start) / len)) : 0;
  return t0 + (t1 - t0) * f;
}
