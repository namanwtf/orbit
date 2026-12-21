# Pack download size: where the bytes are, and how to send fewer

A region download is one map (`<id>.pmtiles`), a place-search index, a small
features index and a routing extract (`<id>-valhalla.tar`). This page measures a
real region, shows which parts are already at their lossless floor, records what
the renderer can and cannot decode, and sets out the one change that still moves
the needle — sending only the tiles that changed when a region is rebuilt — with
the tested pipeline foundation that is already in the tree.

The rule throughout: **lossless only**. No coordinate precision is reduced, no
visible feature or label is dropped, no optional/add-on split is introduced. The
file a phone ends up with must be the file it would have downloaded whole.

## 1. Where the bytes are (Delhi-NCR, a representative region)

`slim_tiles.py stats` on a built Delhi-NCR map (35.0 MB):

| Layer | MB | share | notes |
| --- | --- | --- | --- |
| building | 20.65 | 59.0 % | almost all z14 |
| transportation | 9.72 | 27.8 % | z12–z14 |
| poi | 1.03 | 3.0 % | |
| landuse | 0.86 | 2.5 % | |
| transportation_name | 0.77 | 2.2 % | |
| landcover | 0.57 | 1.6 % | |
| water | 0.50 | 1.4 % | |
| everything else | < 1.6 | 4.5 % | waterway, flyover_deck, housenumber, place, boundary, … |

By zoom, z14 is 77 % of the map and z13 another 15 %. Breaking the two big
layers into geometry vs. attribute bytes (uncompressed tile payloads):

| Layer | geometry | tags + values + keys |
| --- | --- | --- |
| building | 28.80 MB (99.6 %) | 0.045 MB |
| transportation | 10.86 MB (87.7 %) | 0.43 MB |

So the map is **geometry**, not attributes. Attribute and layer pruning is
already done: `slim_tiles.py` (run by `build-pmtiles.sh`, `MAP_SLIM=features`)
keeps, per layer, only the attributes the exported Android styles read, drops
features no style filter can draw, drops symbol copies that fall in a
neighbour's buffer, and de-duplicates identical tile bodies. The building layer
is left with three attributes (`render_height`, `render_min_height`, `hide_3d`);
`poi`/`transportation`/`place`/… keep only `class`, `subclass`, `name*`, etc.
The attributes the app reads at tap time (`MapController.TAP_PROP_KEYS`,
`MapFeatureTap`, the flyover-deck `class`/`level`/`ramp`) are all either read by
a style expression or must be added to `MAP_SLIM_KEEP_KEYS` before pruning
harder — there is nothing material left to prune there anyway (< 2 % of the map).

### The whole download

| File | Amsterdam | how it travels |
| --- | --- | --- |
| map `.pmtiles` | 26.7 MB | **as-is** (not in `PACK_GZIP`/`PACK_XZ`) |
| routing `.tar` | 46.9 MB raw → **11.5 MB** xz | xz 9e, 8 MiB dict |
| search index | ~1.3 MB → ~0.4 MB | gzip / xz |
| features | ~0.3 MB → ~0.1 MB | gzip / xz |

Routing is the biggest raw file but already compresses ~75 % for download. The
map is the biggest *download* and is the subject of the rest of this page.

## 2. Why the map is not compressed for transport

The map is served as-is because its tile bodies are **already gzipped inside the
archive** (PMTiles `tile_comp = gzip`). Compressing the whole file again does
nothing — measured on Delhi-NCR:

| | bytes |
| --- | --- |
| map as-is | 35,006,044 |
| `gzip -9` of the map | 35,009,911 (larger) |
| `xz 9e` of the map | 35,007,836 (larger) |

The existing `xz`/`gzip` transport copies (`package-region.sh`) are defined to
decompress to the **exact** stored file, so they cannot help a file that is
already incompressible. This is correct and should stay.

## 3. Renderer codec support (what the inner tiles may be)

The map is read on device by MapLibre Native's PMTiles source
(`pmtiles://file://…`, see `MapStack`/`WorldBase`): the library itself seeks the
archive and decodes each tile. So the inner tile codec is constrained to what
MapLibre Native decodes, **not** to anything the app controls.

- **gzip / deflate** — supported; what the packs use today (`tile_comp = 2`).
- **none** — in the PMTiles spec; MVT with no inner compression.
- **brotli / zstd** — the PMTiles spec allows them, but MapLibre Native's
  vector-tile path decodes only gzip/deflate/none. Switching the inner codec to
  brotli or zstd would stop the map rendering. **Do not.** Keep gzip.

So there is no "smaller codec" win. `zopfli` (a slower DEFLATE encoder that still
produces standard gzip, decoded identically) was measured at **2.5 %** smaller
tiles for ~170× the CPU of `gzip -9`; not worth the pipeline cost for the map.

### The one structural lever on the map: `tile_comp = none` + whole-file xz

If the tile bodies were stored **uncompressed** and the whole archive were sent
as an `xz` copy, cross-tile redundancy compresses far better than per-tile gzip.
Measured on Delhi-NCR:

| | bytes |
| --- | --- |
| today: gzip tiles, sent as-is | 35,006,044 |
| tiles uncompressed, archive `xz` 9e / 8 MiB dict | **29,187,248 (−16.6 %)** |
| tiles uncompressed, archive `xz` 9e / 64 MiB dict | 28,923,268 (−17.4 %, exceeds phone memory budget) |

This is a real, lossless **download** win on the owner's biggest file, and it
also removes the per-tile inflate on device (decode is not slower). Its cost is
**on-device storage**: the stored archive grows from 35.0 MB to 47.5 MB (+36 %),
because the tiles are no longer compressed at rest.

Two ways to spend that trade-off, neither shippable without on-device work and
verification (so neither is enabled here):

1. **Store `tile_comp = none`.** Pipeline-only change: add a
   `MAP_TILE_COMPRESSION=none` path to `slim_tiles.py`/`build-pmtiles.sh`, allow
   `map` in `PACK_XZ`, and teach the post-slim steps (`open_buildings.py
   estimate`, `add-flyover-decks.sh`, `region_checks.py`) to read `none` tiles.
   −16.6 % download, +36 % storage. **Blocked on** confirming MapLibre Native
   13.8 renders a `tile_comp = none` archive on a real device (the app uses the
   Native renderer; the headless MapLibre GL JS harness is not sufficient proof).
2. **Re-gzip on unpack.** Ship the download as the uncompressed-tiles archive
   `xz` copy, and have `PackStore` rebuild the gzip-tiles archive while it
   unpacks (re-gzip each body, rewrite directories). −16.6 % download, **no**
   storage cost. Costs CPU once at install and needs new, tested `PackStore`
   code. This is the better long-term answer; it is a new transport codec beyond
   plain `xz` and belongs in its own change with device verification.

## 4. Smaller re-downloads: content-addressed deltas

The owner's recurring pain is re-downloading a region after it is rebuilt. A
PMTiles archive stores each distinct tile body once, and the pipeline writes
those bodies deterministically (gzip level 9, mtime 0). So between two builds of
the same region **with the same style rules**, unchanged bodies are byte-for-byte
identical and need not be sent again.

Measured with `pmtiles_delta.py` on real Delhi-NCR builds:

| Rebuild scenario | delta vs. full map |
| --- | --- |
| data refresh, same rules (newer OSM) | **1.08 MB vs 20.9 MB — 5.1 %** |
| identical rebuild | 0.08 % |
| a feature added across many tiles (e.g. flyover decks) | ~39 % |
| **style-rule / schema change** (e.g. a world re-roll) | ~85 % (≈ full; delta cannot help) |

A routine refresh re-download drops ~95 %. The only case a delta cannot help is
a change to the tile *schema* (the slim rules' hash, `orbit_slim.rules`), which
touches every tile — that is the "full world re-roll" case and is a one-off.

### The foundation that is in the tree

`infra/scripts/pmtiles_delta.py` (standard library only, unit-tested in
`test_pmtiles_delta.py`) implements the lossless core:

- `diff OLD NEW OUT.pmd` — walks NEW's data section in file order and emits, per
  byte, `COPY(off,len)` when the body is already in OLD (matched by SHA-256) or
  `LITERAL(bytes)` otherwise; the header, root directory, metadata and leaf
  directories travel verbatim. Records OLD's and NEW's SHA-256.
- `apply OLD DELTA OUT` — rebuilds NEW **byte for byte**, refuses unless OLD
  matches the recorded base SHA-256 and the result matches NEW's SHA-256, and
  leaves no file on any malformed/truncated/tampered delta.
- `size OLD NEW` — reports the delta size (for CI / measurement).

It is codec- and tile-type-blind: bodies are copied or carried as the opaque
bytes the archive already holds, so the map and its rendering are unchanged.

### The publish side, shipped

The publish half is wired up (the store half — applying the delta on the phone —
is a sibling change, below).

**Manifest schema.** When a rebuilt region is published and a previous published
map exists, the map's manifest file may carry a `"delta"` object alongside its
`"xz"`/`"gzip"` copies, *only* on the `map` kind:

    "map": {
      "name": "delhi-ncr.pmtiles", "bytes": <new map bytes>, "sha256": "<new full sha256>",
      "delta": {
        "name": "delhi-ncr.pmtiles.pmd",
        "bytes": <delta bytes>, "sha256": "<delta sha256>",
        "base": "<old full sha256 — the map this delta rebuilds from>",
        "url": "<absolute URL, added by the content-name upload step>"
      }
    }

The delta's `name` is the map's name plus `.pmd` (`PMD_SUFFIX`), and `base` is
the full SHA-256 of the one previous map it applies to (no chains). `name`,
`bytes` and `sha256` describe the delta blob, which a phone verifies on
download. The publish job uploads it as `<id>-<sha12>.pmtiles.pmd` and fills its
`url`, exactly as for the `.gz`/`.xz` copies. Older apps ignore the unknown
`"delta"` key and download the full map (always published) as today, so this is
forward-compatible.

**Worthwhileness gate.** A delta is published only when its size is below
`DELTA_MAX_FRACTION` (0.70) of the new map. A schema/style change (the
`orbit_slim.rules` hash) touches every tile, so its delta is ≈ the whole map and
none is emitted — the full-world re-roll simply downloads the map as before.

**How it is produced.** `packs_manifest.py entry --delta-base <previous map>`
runs the byte-exact `pmtiles_delta.py diff` against the map built now and, when
worthwhile, writes `<id>.pmtiles.pmd` and adds the `"delta"` entry. It never
fails the build: a missing base, a diff error or a not-worthwhile delta logs a
note and adds nothing. `packs_manifest.py validate` checks a `"delta"` only on
`map` (name, bytes, SHA-256 and a 64-hex `base`) and, with `--files-dir`, the
blob's size and SHA-256 (not a full apply — too heavy for CI).

The publish workflow turns this on with `PACK_DELTAS` (the `deltas`
`workflow_dispatch` input, default true). When set, `publish-packs.sh` fetches a
rebuilt region's *current* published map and passes it as `--delta-base`; the
download happens only for regions already in the published `packs.json`, and any
failure falls back to publishing the full map. Unset, no previous map is fetched
and no delta is published.

**Store side (the sibling change).** When an update's map has a `"delta"` whose
`base` equals the SHA-256 of the map already on the phone, the store downloads
the small `.pmd` (resume/cap/verify like the other copies), applies it against
the stored map to rebuild the new one, and verifies the result's SHA-256 against
the manifest before swapping it in (`storedName` already gives each version its
own filename, so the apply writes a new file and the old one is replaced
atomically). Any failure — delta absent, base mismatch, apply or verify fails —
falls back to the full fetch path (`xz` → `gzip` → plain map); a half-map is
never kept. That apply path runs on the phone and so is verified by device
testing in its own change.

## Summary

- The map is **geometry-dominated and already at its lossless floor**: attributes
  and dead features are pruned, bodies are gzipped and de-duplicated, and the
  file is incompressible for transport.
- The inner codec must stay **gzip** (brotli/zstd would not render); `zopfli`
  buys 2.5 % for ~170× CPU.
- Storing tiles uncompressed and `xz`-ing the archive is **−16.6 %** download but
  **+36 %** storage, and needs on-device work/verification — designed above, not
  shipped.
- **Content-addressed deltas** cut a routine re-download ~95 %; the lossless,
  byte-exact foundation (`pmtiles_delta.py`) is in the tree and tested. The
  publish side ships — a rebuilt region gets a `"delta"` map entry under a 0.70
  worthwhileness gate, behind `PACK_DELTAS` — and the on-device apply is the
  sibling store-side change.
