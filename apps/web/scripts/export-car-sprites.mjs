#!/usr/bin/env node
/**
 * Pre-renders the web app's 3D car (src/map/car3d.ts, three.js) into small
 * PNG sprites for the native apps, one per map pitch, so driving costs no 3D
 * work on the phone:
 *
 *   npm ci && node scripts/export-car-sprites.mjs [outDir]
 *
 * Default outDir: ../android/app/src/main/assets/car. Writes two sets, each
 * 128×128 px (64 dp at 2×) and failing if one is larger than 40 KB:
 *
 *   - car-p00.png … car-p60.png — the rear-3/4 car at every map pitch
 *     (0°–60°, step 5°), used by the follow-nav focal car (ui/NavHud) and the
 *     flat top-down map puck (map/OrbitStyle PUCK_CAR).
 *   - car-p{pp}-y{yyy}.png — the 2.5D multi-angle grid for the map-puck chase
 *     car (map/OrbitStyle PUCK_CAR_CHASE_LAYER, nav/CarPuckLook): pitch
 *     pp ∈ {25,30,…,60} × relative yaw yyy ∈ {0,15,…,345}. yaw is the car's
 *     heading relative to the map camera; the frame whose baked facing matches
 *     is drawn as an upright screen billboard, so the car reads as a real
 *     vehicle at every map rotation with no 3D work on the phone. The grid's 192
 *     frames are palette-quantized (≤256 colours, indexed PNG) so the whole set
 *     stays about 1 MB — the smooth-gradient truecolour PNGs would otherwise add
 *     ~3 MB and push the debug APK over its size budget. The rear-3/4 set is
 *     left truecolour (byte-identical), so the follow car stays crisp.
 *
 * Needs the apps/web dependencies (Vite bundles car3d.ts for the browser) and
 * Playwright with Chromium (resolved from apps/web, NODE_PATH or the global
 * npm root). Rendering uses Chromium's software WebGL, so no GPU is required.
 */
import { createRequire } from 'node:module';
import { execSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';
import UPNG from 'upng-js';

const here = dirname(fileURLToPath(import.meta.url));
const webRoot = resolve(here, '..');
const outDir = resolve(process.argv[2] ?? resolve(webRoot, '../android/app/src/main/assets/car'));
const MAX_BYTES = 40 * 1024;
const PITCHES = Array.from({ length: 13 }, (_, i) => i * 5);
// The chase grid: camera pitch 25°–60° (below 25° the flat car is used,
// nav/CarPuckLook) × relative yaw every 15°. Must match nav/CarSprite.
const CHASE_PITCHES = Array.from({ length: 8 }, (_, i) => 25 + i * 5);
const YAWS = Array.from({ length: 24 }, (_, i) => i * 15);
const pad = (v, n) => String(v).padStart(n, '0');

function loadPlaywright() {
  const require = createRequire(import.meta.url);
  const roots = [webRoot, ...(process.env.NODE_PATH ?? '').split(':').filter(Boolean)];
  try {
    roots.push(execSync('npm root -g', { encoding: 'utf8' }).trim());
  } catch {
    /* no global npm */
  }
  for (const root of roots) {
    try {
      return require(require.resolve('playwright', { paths: [root] }));
    } catch {
      /* try the next root */
    }
  }
  throw new Error('playwright not found: npm i -D playwright && npx playwright install chromium');
}

// Bundle the car for the browser: a tiny entry exposes render(pitch) on window.
const tmp = mkdtempSync(join(tmpdir(), 'orbit-car-'));
const entryFile = join(tmp, 'entry.ts');
writeFileSync(
  entryFile,
  `import { CarSprite } from ${JSON.stringify(join(webRoot, 'src/map/car3d.ts'))};
const car = new CarSprite();
(window as unknown as { renderCar: (p: number, y: number) => string }).renderCar = (pitch, yaw) => car.render(pitch, yaw);
`,
);
let result;
try {
  result = await build({
    root: webRoot,
    configFile: false,
    logLevel: 'warn',
    build: {
      write: false,
      minify: false,
      lib: { entry: entryFile, formats: ['iife'], name: 'OrbitCar', fileName: () => 'car.js' },
    },
  });
} finally {
  rmSync(tmp, { recursive: true, force: true });
}
const outputs = (Array.isArray(result) ? result : [result]).flatMap((r) => r.output ?? []);
const code = outputs.find((o) => o.type === 'chunk')?.code;
if (!code) throw new Error('Vite produced no bundle for car3d.ts');

const { chromium } = loadPlaywright();
const browser = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
try {
  const page = await browser.newPage({ deviceScaleFactor: 2, viewport: { width: 256, height: 256 } });
  page.on('pageerror', (e) => console.error('page error:', e.message));
  await page.setContent('<!doctype html><html><body></body></html>');
  await page.addScriptTag({ content: code });
  mkdirSync(outDir, { recursive: true });
  const render = async (name, pitch, yaw, quantize = false) => {
    const dataUrl = await page.evaluate(([p, y]) => window.renderCar(p, y), [pitch, yaw]);
    let png = Buffer.from(dataUrl.slice(dataUrl.indexOf(',') + 1), 'base64');
    if (quantize) {
      // Palette-quantize the chase grid to an indexed PNG (≤256 colours). The car is a few flat
      // tones plus smooth paint/glass gradients, so at the puck's on-screen size this is visually
      // identical to the truecolour frame but about a third of the bytes (keeps the APK in budget).
      const src = UPNG.decode(png);
      png = Buffer.from(UPNG.encode(UPNG.toRGBA8(src), src.width, src.height, 256));
    }
    if (png.length > MAX_BYTES) throw new Error(`${name} is ${png.length} B (> ${MAX_BYTES})`);
    writeFileSync(join(outDir, name), png);
    return png.length;
  };

  // The rear-3/4 car at every pitch (follow-nav focal car and flat top-down puck).
  const pitchSizes = [];
  for (const pitch of PITCHES) {
    const name = `car-p${pad(pitch, 2)}.png`;
    pitchSizes.push(`${name} ${((await render(name, pitch, 0)) / 1024).toFixed(1)} KB`);
  }

  // The chase grid (pitch × relative yaw) for the map-puck chase car.
  let gridBytes = 0;
  let gridMax = 0;
  for (const pitch of CHASE_PITCHES) {
    for (const yaw of YAWS) {
      const bytes = await render(`car-p${pad(pitch, 2)}-y${pad(yaw, 3)}.png`, pitch, yaw, true);
      gridBytes += bytes;
      gridMax = Math.max(gridMax, bytes);
    }
  }
  const gridCount = CHASE_PITCHES.length * YAWS.length;

  console.log(
    `export-car-sprites: ${PITCHES.length} pitch sprites + ${gridCount} chase-grid sprites in ${outDir}\n  ` +
      `${pitchSizes.join('\n  ')}\n  chase grid: ${gridCount} files, ` +
      `${(gridBytes / 1024).toFixed(1)} KB total, largest ${(gridMax / 1024).toFixed(1)} KB`,
  );
} finally {
  await browser.close();
}
