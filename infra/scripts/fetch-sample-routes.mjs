#!/usr/bin/env node
// Query a running Valhalla for every demo trip in apps/web/src/nav/presets.json and
// write trimmed responses to apps/web/src/sample/<id>.json. The web app plays
// these when Valhalla is not reachable. Usage:
//   node infra/scripts/fetch-sample-routes.mjs [http://127.0.0.1:8002]
import { readFile, writeFile, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const web = path.join(root, 'apps/web/src');
const base = (process.argv[2] ?? process.env.VALHALLA_URL ?? 'http://127.0.0.1:8002').replace(/\/$/, '');

// presets.json maps region id → demo trips; samples are written for every region.
const presets = Object.values(JSON.parse(await readFile(path.join(web, 'nav/presets.json'), 'utf8'))).flat();
const templates = JSON.parse(await readFile(path.join(web, 'nav/valhallaRequests.json'), 'utf8'));

async function post(endpoint, body) {
  const res = await fetch(`${base}/${endpoint}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body),
  });
  if (!res.ok) throw new Error(`${endpoint}: HTTP ${res.status} ${await res.text()}`);
  return res.json();
}

const pick = (o, keys) => Object.fromEntries(keys.filter((k) => o[k] !== undefined).map((k) => [k, o[k]]));

function trimRoute(osrm) {
  const r = osrm.routes[0];
  return {
    code: osrm.code,
    routes: [
      {
        ...pick(r, ['distance', 'duration', 'geometry']),
        legs: r.legs.map((leg) => ({
          ...pick(leg, ['distance', 'duration', 'summary']),
          steps: leg.steps.map((s) => ({
            ...pick(s, ['distance', 'duration', 'name', 'ref', 'destinations', 'exits', 'driving_side', 'rotary_name']),
            maneuver: pick(s.maneuver, ['type', 'modifier', 'location', 'bearing_before', 'bearing_after', 'exit', 'instruction']),
            // Keep only intersections that carry lane data; that is all the UI reads.
            intersections: s.intersections.filter((i) => i.lanes).map((i) => pick(i, ['location', 'lanes'])),
            bannerInstructions: s.bannerInstructions?.map((b) => ({
              distanceAlongGeometry: b.distanceAlongGeometry,
              primary: pick(b.primary, ['text', 'type', 'modifier', 'degrees', 'driving_side']),
            })),
            voiceInstructions: s.voiceInstructions?.map((v) => pick(v, ['distanceAlongGeometry', 'announcement'])),
          })),
        })),
      },
    ],
  };
}

const status = await (await fetch(`${base}/status`)).json();
await mkdir(path.join(web, 'sample'), { recursive: true });
for (const p of presets) {
  const locations = [p.from, p.to].map(({ lat, lon }) => ({ lat, lon }));
  const route = await post('route', { ...templates.route, locations });
  const attrs = await post('trace_attributes', {
    ...templates.trace_attributes,
    encoded_polyline: route.routes[0].geometry,
  });
  const out = {
    presetId: p.id,
    source: `Valhalla ${status.version} on OpenStreetMap data`,
    fetchedAt: new Date().toISOString(),
    route: trimRoute(route),
    // end_node carries intersecting_edges we don't use; keep just the signal flag.
    attributes: {
      edges: attrs.edges.map(({ end_node, ...e }) => ({ ...e, ...(end_node?.traffic_signal ? { end_node: { traffic_signal: true } } : {}) })),
    },
  };
  const file = path.join(web, 'sample', `${p.id}.json`);
  await writeFile(file, JSON.stringify(out) + '\n');
  const km = (route.routes[0].distance / 1000).toFixed(1);
  console.log(`${p.id}: ${km} km, ${route.routes[0].legs[0].steps.length} steps → ${path.relative(root, file)}`);
}
