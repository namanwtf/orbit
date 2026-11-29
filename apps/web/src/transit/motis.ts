/**
 * Public transport, worldwide, through a MOTIS server (open-source router that
 * merges GTFS / GTFS-RT feeds with OSM for walking). In development this is
 * Transitous, the community instance with hundreds of feeds; production
 * deployments self-host MOTIS (infra/README.md). Only the fields Orbit uses
 * are typed here (MOTIS API v5).
 */
import { config } from '../config';
import { decodePolyline, type LngLat } from '../nav/geo';

export type TransitMode =
  | 'WALK'
  | 'BUS'
  | 'TRAM'
  | 'SUBWAY'
  | 'METRO'
  | 'SUBURBAN'
  | 'RAIL'
  | 'REGIONAL_RAIL'
  | 'REGIONAL_FAST_RAIL'
  | 'HIGHSPEED_RAIL'
  | 'LONG_DISTANCE'
  | 'NIGHT_RAIL'
  | 'COACH'
  | 'FERRY'
  | 'AIRPLANE'
  | 'CABLE_CAR'
  | 'FUNICULAR'
  | 'AREAL_LIFT'
  | 'BIKE'
  | 'OTHER'
  | string;

interface MotisPlace {
  name: string;
  lat: number;
  lon: number;
  departure?: string;
  arrival?: string;
  track?: string;
}

interface MotisLeg {
  mode: TransitMode;
  from: MotisPlace;
  to: MotisPlace;
  startTime: string;
  endTime: string;
  duration: number;
  distance?: number;
  realTime?: boolean;
  headsign?: string;
  routeShortName?: string;
  displayName?: string;
  routeColor?: string;
  routeTextColor?: string;
  agencyName?: string;
  intermediateStops?: MotisPlace[];
  wheelchairAccessible?: string;
  legGeometry: { points: string; precision: number };
}

interface MotisItinerary {
  duration: number;
  startTime: string;
  endTime: string;
  transfers: number;
  legs: MotisLeg[];
}

export interface TransitLeg {
  mode: TransitMode;
  isWalk: boolean;
  from: { name: string; position: LngLat; track?: string };
  to: { name: string; position: LngLat; track?: string };
  start: Date;
  end: Date;
  durationS: number;
  distanceM?: number;
  line?: string;
  headsign?: string;
  color: string;
  textColor: string;
  agency?: string;
  stops: number;
  realTime: boolean;
  geometry: LngLat[];
}

export interface TransitItinerary {
  start: Date;
  end: Date;
  durationS: number;
  transfers: number;
  walkS: number;
  legs: TransitLeg[];
}

const MODE_COLOR: Record<string, string> = {
  BUS: '#16a34a',
  TRAM: '#dc2626',
  SUBWAY: '#2563eb',
  METRO: '#2563eb',
  SUBURBAN: '#ea580c',
  FERRY: '#0891b2',
  COACH: '#65a30d',
};

const hex = (c: string | undefined) => (c && /^[0-9a-f]{6}$/i.test(c) ? `#${c}` : undefined);

function toLeg(l: MotisLeg): TransitLeg {
  const isWalk = l.mode === 'WALK';
  return {
    mode: l.mode,
    isWalk,
    from: { name: l.from.name, position: [l.from.lon, l.from.lat], track: l.from.track },
    to: { name: l.to.name, position: [l.to.lon, l.to.lat], track: l.to.track },
    start: new Date(l.startTime),
    end: new Date(l.endTime),
    durationS: l.duration,
    distanceM: l.distance,
    line: isWalk ? undefined : l.displayName || l.routeShortName,
    headsign: l.headsign,
    color: isWalk ? '#94a3b8' : hex(l.routeColor) ?? MODE_COLOR[l.mode] ?? '#7c3aed',
    textColor: hex(l.routeTextColor) ?? '#ffffff',
    agency: l.agencyName,
    stops: (l.intermediateStops?.length ?? 0) + (isWalk ? 0 : 1),
    realTime: !!l.realTime,
    geometry: decodePolyline(l.legGeometry.points, l.legGeometry.precision ?? 6),
  };
}

export async function planTransit(
  from: LngLat,
  to: LngLat,
  opts: { time?: Date; arriveBy?: boolean; signal?: AbortSignal } = {},
): Promise<TransitItinerary[]> {
  const q = new URLSearchParams({
    fromPlace: `${from[1]},${from[0]}`,
    toPlace: `${to[1]},${to[0]}`,
    time: (opts.time ?? new Date()).toISOString(),
    arriveBy: String(!!opts.arriveBy),
  });
  const timeout = AbortSignal.timeout(12_000);
  const res = await fetch(`${config.transitUrl}/v5/plan?${q}`, {
    signal: opts.signal ? AbortSignal.any([opts.signal, timeout]) : timeout,
  });
  if (!res.ok) throw new Error(`transit routing: HTTP ${res.status}`);
  const d = (await res.json()) as { itineraries?: MotisItinerary[] };
  return (d.itineraries ?? []).map((it) => {
    const legs = it.legs.map(toLeg);
    return {
      start: new Date(it.startTime),
      end: new Date(it.endTime),
      durationS: it.duration,
      transfers: it.transfers,
      walkS: legs.filter((l) => l.isWalk).reduce((s, l) => s + l.durationS, 0),
      legs,
    };
  });
}

/**
 * Is this itinerary worth showing next to driving? Transit coverage varies by
 * city; when a feed is missing MOTIS still finds something (e.g. a long-
 * distance coach), which is technically valid but useless for a city trip.
 */
export function plausibleForCity(it: TransitItinerary, driveS: number | undefined): boolean {
  if (!driveS) return true;
  return it.durationS < Math.max(3 * driveS, driveS + 45 * 60);
}
