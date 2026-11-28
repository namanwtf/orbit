#!/usr/bin/env node
/**
 * Pre-renders the web app's 3D car (src/map/car3d.ts, three.js) into small
 * PNG sprites for the native apps, one per map pitch, so driving costs no 3D
 * work on the phone:
 *
 *   npm ci && node scripts/export-car-sprites.mjs [outDir]
 *
 * Default outDir: ../android/app/src/main/assets/car. Writes car-p00.png …
 * car-p60.png (pitch 0°–60°, step 5°), each 128×128 px (64 dp at 2×), and
 * fails if one is larger than 40 KB.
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

const here = dirname(fileURLToPath(import.meta.url));
const webRoot = resolve(here, '..');
const outDir = resolve(process.argv[2] ?? resolve(webRoot, '../android/app/src/main/assets/car'));
const MAX_BYTES = 40 * 1024;
const PITCHES = Array.from({ length: 13 }, (_, i) => i * 5);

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
(window as unknown as { renderCar: (p: number) => string }).renderCar = (pitch) => car.render(pitch);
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
  const sizes = [];
  for (const pitch of PITCHES) {
    const dataUrl = await page.evaluate((p) => window.renderCar(p), pitch);
    const png = Buffer.from(dataUrl.slice(dataUrl.indexOf(',') + 1), 'base64');
    if (png.length > MAX_BYTES) throw new Error(`car at ${pitch}° is ${png.length} B (> ${MAX_BYTES})`);
    const name = `car-p${String(pitch).padStart(2, '0')}.png`;
    writeFileSync(join(outDir, name), png);
    sizes.push(`${name} ${(png.length / 1024).toFixed(1)} KB`);
  }
  console.log(`export-car-sprites: ${PITCHES.length} sprites in ${outDir}\n  ${sizes.join('\n  ')}`);
} finally {
  await browser.close();
}
