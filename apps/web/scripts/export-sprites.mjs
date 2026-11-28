#!/usr/bin/env node
/**
 * Builds Orbit's MapLibre sprite sheets (POI badges and road shields) from the
 * hand-drawn SVG glyphs in src/map/icons/ and the catalogue and colours in
 * src/map/icons/poi.ts, one sheet per theme, at 1× and 2×:
 *
 *   node scripts/export-sprites.mjs [outDir…]
 *
 * Default outDirs: public/sprites (web prototype) and
 * ../android/app/src/main/assets/sprites (Android, asset://sprites/…). Writes
 *   orbit-night.png/.json, orbit-night@2x.png/.json, orbit-day…  (sprite pairs)
 * and fails when a sheet is larger than MAX_BYTES or a glyph is missing.
 *
 * Rasterised by headless Chromium through Playwright (resolved from apps/web,
 * NODE_PATH or the global npm root): one SVG per sheet, screenshot with a
 * transparent background. Node >= 22.18 strips the TypeScript types of poi.ts.
 */
import { createRequire } from 'node:module';
import { execSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const webRoot = resolve(here, '..');
const iconsDir = resolve(webRoot, 'src/map/icons');
const outDirs = process.argv.length > 2
  ? process.argv.slice(2).map((d) => resolve(d))
  : [resolve(webRoot, 'public/sprites'), resolve(webRoot, '../android/app/src/main/assets/sprites')];
const MAX_BYTES = 128 * 1024;
/** Empty pixels between images, so texture sampling never bleeds into a neighbour. */
const GAP = 2;
const COLUMNS = 10;

const { POI_RULES, POI_THEMES, SHIELD_THEMES, SHIELD_IMAGES, SPRITE, poiImageId } = await import(
  pathToFileURL(join(iconsDir, 'poi.ts')).href
);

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

/** The drawing inside a glyph file's <svg> element. */
function glyphBody(name) {
  const file = join(iconsDir, `${name}.svg`);
  if (!existsSync(file)) throw new Error(`missing glyph ${file}`);
  const text = readFileSync(file, 'utf8');
  const m = text.match(/<svg\b[^>]*>([\s\S]*)<\/svg>/);
  if (!m) throw new Error(`not an SVG: ${file}`);
  return m[1].trim();
}

const esc = (s) => String(s).replace(/[<>&"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', '"': '&quot;' })[c]);

/** Images of one theme: { id, width, height, svg(x, y), meta } with 1× geometry. */
function images(theme) {
  const poi = POI_THEMES[theme];
  const b = SPRITE.badge;
  const r = SPRITE.ring;
  const list = POI_RULES.map((rule) => {
    const colours = poi.categories[rule.category];
    const body = glyphBody(rule.glyph);
    const s = SPRITE.glyphScale;
    return {
      id: poiImageId(rule.icon),
      width: b,
      height: b,
      svg: (x, y) =>
        `<g transform="translate(${x} ${y})">` +
        `<rect width="${b}" height="${b}" rx="${SPRITE.radius + r}" fill="${esc(poi.ring)}"/>` +
        `<rect x="${r}" y="${r}" width="${b - 2 * r}" height="${b - 2 * r}" rx="${SPRITE.radius}" fill="${esc(colours.badge)}"/>` +
        `<g transform="translate(${b / 2} ${b / 2}) scale(${s}) translate(-12 -12)" color="${esc(poi.glyph)}" style="color:${esc(poi.glyph)}">${body}</g>` +
        `</g>`,
      meta: {},
    };
  });
  const sh = SPRITE.shield;
  for (const [kind, id] of Object.entries(SHIELD_IMAGES)) {
    const c = SHIELD_THEMES[theme][kind];
    list.push({
      id,
      width: sh.width,
      height: sh.height,
      svg: (x, y) =>
        `<rect x="${x + 0.5}" y="${y + 0.5}" width="${sh.width - 1}" height="${sh.height - 1}" rx="${sh.radius}" fill="${esc(c.fill)}" stroke="${esc(c.border)}" stroke-width="1"/>`,
      // Stretchable: the corners stay, the middle grows with the text (icon-text-fit).
      meta: {
        stretchX: [[sh.radius + 2, sh.width - sh.radius - 2]],
        stretchY: [[sh.radius + 1, sh.height - sh.radius - 1]],
        content: [sh.radius, 3, sh.width - sh.radius, sh.height - 3],
      },
    });
  }
  return list;
}

/** Row-major grid packing (all images are about the same size). */
function pack(list) {
  const cell = Math.max(...list.map((i) => Math.max(i.width, i.height))) + GAP;
  const placed = list.map((img, n) => ({ ...img, x: (n % COLUMNS) * cell, y: Math.floor(n / COLUMNS) * cell }));
  const width = Math.min(list.length, COLUMNS) * cell - GAP;
  const height = Math.ceil(list.length / COLUMNS) * cell - GAP;
  return { placed, width, height };
}

const scaleMeta = (meta, k) =>
  Object.fromEntries(Object.entries(meta).map(([key, v]) => [key, JSON.parse(JSON.stringify(v), (_, n) => (typeof n === 'number' ? n * k : n))]));

const { chromium } = loadPlaywright();
const browser = await chromium.launch();
const report = [];
try {
  for (const theme of Object.keys(POI_THEMES)) {
    const { placed, width, height } = pack(images(theme));
    const svg =
      `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">` +
      placed.map((i) => i.svg(i.x, i.y)).join('') +
      `</svg>`;
    for (const ratio of [1, 2]) {
      const page = await browser.newPage({ deviceScaleFactor: ratio, viewport: { width, height } });
      await page.setContent(
        `<!doctype html><html><head><style>html,body{margin:0;background:transparent}svg{display:block}</style></head><body>${svg}</body></html>`,
      );
      const png = await page.screenshot({ omitBackground: true, clip: { x: 0, y: 0, width, height } });
      await page.close();
      if (png.length > MAX_BYTES) throw new Error(`${theme}@${ratio}x sprite is ${png.length} B (> ${MAX_BYTES})`);
      const index = {};
      for (const i of placed) {
        index[i.id] = {
          x: i.x * ratio,
          y: i.y * ratio,
          width: i.width * ratio,
          height: i.height * ratio,
          pixelRatio: ratio,
          ...scaleMeta(i.meta, ratio),
        };
      }
      const base = `orbit-${theme}${ratio === 2 ? '@2x' : ''}`;
      for (const dir of outDirs) {
        mkdirSync(dir, { recursive: true });
        writeFileSync(join(dir, `${base}.png`), png);
        writeFileSync(join(dir, `${base}.json`), JSON.stringify(index, null, 1) + '\n');
      }
      report.push(`${base}.png ${width * ratio}×${height * ratio} ${(png.length / 1024).toFixed(1)} KB, ${placed.length} images`);
    }
  }
} finally {
  await browser.close();
}
console.log(`export-sprites: wrote to ${outDirs.join(', ')}\n  ${report.join('\n  ')}`);
