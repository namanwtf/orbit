# Orbit documentation

| Page | What it covers |
| --- | --- |
| [Strategy](strategy.md) | Where Organic Maps, CoMaps, OsmAnd, Waypoint and Amap stand, Orbit's bets and measurable targets |
| [Roadmap](roadmap.md) | Milestones, exit criteria and priorities |
| [Architecture](architecture.md) | Apps, shared Kotlin packages, pack builder, optional servers, data flow, on-device routing, travel modes, positioning, places and map links, region downloads, About and licences, CI workflows and emulator scenarios |
| [Privacy charter](privacy-charter.md) | Binding privacy commitments and every network call the app makes |
| [Battery benchmark](battery-benchmark.md) | Reproducible battery measurement against Organic Maps |
| [Battery approach](battery.md) | Frame, GPS, sensor and screen-off budgets in the web and Android code, and the CI idle-frame check |
| [Accessibility](accessibility.md) | TalkBack, touch targets, large text, contrast and reduce motion in the Android app; how to test, known gaps |
| [Data sources](data-sources.md) | Open data and software used, licences, attribution, boundaries, what the About screen credits |
| [Self-hosting a pack mirror](self-hosting-mirrors.md) | Stand up a static mirror/CDN of the region packs; the `origin`/`mirrors` manifest fields, the file tree to serve, cache policy |
| [Releasing](releasing.md) | Builds and where they come from, versioning, signing, release test builds, reproducible builds, F-Droid, release checklist |
| [F-Droid](fdroid/README.md) | Store listing, the tracker scan and reproducible build check CI runs on every build, the draft build recipe, and what still blocks inclusion |
| [Roadmap](ROADMAP.md) | How Orbit wins: compete with the OSM apps and do better, through Amap/Google-grade UX; the three pillars (design, battery, privacy), the big workstreams and phases |
| [Competitor UX research](competitor-ux-research.md) | Premium ideas from Amap, Google, Organic Maps, OsmAnd, Waze and Petal, with MapLibre/Compose plans; China/India specifics; licence traps |
| [How the other apps work](competitor-architecture.md) | Organic Maps, OsmAnd and Waypoint read from their source: world map, region catalogue, downloads, updates, routing, privacy, battery; what Orbit takes from each |
| [Amap UX study](amap-ux-study.md) | Navigation UX patterns and which ones Orbit has |
| [Brand](brand/README.md) | Name, tagline, logo files, colours, social image, how to use them, and the rule about other apps' marks |

Per-area READMEs: [web prototype](../apps/web/README.md) ·
[pack builder](../infra/README.md), and a `README.md` in each of
`apps/android`, `packages/search-core`, `packages/transit-core`,
`packages/guidance-core` and `infra/packs/transit`.
