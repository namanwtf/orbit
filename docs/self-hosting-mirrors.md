# Self-hosting a region-pack mirror

The Orbit apps download offline region packs from one manifest, `packs.json`,
published with the packs as GitHub release assets. Everything in that manifest
is plain static files with stable, content-addressed names, so anyone can stand
up a **mirror**: a static copy of the packs served from their own host or CDN.
A mirror helps when you want packs served close to your users, off GitHub, from
a network you control, or simply with your own bandwidth and caching.

This page is the operator how-to. The manifest side of it — the `origin` and
`mirrors` fields and the tooling — lives in `infra/scripts/packs_manifest.py`
(its module docstring is the authoritative contract); this page explains how to
build and run a mirror and how the apps use one. No app change is needed to
serve a mirror; an app that prefers one reads the same `mirrors` field.

## What the manifest says

`packs.json` may carry two optional top-level fields (both added without a
version bump — an app that does not know them ignores them and downloads from
GitHub as before, so publishing them is backward-compatible):

```json
{
  "v": 2,
  "generated": "2027-01-01T02:41:00Z",
  "origin": "https://github.com/OWNER/REPO/releases/download/",
  "mirrors": [
    {"name": "Example CDN", "base_url": "https://packs.example.org/orbit/"},
    {"name": "Community EU", "base_url": "https://eu.mirror.example.net/orbit-packs/"}
  ],
  "regions": [ … ]
}
```

- **`origin`** is the base URL every file `url` in the manifest is published
  under (the GitHub release download base). When it is present, *every* file
  and copy URL in the manifest starts with it — that is the invariant that lets
  a mirror serve the whole manifest from one base.
- **`mirrors`** is a list of alternative bases, each a byte-for-byte copy of
  everything under `origin`. Each has a `name` (shown to people choosing a
  mirror) and a `base_url` that ends in `/`.

To find a file on a mirror, take its `url`, strip the `origin` prefix, and
prepend the mirror's `base_url`:

    origin  = https://github.com/OWNER/REPO/releases/download/
    file    = https://github.com/OWNER/REPO/releases/download/packs-latest/amsterdam-3fa2b1c4d5e6.pmtiles
    mirror  = https://packs.example.org/orbit/
    result  = https://packs.example.org/orbit/packs-latest/amsterdam-3fa2b1c4d5e6.pmtiles

`packs_manifest.py mirror_url()` is exactly this function. An app downloads the
mirror copy and verifies the same bytes and SHA-256 it always checks; on any
failure it falls back to the next mirror and finally to `origin`, so a stale or
broken mirror can never install a wrong file.

## What a mirror must serve

A mirror is a copy of the release download tree under `origin`. For the default
single-release layout that is one folder:

```
<base>/packs-latest/packs.json           # the manifest (mutable)
<base>/packs-latest/packs.json.gz        # gzip copy of the manifest
<base>/packs-latest/region-index.json    # compact offline index the apps bundle
<base>/packs-latest/<id>-<sha12>.pmtiles            # each region's map
<base>/packs-latest/<id>-<sha12>.pmtiles.pmd        # its weekly delta, when published
<base>/packs-latest/<id>-<sha12>-search-v2.bin.xz   # search index (xz copy)
<base>/packs-latest/<id>-<sha12>-valhalla.tar.gz    # routing (gzip copy)
…                                                   # features, transit, terrain, …
```

A whole-world build also publishes per-continent releases
(`packs-<continent>`, `packs-<continent>-<country>`); a mirror of the whole
world copies each of those folders under `<base>` too. Ask the published
manifest exactly which paths it references:

```bash
# Every file a mirror must hold, as paths below origin (one per line):
python3 -I infra/scripts/packs_manifest.py mirrors --manifest packs.json

# Or as full URLs on your mirror base (handy for a download/verify script):
python3 -I infra/scripts/packs_manifest.py mirrors --manifest packs.json \
  --base-url https://packs.example.org/orbit/
```

It prints a storage estimate (the manifest lists every file's size) on stderr.
Copy `packs.json`, `packs.json.gz` and `region-index.json` from each release as
well — those are not listed among the regions' files but sit in the same
folder.

## Keeping a mirror fresh

Region files have **content-addressed names** (`<id>-<sha12>.…`): a new build
of a region is a new file, never an overwrite, so mirroring is add-only and a
sync never races a reader. Only `packs.json`/`packs.json.gz`/`region-index.json`
change in place, and only they need re-fetching after each publish. A cron that
re-downloads the manifest and any newly referenced files is enough; old files a
new manifest no longer names can be pruned after a grace period (a phone that
read the old manifest may still fetch them), exactly as the GitHub release does.

## CDN cache policy

Because the region files are immutable, a mirror or CDN can cache them
aggressively while keeping the manifest fresh:

| Path | Cache |
| --- | --- |
| `*.pmtiles`, `*.pmd`, `*.tar.gz`, `*.bin.xz`, every `<id>-<sha12>…` asset | `Cache-Control: public, max-age=31536000, immutable` |
| `packs.json`, `packs.json.gz`, `region-index.json` | `Cache-Control: no-cache` (or a short max-age) — revalidate so new packs appear |

Serve the maps with **HTTP range-request** support (PMTiles reads archives by
range) and permissive **CORS** if a web client will read the mirror
(`Access-Control-Allow-Origin`, and expose/allow the `Range` headers). The
`infra/nginx/tiles.conf` `/packs/` location already lays a release folder out
this way for local testing; a production mirror is the same idea with the
immutable cache header above.

## Publishing a mirror in the manifest

Mirrors are recorded at manifest-assembly time. In CI, set the repository
variable `PACKS_MIRRORS` to one `Name=https://base/` per line; the *Region
packs* publish job writes them (and the `origin`) into `packs.json`:

```
Example CDN=https://packs.example.org/orbit/
Community EU=https://eu.mirror.example.net/orbit-packs/
```

Run the tool directly to assemble a manifest with mirrors yourself:

```bash
python3 -I infra/scripts/packs_manifest.py merge \
  --origin https://github.com/OWNER/REPO/releases/download/ \
  --mirror "Example CDN=https://packs.example.org/orbit/" \
  --out packs.json  <region entries…>
```

If any file URL is not under `--origin` (so a mirror could not serve every
file), `merge` prints a warning and writes neither field rather than fail — the
manifest then publishes exactly as it did before. `validate` enforces the
invariant for any manifest that declares `origin`.

You do not have to list a mirror in the manifest to run one: a person or a
downstream fork can point their own build at any mirror. Listing it just lets
the apps offer it.
