/**
 * Instant place suggestions from Orbit's own OSM-derived index
 * (infra/scripts/build-search-index.sh): no third-party search API, works
 * offline once loaded, one index per region. Photon (OSM geocoder) is planned
 * for full worldwide geocoding.
 *
 * Scoring: whole-name prefix > word prefix > substring, then importance
 * (city/metro/landmark over shops) and distance from the origin.
 */
import { currentRegion, dataUrl } from '../regions';
import { haversine, type LngLat } from '../nav/geo';

export interface PlaceHit {
  name: string;
  kind: string;
  lon: number;
  lat: number;
  rank: number;
  distanceM: number;
}

type Row = [name: string, kind: string, lon: number, lat: number, rank: number];

interface Entry {
  row: Row;
  norm: string;
  words: string[];
}

const cache = new Map<string, Promise<Entry[]>>();

// Accents on Latin, Greek and Cyrillic letters are dropped so "Café" matches
// "cafe". Combining marks of other scripts are part of the letter: Devanagari
// and Thai vowel signs and viramas, the kana voicing marks NFKD splits off
// (パ → ハ + U+309A). Those are kept, never turned into spaces.
const ACCENTED_BASE = /([\p{Script=Latin}\p{Script=Greek}\p{Script=Cyrillic}])\p{M}+/gu;
const STRAY_ACCENTS = /[\u0300-\u036f]/g;
// A mark with no letter before it (emoji variation selectors, keycaps) is noise.
const LONE_MARKS = /(?<![\p{L}\p{M}\p{N}])\p{M}+/gu;

export function normalize(s: string): string {
  return s
    .toLowerCase()
    .normalize('NFKD')
    .replace(ACCENTED_BASE, '$1')
    .replace(STRAY_ACCENTS, '')
    .replace(LONE_MARKS, '')
    .replace(/[^\p{L}\p{M}\p{N}]+/gu, ' ')
    .normalize('NFC') // recompose what NFKD split apart (kana with voicing marks)
    .trim();
}

function load(): Promise<Entry[]> {
  const path = currentRegion().search;
  if (!path) return Promise.reject(new Error('no search index for this region'));
  const url = dataUrl(path);
  const hit = cache.get(url);
  if (hit) return hit;
  const loading = fetch(url)
    .then((r) => {
      if (!r.ok) throw new Error(`search index: HTTP ${r.status}`);
      return r.json() as Promise<{ items: Row[] }>;
    })
    .then((d) =>
      d.items.map((row) => {
        const norm = normalize(row[0]);
        return { row, norm, words: norm.split(' ') };
      }),
    )
    .catch((err) => {
      cache.delete(url); // allow a retry later
      throw err;
    });
  cache.set(url, loading);
  return loading;
}

/** Start downloading the index early (e.g. when the search box gets focus). */
export function preloadPlaces(): void {
  void load().catch(() => {});
}

export function scoreEntry(e: Pick<Entry, 'norm' | 'words'>, q: string, qWords: string[]): number {
  let match = 0;
  if (e.norm.startsWith(q)) match = 3;
  else if (qWords.every((w) => e.words.some((x) => x.startsWith(w)))) match = 2;
  else if (e.norm.includes(q)) match = 1;
  return match;
}

export async function searchPlaces(query: string, near: LngLat, limit = 8): Promise<PlaceHit[]> {
  const q = normalize(query);
  if (q.length < 2) return [];
  const qWords = q.split(' ');
  const entries = await load();
  const scored: { e: Entry; s: number; d: number }[] = [];
  for (const e of entries) {
    const m = scoreEntry(e, q, qWords);
    if (!m) continue;
    const d = haversine(near, [e.row[2], e.row[3]]);
    // match tier dominates; then importance; then closeness (−10 per ~5 km)
    const s = m * 1000 + e.row[4] * 2 - Math.min(200, d / 500) + (e.norm === q ? 300 : 0);
    scored.push({ e, s, d });
  }
  scored.sort((a, b) => b.s - a.s);
  // Collapse duplicates of the same name+kind (e.g. a road split into pieces): keep the best.
  const out: PlaceHit[] = [];
  const seen = new Set<string>();
  for (const { e, d } of scored) {
    const key = `${e.norm}|${e.row[1]}`;
    if (seen.has(key)) continue;
    seen.add(key);
    out.push({ name: e.row[0], kind: e.row[1], lon: e.row[2], lat: e.row[3], rank: e.row[4], distanceM: d });
    if (out.length >= limit) break;
  }
  return out;
}

export const KIND_LABEL: Record<string, string> = {
  city: 'City',
  area: 'Area',
  metro: 'Metro station',
  station: 'Railway station',
  airport: 'Airport',
  hospital: 'Hospital',
  education: 'Education',
  mall: 'Mall',
  landmark: 'Landmark',
  hotel: 'Hotel',
  food: 'Food',
  fuel: 'Fuel',
  worship: 'Place of worship',
  park: 'Park',
  office: 'Office',
  building: 'Building',
  residential: 'Residential',
  amenity: 'Place',
  shop: 'Shop',
  road: 'Road',
};
