# apps/web — Orbit navigation (web)

Vite + React + TypeScript + MapLibre GL JS. This is the milestone-1 navigation
screen: a heading-up dark map with a simulated drive on real Valhalla routes.

## Run

From the repo root (see the main README for the full stack):

```bash
cd apps/web && npm ci && npm run dev
```

The dev server proxies `/data/*` to the tile server (`ORBIT_TILES_UPSTREAM`,
default `http://127.0.0.1:8080`) and `/valhalla/*` to Valhalla
(`ORBIT_VALHALLA_UPSTREAM`, default `http://127.0.0.1:8002`). Without them the
app still runs: no basemap (a banner says so), and routes come from the bundled
samples in `src/sample/`. `/transit/*` goes to a MOTIS server
(`ORBIT_TRANSIT_UPSTREAM`, default Transitous). Every proxied request drops the
browser's cookies, Referer, Origin, languages, client hints and forwarding
headers and carries a neutral User-Agent (`src/devProxy.ts`).

URL switches: `?debug=1` (render/FPS overlay), `?sample=1` (skip Valhalla),
`?rate=10` (playback speed), `?seek=15000` (start 15 km into the route).

## Scripts

| | |
| --- | --- |
| `npm run dev` | dev server on :5173 |
| `npm run lint` | ESLint |
| `npm run typecheck` | `tsc -b` |
| `npm test` | Vitest (route parsing, progress, simulator, gradient) |
| `npm run build` | production build to `dist/` (`npm run preview` serves it with the same proxies) |

## Layout

```
src/
  App.tsx              screens: trip picker → route preview → navigation
  config.ts            URLs and URL switches
  nav/                 framework-free navigation logic
    valhalla.ts        Valhalla client + bundled-sample fallback
    valhallaRequests.json  request templates (shared with infra/scripts/fetch-sample-routes.mjs)
    presets.json       demo trips
    route.ts           route model (steps, lanes, road segments) from Valhalla responses
    progress.ts        "where am I": next maneuver, lanes, ETA
    simulator.ts       simulated drive (speed caps, braking, red-light stops)
    camera.ts          heading-up camera: zoom by speed, tilt near maneuvers, smoothing
    roadColors.ts      placeholder "traffic" colors from road speed
  map/
    style.ts           dark OpenMapTiles style (country borders only in the native export; see docs/data-sources.md)
    navController.ts   per-frame map updates, route layers, HUD snapshots
    frameLoop.ts       battery-aware frame scheduler (docs/battery.md)
    markers.ts         car arrow + north-locked compass ring, destination flag
  ui/                  HUD components (turn card, lanes, speed, trip bar, bottom bar, road-level toggle)
  sample/              bundled Valhalla responses for the demo trips
```

Refresh the bundled samples with a running Valhalla:
`node infra/scripts/fetch-sample-routes.mjs http://127.0.0.1:8002`.
