#!/usr/bin/env node
/**
 * Exports the Orbit map styles from the web theme tokens (src/map/style.ts) as
 * plain MapLibre style JSON for the native apps, so the web and Android maps
 * can never drift apart:
 *
 *   node scripts/export-style.mjs [outDir]
 *
 * Default outDir: ../android/app/src/main/assets/styles. Writes
 *   orbit-night.json, orbit-day.json                 (with the vector basemap)
 *   orbit-night-nobasemap.json, orbit-day-nobasemap.json  (no pack installed)
 *
 * The app fills in the runtime values: sources.omt.url (pmtiles://file://…
 * of the downloaded region pack), glyphs (bundled asset:// glyphs or a
 * configured URL) and sprite (the bundled asset://sprites/orbit-<theme> sheet
 * from scripts/export-sprites.mjs). Placeholders are written here so the files
 * are valid. metadata["orbit:navigation-hidden-layers"] lists the layers the
 * app hides while navigating by car (all points of interest but fuel,
 * charging and parking).
 *
 * The native styles are exported with NATIVE_STYLE_OPTIONS ({ buildings3d:
 * true }): the 3D `building-3d` layer and the style's `light`, with the flat
 * `building` footprints kept but hidden, so the app can switch between them
 * in place (Android: the "3D buildings" setting, off in battery saver). The
 * web prototype keeps flat footprints (navStyle's default).
 *
 * Needs only Node >= 22.18 (built-in TypeScript type stripping); no packages.
 * Module hooks resolve the extensionless imports Vite allows and stub
 * import.meta.env, which only exists inside Vite.
 */
import { registerHooks } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const webRoot = resolve(here, '..');
const srcUrl = pathToFileURL(resolve(webRoot, 'src')).href;
const outDir = resolve(process.argv[2] ?? resolve(webRoot, '../android/app/src/main/assets/styles'));

export const PMTILES_PLACEHOLDER = 'pmtiles://file:///orbit/pack.pmtiles';
export const GLYPHS_PLACEHOLDER = 'asset://glyphs/{fontstack}/{range}.pbf';
export const spritePlaceholder = (theme) => `asset://sprites/orbit-${theme}`;

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier.startsWith('.') && context.parentURL?.startsWith(srcUrl) && !/\.[cm]?[jt]sx?$|\.json$/.test(specifier)) {
      return nextResolve(`${specifier}.ts`, context);
    }
    return nextResolve(specifier, context);
  },
  load(url, context, nextLoad) {
    const result = nextLoad(url, context);
    if (url.startsWith(srcUrl) && url.endsWith('.ts') && result.source) {
      const text = String(result.source).replaceAll('import.meta.env', '({})');
      return { ...result, source: text };
    }
    return result;
  },
});

const { navStyle, PALETTES, NAV_HIDDEN_LAYERS, NATIVE_STYLE_OPTIONS } = await import(pathToFileURL(resolve(webRoot, 'src/map/style.ts')).href);

mkdirSync(outDir, { recursive: true });
const written = [];
for (const theme of Object.keys(PALETTES)) {
  for (const withBasemap of [true, false]) {
    const style = navStyle(withBasemap, theme, undefined, NATIVE_STYLE_OPTIONS);
    style.glyphs = GLYPHS_PLACEHOLDER;
    if (style.sources.omt) style.sources.omt.url = PMTILES_PLACEHOLDER;
    if (style.sprite) style.sprite = spritePlaceholder(theme);
    style.metadata = {
      'orbit:source': 'apps/web/scripts/export-style.mjs from apps/web/src/map/style.ts',
      'orbit:theme': theme,
      'orbit:palette': PALETTES[theme],
      ...(withBasemap ? { 'orbit:navigation-hidden-layers': NAV_HIDDEN_LAYERS } : {}),
    };
    const name = `orbit-${theme}${withBasemap ? '' : '-nobasemap'}.json`;
    writeFileSync(resolve(outDir, name), JSON.stringify(style, null, 1) + '\n');
    written.push(name);
  }
}
console.log(`export-style: wrote ${written.join(', ')} to ${outDir}`);
