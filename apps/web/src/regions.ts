/**
 * Regions Orbit has data for. The data pipeline (infra/) can build any area on
 * Earth; it writes data/tiles/regions.json listing each region's tiles, search
 * index and road features. Nothing in the app is tied to one city.
 */
const env = import.meta.env;

export interface Region {
  id: string;
  name: string;
  /** min lon, min lat, max lon, max lat */
  bbox: [number, number, number, number];
  center: [number, number];
  /** Paths relative to the data root. */
  pmtiles: string;
  search: string | null;
  features: string | null;
}

const DATA_ROOT = (env.VITE_DATA_URL ?? '/data/').replace(/\/?$/, '/');

/** Absolute URL of a file under the data root (tiles server). */
export function dataUrl(path: string): string {
  return new URL(DATA_ROOT + path, globalThis.location?.href ?? 'http://localhost/').href;
}

/** Used when no manifest is served (e.g. UI-only dev without the data stack). */
export const FALLBACK_REGIONS: Region[] = [
  {
    id: 'delhi-ncr',
    name: 'Delhi NCR',
    bbox: [76.8, 28.3, 77.6, 28.9],
    center: [77.2, 28.6],
    pmtiles: 'tiles/delhi-ncr.pmtiles',
    search: 'search/delhi-ncr.json',
    features: 'search/delhi-ncr-features.json',
  },
];

export async function loadRegions(): Promise<Region[]> {
  try {
    const res = await fetch(dataUrl('tiles/regions.json'));
    if (!res.ok) throw new Error(String(res.status));
    const d = (await res.json()) as { regions: Region[] };
    return d.regions.length ? d.regions : FALLBACK_REGIONS;
  } catch {
    return FALLBACK_REGIONS;
  }
}

let current: Region = FALLBACK_REGIONS[0]!;

export function setCurrentRegion(r: Region): void {
  current = r;
}

export function currentRegion(): Region {
  return current;
}

const REGION_KEY = 'orbit.region';

export function savedRegionId(): string | null {
  try {
    return localStorage.getItem(REGION_KEY);
  } catch {
    return null;
  }
}

export function saveRegionId(id: string): void {
  try {
    localStorage.setItem(REGION_KEY, id);
  } catch {
    /* storage unavailable */
  }
}
