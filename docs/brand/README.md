# Orbit brand

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="orbit-logo-on-dark.svg">
    <img src="orbit-logo-on-light.svg" alt="Orbit logo: a blue orbit ring around a white dot on a dark rounded square, and the word Orbit" width="272">
  </picture>
</p>

The name, mark and colours of the Orbit app. Everything here is Orbit's own
artwork (Apache-2.0, like the rest of the repository); the wordmark is the
open-source Inter typeface (SIL OFL 1.1), converted to outlines.

## Name and tagline

- **Name:** Orbit. Written with a capital O, one word. The Android application
  id is `org.orbitmaps.app` (test builds: `org.orbitmaps.app.beta`).
- **Tagline:** *Maps that stay on your phone.*
- **Longer line:** *Worldwide offline maps and navigation. Private by design,
  built to go easy on the battery.*
- **Voice:** plain and specific. Say what the app does and what is not proven
  yet (there is no published battery benchmark, so the line says "built to",
  not "lightest"). No superlatives, no comparisons that cannot be checked.

## Files

| File | Use |
| --- | --- |
| [`orbit-mark.svg`](orbit-mark.svg) | The mark alone: the launcher icon's orbit ring and dot on the app's dark tile. Works on light and dark pages because the tile carries its own background |
| [`orbit-logo.svg`](orbit-logo.svg) | Mark and wordmark in one file. The wordmark follows the viewer's light or dark colour scheme (`prefers-color-scheme`) |
| [`orbit-logo-on-light.svg`](orbit-logo-on-light.svg) | Mark and wordmark with a dark wordmark, for white and light pages |
| [`orbit-logo-on-dark.svg`](orbit-logo-on-dark.svg) | Mark and wordmark with a light wordmark, for dark pages |
| [`social-preview.png`](social-preview.png) | 1280 × 640 repository social image: logo, tagline and three screenshots from the Android emulator test |
| [`architecture.svg`](architecture.svg) | The architecture diagram in the main README |

GitHub shows the social image only after it is uploaded by a repository
admin: **Settings → General → Social preview → Upload an image**
(`docs/brand/social-preview.png`). It cannot be set from a commit.

## Colours

The mark uses three colours from the app's own theme
(`apps/android/.../ui/theme/OrbitTheme.kt` and the launcher resources).

| Name | Hex | Where |
| --- | --- | --- |
| Night | `#0B0F17` | Launcher icon background, the logo tile |
| Orbit blue | `#3B82F6` | The orbit ring, route accent |
| Starlight | `#E5EDFF` | The dot, text on dark |
| Deep blue | `#2563EB` | Primary buttons (filled accent) |
| Ink | `#0F172A` | Text on light |
| Muted | `#94A3B8` (dark) · `#4B5869` (light) | Secondary text |
| Tile edge | `#2B3A55` | The 1 px rim that keeps the dark tile visible on a dark page |

Status colours in the app: danger `#EF4444`, warning `#F59E0B`, good `#22C55E`,
destination `#FB7185` (dark theme).

## Using the logo

- Keep clear space of at least half the tile's height around the logo.
- Do not stretch, rotate, recolour the ring or the dot, or add effects.
- Smallest sizes: the mark 16 px, the full logo 96 px wide.
- Pick the file that matches the page: `orbit-logo-on-light.svg` on white,
  `orbit-logo-on-dark.svg` on dark, or `orbit-logo.svg` where the page follows
  the system colour scheme.
- Forks and unofficial builds should not present themselves as the official
  Orbit app: use your own name and icon (the code licence does not grant rights
  to the name or logo beyond describing where the code comes from).

## Other people's marks

Orbit's name, mark, icons and screenshots are its own. Do **not** use another
app's name, logo, icon, screenshots or map style in this repository, in the
app, in store listings or in marketing: not Google, Apple, Amap, Organic Maps,
CoMaps, OsmAnd, Waypoint, Komoot or any other product. Mention them in text
where a comparison is needed and true, as the README does, and nothing more.
Map data credits (OpenStreetMap contributors, OpenMapTiles, OpenFreeMap and
the others in [data-sources.md](../data-sources.md)) are required attribution,
not branding, and stay visible wherever a map is shown.

## Screenshots in the repository

Every screenshot says what it is: a **phone** screenshot (a real device), an
**emulator** screenshot (the CI end-to-end test) or a **desktop preview**
(Orbit's map style or lane geometry rendered on a computer, not the app). Keep
that label in the caption when you reuse an image, and do not retouch it.
