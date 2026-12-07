/**
 * Runtime configuration. Everything is same-origin by default: the Vite dev /
 * preview server proxies /data → tile server, /valhalla → Valhalla and
 * /transit → a MOTIS transit router (see vite.config.ts and
 * infra/docker-compose.yml). Per-region data URLs come from regions.ts.
 */
const env = import.meta.env;
const params = new URLSearchParams(globalThis.location?.search ?? '');

const DEFAULT_RATE = 4;
const MAX_RATE = 100;

/** Playback speed from ?rate=: the default unless it is a positive number; 0.25 to MAX_RATE. */
export function parseRate(raw: string | null): number {
  const n = Number(raw);
  if (raw === null || raw.trim() === '' || !Number.isFinite(n) || n <= 0) return DEFAULT_RATE;
  return Math.min(Math.max(n, 0.25), MAX_RATE);
}

function absolute(url: string): string {
  return new URL(url, globalThis.location?.href ?? 'http://localhost/').href;
}

export const config = {
  /** Glyph PBFs (infra/scripts/download-fonts.sh). Must contain {fontstack} and {range}. */
  glyphsUrl: env.VITE_GLYPHS_URL ?? absolute('/data/fonts/') + '{fontstack}/{range}.pbf',
  /** MOTIS public-transport API (Transitous in development; self-host in production). */
  transitUrl: (env.VITE_TRANSIT_URL ?? '/transit/api').replace(/\/$/, ''),
  valhallaUrl: (env.VITE_VALHALLA_URL ?? '/valhalla').replace(/\/$/, ''),
  valhallaTimeoutMs: 8000,
  /** ?sample=1 skips Valhalla and plays the bundled route. */
  forceSample: params.get('sample') === '1',
  /** ?seek=12000 starts the simulated drive 12 km into the route (testing). */
  seekMeters: Number(params.get('seek') ?? 0) || 0,
  /** ?rate=10 sets the initial playback speed (0.25 to 100; anything else plays at 4x). */
  initialRate: parseRate(params.get('rate')),
  /** 3D car puck while driving; ?car=0 shows the 2D arrow instead. */
  car3d: params.get('car') !== '0',
  /** ?debug=1 shows the render/FPS overlay. */
  debug: params.get('debug') === '1',
};
