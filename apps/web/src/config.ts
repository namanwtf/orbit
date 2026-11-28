/**
 * Runtime configuration. Everything is same-origin by default: the Vite dev /
 * preview server proxies /data → tile server and /valhalla → Valhalla
 * (see vite.config.ts and infra/docker-compose.yml). Override with VITE_* env.
 */
const env = import.meta.env;
const params = new URLSearchParams(globalThis.location?.search ?? '');

function absolute(url: string): string {
  return new URL(url, globalThis.location?.href ?? 'http://localhost/').href;
}

export const config = {
  /** PMTiles archive (OpenMapTiles schema) built by infra/scripts/build-pmtiles.sh. */
  pmtilesUrl: absolute(env.VITE_PMTILES_URL ?? '/data/tiles/delhi-ncr.pmtiles'),
  /** Glyph PBFs (infra/scripts/download-fonts.sh). Must contain {fontstack} and {range}. */
  glyphsUrl: env.VITE_GLYPHS_URL ?? absolute('/data/fonts/') + '{fontstack}/{range}.pbf',
  /** Place-search index (infra/scripts/build-search-index.sh). */
  searchIndexUrl: env.VITE_SEARCH_INDEX_URL ?? '/data/search/delhi-ncr.json',
  /** Road features index (cameras, tolls, services, exits, parking). */
  featuresIndexUrl: env.VITE_FEATURES_INDEX_URL ?? '/data/search/delhi-ncr-features.json',
  valhallaUrl: (env.VITE_VALHALLA_URL ?? '/valhalla').replace(/\/$/, ''),
  valhallaTimeoutMs: 8000,
  /** ?sample=1 skips Valhalla and plays the bundled route. */
  forceSample: params.get('sample') === '1',
  /** ?seek=12000 starts the simulated drive 12 km into the route (testing). */
  seekMeters: Number(params.get('seek') ?? 0) || 0,
  /** ?rate=10 sets the initial playback speed. */
  initialRate: Number(params.get('rate') ?? 4) || 4,
  /** 3D car puck while driving; ?car=0 shows the 2D arrow instead. */
  car3d: params.get('car') !== '0',
  /** ?debug=1 shows the render/FPS overlay. */
  debug: params.get('debug') === '1',
  /** Delhi NCR tile coverage (min lon, min lat, max lon, max lat). */
  regionBounds: [76.8, 28.3, 77.6, 28.9] as [number, number, number, number],
};
