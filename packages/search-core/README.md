# search-core

Offline place search for Orbit region packs: typos, abbreviations, any
script. A plain Kotlin/JVM library (no Android dependencies, no runtime
dependencies beyond the Kotlin standard library, no network) that the
Android app — and any JVM tool — can use over the pack search index.

```kotlin
val index = SearchIndex.Builder()
    .addJson(File("amsterdam-search.json").reader())   // one or more packs
    .addJson(File("delhi-ncr-search.json").reader())
    .build()

index.search("amsterdm centraal", near = LngLat(4.8952, 52.3702), limit = 8)
// → [SearchHit(name=Amsterdam Central Station, kind=station, distanceM=…, …), …]
```

`search` is meant to run on every keystroke; it is synchronized and reuses
its buffers, so call it from one background thread.

## Index format (pack contract)

Each region pack ships `<region>-search.json` (built by
`infra/scripts/build_search_index.py`, served as `infra/data/search/<region>.json`
during development):

```json
{"v":2,"region":"delhi-ncr","attribution":"© OpenStreetMap contributors (ODbL)",
 "items":[["New Delhi","city",77.20901,28.6139,100],
          ["नई दिल्ली","city",77.20901,28.6139,100,"Nai Dilli"], …]}
```

| element | meaning |
| --- | --- |
| 0 `name` | the name as mapped |
| 1 `kind` | `city area station metro airport landmark park hospital education mall hotel food fuel worship office stop amenity shop road` |
| 2, 3 `lon`, `lat` | WGS84, 5 decimals (~1 m) |
| 4 `rank` | importance 25–100 (city 100 … shop 25); a well-known temple, landmark, park, hospital… (its own Wikidata item and Wikipedia article) up to 88, above a metro station's 85 |
| 5 `latin` *(v2, optional)* | Latin transliteration when the name is Cyrillic, Greek or Devanagari |

Version 2 is backward compatible: clients that read `[name,kind,lon,lat,rank]`
(apps/web) ignore the sixth element. v1 files (five elements) load unchanged.
Version 3 may add a last element, an object of place details (phone, hours,
website…), and address entries of kind `address`; search-core reads only the
sixth element when it is a string (the Latin form) and ignores anything else,
so v3 files load unchanged. The Android app reads the details (search/PlaceExtra).

**Name variants.** A place's other names — `name` (when `name:en` is the main
name), `name:<lang>` for languages common in the region (≥ 5 % of named
features, e.g. `hi`, `ur` around Delhi), `alt_name`, `old_name`, `short_name`,
`official_name`, `int_name`, `loc_name`, and for important places (rank ≥ 70)
up to 16 other `name:<lang>` tags — are written as **extra items with the same
kind and coordinates**, right after the main item. This library groups items
by (region, kind, lon, lat) into one place, shows the first (main) name and
reports the variant that matched in `SearchHit.matchedName`
("gurgaon" → *Gurugram*, matched *Gurgaon*). Clients that do not group simply
see the variants as more rows.

## Algorithm

1. **Normalize** names and queries the same way (`TextNormalizer`):
   transliterate Cyrillic, Greek and Devanagari to Latin
   (`translit.tsv`, see below), lower case, NFKD and drop the combining marks
   of Latin, Greek and Cyrillic letters (é → e; also Devanagari, Arabic and
   Hebrew, whose marks are transliterated or optional), fold letters NFKD keeps
   (ß → ss, æ → ae, ø → o, ł → l…), drop
   apostrophes (King's → kings), every other non-letter/digit becomes a space,
   and letters split from digits (sector18 → sector 18). Other scripts (CJK,
   Arabic, Thai…) keep their letters, so exact and prefix matching work there,
   and their marks: Japanese voicing marks (ハ/バ/パ, composed back into one
   kana), Thai and Indic vowel signs tell words apart. The pack index stores
   names as mapped, so this runs on the device and applies to every pack.
2. **Index words.** Every distinct word goes into one sorted vocabulary with a
   posting list of entries. Extra words per entry (counted at 0.9×):
   abbreviation expansions (`St` → street/saint/sankt/sint, `Rd` → road,
   `Str.` → strasse, `Pl.` → place/platz/plaza/plein, `Sq` → square,
   `Sec` → sector, `Stn` → station, `Intl` → international, `Hbf`,
   `Blvd`, `Ave`/`Av`/`Avda`, …, see `Lexicon.kt`), spelling variants
   (centre/center), compound parts (`Vondelpark` → vondel + park,
   `Anne Frankstraat` → frank + straat, `-nagar`, `-pur`, `-gracht`, …),
   initials for multi-word names of rank ≥ 60 (`IGI…`, `CP`), single letters
   in a row as one word (`R. K. Puram` → rk, `A.I.I.M.S.` → aiims), spellings
   from `lexicon.tsv` (gurudwara/gurdwara, mandir/temple, 1/i, 2/ii…), and the
   words of the v2 Latin form.
3. **Match each query token** against the vocabulary, best quality first:
   exact (1.0) · abbreviation/synonym expansion (0.95) · prefix by binary
   search (0.75–0.95 for the word being typed, 0.6–0.8 for earlier words) ·
   phonetic skeleton (0.8; folds chowk/chauk, rajeev/rajiv, sloterdijk/sloterdyk,
   delhi/dilli within one edit) · **bounded Damerau-Levenshtein** (insert,
   delete, substitute, swap): 0 edits up to 3 letters, 1 edit for 4–7,
   2 edits from 8, computed against the whole word (0.7 / 0.55) and against
   its best prefix (0.6 / 0.45) so a half-typed word with a typo still
   matches; one wrong letter costs less in a long word (0.7 → 0.85 from
   5 to 10 letters: "akshardam" is nearly *Akshardham*). A letter-set filter and early row cut-off keep the vocabulary
   scan cheap; token results are cached between keystrokes.
4. **Combine.** An entry's match score is the mean of its best per-token
   qualities. Every token must match, except: generic words (street, sq,
   station, park, …) only cost score when missing ("dam sq" still finds
   *Dam*); queries of 3+ tokens may miss one ("sec 18 noida" → *Sector 18*);
   words that name a kind (station, metro, airport, temple, mall…) match places
   of that kind ("amstel station" → the station *Amsterdam Amstel*).
5. **Other forms of the query** are scored too, each a little lower, and a
   place keeps its best: short forms spelt out from `lexicon.tsv` ("cp" →
   connaught place, "nsp", "igi", "gk 1"; a brand's other name, "reliance
   smart" → smart bazaar); a rare word split into index words
   ("cyberhub" → cyber hub, while typing "cyberh" → cyber h…; every part must
   match; "mallofindia" → mall of india, a joining word in the middle); two
   words joined ("select city walk" → citywalk).
6. **Rank.** `score = 1000 × (match + whole-name bonus − penalties) + 2 × rank
   − distance cost`. Whole-name equality +0.25; every query word and every
   word of the name matched +0.2 (words that say what the place is, like
   *Gurdwara* of a place of worship, need not be typed: "bangla sahib" →
   *Gurdwara Bangla Sahib*, not *Bangla Sahib Road*); equality without spaces
   +0.2; whole-name prefix +0.1; −0.02 per unmatched name word (max −0.1;
   of names joined by " / " the shortest counts: *Fortis Memorial Research
   Institute / Fortis Vivekanand Hospital*);
   −0.03 for a match through another script's variant; −0.04 for a bus stop
   when no stop was asked for. The distance cost is
   `60 × ln(1 + km) × importance` (importance 1, down to 0.5 from rank 40 to
   100): 1 km costs as much as the next 2 and the 4 after them, and a city or
   famous landmark is worth showing from further away than a shop. A single
   word that begins the names of three or more places within 3 km ("amrapali"
   among one builder's societies) counts as their whole name, unless it names
   a town or area.
7. **Categories** (`lexicon.tsv`): a query that is a category ("petrol pump",
   "atm near me", "hospital", "chemist") lists that category's places nearest
   first (weight 110 per ln km); a name with a category ("hp petrol pump",
   "apollo pharmacy") lists the category's places with that name. Words that
   only say "near here" (near, nearby, nearest, me, paas…) are dropped.
8. **Around a named place.** When the last one to three words name a city,
   area, station, landmark, mall… well (every word spelt right) and that place
   does not carry the other words, those are also searched within 20 km of a
   city, 5 km of an area, 3 km of anything else, nearness to it weighing 200
   per ln km ("mcdonalds sector 18", "sector 29 gurgaon", "hanuman mandir cp").
   A city or area named first says where the rest is, unless the last words
   name a city ("gurugram sector 29", "noida 201301", "gn india expo mart";
   but "sector 18 noida", and "gk 1": a short number is part of the name);
   then any name in it counts. Failing that, and when no place has all the
   words, the first words may name the place ("cyber hub starbucks"), and then
   the rest must be a whole name. Not when the query is a place's exact name
   ("amsterdam zuid").
9. **Collapse** the best entries to places (variants of one place, overlapping
   packs) and same-name/same-kind pieces within 2 km (a road split into ways);
   within 300 m also the same name but for a ", Town" qualifier (*Ambience
   Mall* and *Ambience Mall, Gurugram*), initials and full name (*JIIT*), or a
   place and a part of it named after it (*Logix Cyber Park Blcok -B* under
   *Logix Cyber Park*).
   A metro station or stop comes right after a hospital, campus, landmark,
   mall, park, temple or airport within 1 km that the query names as fully
   ("aiims delhi": the institute, then *A.I.I.M.S.*), unless the query asks
   for a station ("aiims metro").

**Transliteration** (`src/main/resources/org/orbitmaps/search/translit.tsv`):
Orbit's own table, shared with the Python index builder, which has the same
algorithm (`build_search_index.py --self-test` and `TransliteratorTest` check
the same `translit-cases.tsv`). Longest-match substitution for Cyrillic
(Russian, Ukrainian, Belarusian, Serbian, Macedonian, Kazakh basics) and Greek;
Devanagari with inherent vowels, matras, virama, nukta forms, Hindi schwa
deletion (नगर → nagar, कमला → kamla, दिल्ली → dilli), anusvara as m/n and
-गांव → -gaon. Readings follow what people type (no diacritics), not a
scholarly standard. More scripts are a later milestone; a simple alphabet is a
table change.

## Benchmark

`benchmark/queries.json` is the public query set: query, origin, and names of
which one must be in the top 3 (a hit's matched variant counts; "starts with"
counts, so *Humayun's Tomb* accepts *Humayun's Tomb Complex*). It covers
typos, abbreviations, compounds, transliteration, Devanagari/Cyrillic/Greek/CJK
input, old and official names and acronyms, for Amsterdam, Delhi NCR and a
committed worldwide fixture (Berlin, Moscow, Kyiv, Athens, New York, London,
Paris, São Paulo, Mexico City, Nairobi, Tokyo, Mumbai, Sydney, Kathmandu).
Queries tagged `holdout` were written before looking at the data and were
not used for tuning.

```sh
./gradlew test                       # fixture always; real packs when built
REGION=amsterdam ../../infra/scripts/build-search-index.sh   # real indexes → infra/data/search
./gradlew test -Porbit.searchData=/path/to/search -Porbit.minHitRate=0.9
./gradlew test --tests '*QueryProbe*' -Porbit.query="dam sq|rijksmusem" -Porbit.near=4.8952,52.3702
```

**Delhi NCR benchmark** (`benchmark/delhi-ncr.json`, `NcrBenchmarkTest`):
378 queries people in Greater Noida West, Noida, Gurgaon and Delhi type, each
from an origin (Greater Noida West, Noida Sector 62, Noida Sector 150, Cyber
City, Connaught Place, Noida Sector 18), in groups: exact, prefix, compound,
typo, abbreviation, Hindi/Hinglish, address (sectors, PIN codes), metro,
category, brand, locality, society. Each is typed key by key and scored by the
position of the first expected place (hit@1, hit@3, hit@10). Every expected
place is in the index of its date (November 2026 for the first 154, December
2026 for the 224 from Greater Noida West and Noida Sector 62); the 62
`holdout` queries (28 + 34) were written before looking at the results.

```sh
./gradlew test --tests '*NcrBenchmark*' -Porbit.ncrIndex=/path/to/delhi-ncr-search.json.gz
```

| 2026-12-06, desktop JVM | hit@1 | hit@3 | hit@10 | keystroke p95 |
| --- | --- | --- | --- | --- |
| before (matching of 2026-11-28) | 63.6 % | 73.4 % | 77.3 % | 1.2 ms |
| now | 97.4 % | 100 % | 100 % | 1.2 ms |
| holdout, before | 53.6 % | 67.9 % | 67.9 % | |
| holdout, now | 92.9 % | 100 % | 100 % | |
| index with well-known ranks | 99.4 % | 100 % | 100 % | 1.1 ms |
| holdout, well-known ranks | 96.4 % | 100 % | 100 % | |

*Akshardham* and *Jama Masjid* used to lose to the metro stations named after
them; the index builder now ranks a place with its own Wikidata item and
Wikipedia article above a station (rank above). The one hit@1 miss left is
"apollo hospital" (the expected one comes second).
With the default 30,000 Overture places: 98.7 % / 100 % / 100 %
(infra/README.md, "Overture places").

Greater Noida West and Noida sweep (2026-12-06, OSM of 2026-12-04, all 373
queries, index built by this branch's builder unless "before"):

| | hit@1 | hit@3 | hit@10 | entries | gzip |
| --- | --- | --- | --- | --- | --- |
| before (OSM only) | 91.2 % | 94.6 % | 95.7 % | 71,723 | 1.17 MB |
| now (OSM only) | 97.9 % | 99.5 % | 99.5 % | 69,535 | 1.16 MB |
| before, with Overture | 92.0 % | 94.6 % | 95.7 % | 102,212 | 2.50 MB |
| now, with Overture | 97.6 % | 99.5 % | 99.5 % | 100,037 | 2.50 MB |
| holdout (59), before / now, OSM only | 91.5 % / 93.2 % | 96.6 % / 98.3 % | | | |

What changed: named junctions ("Ek Murti Chowk"), markets, gyms, campus
grounds, nature reserves, hostels, named service roads and flyovers are
indexed; a PIN code carried by three or more places finds its area; a closed
way is indexed once (its area), not also at a corner of its outline; acronyms
of three or more letters stand for the whole name ("gbu", "jiit"); a name
qualified after a comma ("Yatharth Hospital, Gautam Buddha Nagar") is equal to
the query of its first part; "Humayun's" also matches "humayun"; bank short
names ("sbi", "hdfc"), "gnw", "kp", "t3" and Hinglish words ("kahan hai",
"dawai ki dukan") are in the lexicon, with new categories (market, salon, PG,
bakery, sweet shop, dentist). Places OSM does not have (Kisan Chowk, Gaur
Chowk, Bisrakh, Panchsheel Greens, Galaxy Plaza; Indirapuram has a node
without a place tag) cannot be found offline from OSM alone.

Leftovers (2026-12-07, OSM of 2026-12-04, all 378 queries; "engine only" is
this engine on the index of the sweep above, "now" an index from this builder):

| | hit@1 | hit@3 | hit@10 | keystroke p95 |
| --- | --- | --- | --- | --- |
| before (OSM only) | 97.1 % | 99.5 % | 99.5 % | 1.2 ms |
| engine only (OSM only) | 98.7 % | 99.7 % | 99.7 % | 1.6 ms |
| now (OSM only) | 99.2 % | 99.7 % | 99.7 % | 1.6 ms |
| before, with Overture | 97.1 % | 99.5 % | 99.5 % | 2.0 ms |
| engine only, with Overture | 97.9 % | 99.5 % | 99.5 % | 2.2 ms |
| now, with Overture | 98.9 % | 99.7 % | 99.7 % | 1.8 ms |
| holdout (62), before / now, OSM only | 91.9 % / 98.4 % | 98.4 % / 100 % | | |

"aiims delhi" finds the institute before the metro station at its gate;
"amrapali" the societies around Greater Noida West; "fortis gurgaon" the
Fortis Memorial Research Institute; "reliance smart" the Smart Bazaar stores
it is now called. The builder adds sectors that addresses name but OSM has no
place for ("sector 63 noida"), and an Overture listing put kilometres from its
mall or hospital is merged into it (infra/README.md). The keystroke p95 moves
by ±0.4 ms between runs of one build on this machine. Left: "indirapuram" (no
place in OSM), "apollo hospital", "yatharth" (#3) and, with Overture,
"medanta medi".

**India benchmark** (`benchmark/india.json`, `IndiaBenchmarkTest`): 164
everyday Noida and Delhi NCR queries in ten groups of at least 4: sector
addresses, block and house numbers ("H-169 Sector 63", "h33 sec 27"), metro
stations, malls and landmarks, business and IT parks, hospitals and colleges,
Hindi in Devanagari and in Latin letters, abbreviations, PIN codes, and typos
or missing spaces. Each expected place was checked against the published
Delhi NCR index of December 2026; an expectation may also give a kind, a
point and a radius, or a word the name contains. It runs with the Delhi NCR
benchmark (same index property; `-Porbit.indiaMinHit3` sets a pass mark).

```sh
./gradlew test --tests '*IndiaBenchmark*' -Porbit.ncrIndex=/path/to/delhi-ncr-search.json.gz
```

| 2026-12-08, desktop JVM | hit@1 | hit@3 | hit@10 | keystroke p95 |
| --- | --- | --- | --- | --- |
| before (published index) | 90.9 % | 94.5 % | 96.3 % | 3.2 ms |
| engine only (published index) | 94.5 % | 98.8 % | 99.4 % | 2.4 ms |
| now (index from this builder) | 97.6 % | 98.8 % | 99.4 % | 2.8 ms |

The Delhi NCR benchmark stays at 98.9 % / 99.7 % / 99.7 % on both indexes.
What changed: a town or area named first says where the rest is ("gurugram
sector 29", "noida 201301", "noida sez"); "gn", "jln" and "sez" are spelt
out; "mallofindia" splits around "of"; "block" is a word a name may leave
out ("h block sector 63" finds *H 150, Sector 63*); the blocks of a campus
fold under it, so "logix" shows the mall too. The builder adds the sectors
that places' names and address lines name, Overture listings included
("sector 104 noida"), when most places around agree, and lists a
residential area named like a sector ("Sector 12", how much of Noida is
mapped) as an area, so a nearby Noida sector beats a far one of another
town. Left: "DU north campus" (the area *North Campus* has no "du" in its
name, and the university's places come first), "c block sector 62" (#4),
"h block sector 63" (#2), "logix" (#3).

Results on 2026-11-28 (desktop JVM, OSM data of November 2026):

| set | top-3 | p95 per keystroke |
| --- | --- | --- |
| fixture, 55 queries | 100 % | 0.1 ms |
| Amsterdam + Delhi NCR, 85 queries (36 holdout) | 95.3 % (holdout 32/36) | ≈3 ms (both packs loaded, 67k entries) |
| same, with the extraction fix below | 100 % | ≈3 ms (76k entries) |
| latency at 100k entries (real + synthetic) | — | 4–5 ms, index build 0.8–1 s, ~30 MB heap |

The four remaining misses are places the current extraction drops:
`infra/scripts/build-search-index.sh` passes
`w/place,amenity,…,leisure,building=retail,building=office,building=commercial`
as one osmium expression, which osmium reads as "any of these keys equals
*retail*", so named **ways** with tourism/historic/amenity/shop/leisure
(Rijksmuseum, Dam Square, Begijnhof, India Gate, Red Fort, Lotus Temple…)
are missing, and relations lack `shop` (Select Citywalk). Splitting it into
`w/place,amenity,shop,tourism,historic,aeroway,leisure` and
`w/building=retail,office,commercial`, and adding `shop,historic` to the
relation line, gives the "extraction fix" row.

The default pass mark is 90 % (`-Porbit.minHitRate`), the milestone-4 exit
criterion; the 50 ms p95 target is asserted at 100k entries. Phones are
slower than a desktop JVM; the margin is deliberate.

## Using it from the Android app

Include the build (`includeBuild("../../packages/search-core")` in the app's
`settings.gradle.kts`) and depend on `org.orbitmaps:search-core`. Bytecode is
Java 17. Build the index off the main thread when packs change; a city pack
of ~30k entries builds in ~0.2 s on a desktop JVM and takes ~10 MB of heap.

Memory: entries are kept in primitive columns (`EntryTable`): names and
their normalized forms as UTF-8 in one byte buffer, split at the first
", " so that the tail an address shares with its street ("…, Linnaeusstraat,
Amsterdam") is stored once; kinds as byte codes, coordinates as int
millionths of a degree, regions as runs. Posting lists are one int array,
and a shared tail's words are posted once for the tail and expanded to its
entries while scoring. Per-search scratch arrays are allocated on the first
search. Amsterdam (793k entries, 755k of them addresses) builds in ~1.4 s
on a desktop JVM (first load in a fresh JVM; ~0.7 s once warm) and
keeps ~50 MB (~63 MB with the scratch arrays); it loads and answers queries
with `-Xmx80m` (it needed over 256 MB before). Delhi NCR (69k entries)
keeps ~9 MB. Once a pass has enough results, scoring skips every entry
that could not beat them even with the best bonus it could get, so a prefix
that touches 600k Amsterdam addresses ("am", "amsterd") takes ~20–30 ms
and the keystroke p95 on Amsterdam is ~16 ms.

Loading is one streaming pass that does as little per entry as it can:
plain-ASCII names skip transliteration and NFKD, the JSON reader takes plain
decimals and unescaped strings straight from its buffer, what a word adds
(expansions, compound parts, synonyms, the kinds it names) is worked out once
per distinct word, and an address grouped under a shared tail only works
through its head's words (each entry counts the tail's words at build time).
Loading Amsterdam allocates ~0.6 GB in all instead of ~2.2 GB, which matters
more on a phone's garbage collector than on a desktop JVM; the built index is
the same, field for field. `MemoryProbe` (test sources) measures a pack in its own JVM:

```sh
java -Xmx96m -cp build/classes/kotlin/main:build/classes/kotlin/test:build/resources/main:<kotlin-stdlib.jar> \
    org.orbitmaps.search.MemoryProbe amsterdam-search.json.gz "vondelpark|dam sq" 4.8952,52.3702
```

## Binary index

The pack pipeline also writes each region's index in a binary form
(`<region>-search-v2.bin`, layout and trade-offs in [FORMAT.md](FORMAT.md)):
`PackIndex.write` builds the index from the search file with the code above
and serializes it; `PackIndex.open` (or `SearchIndex.open` for the search
index alone) maps it read-only and searches it in place, with the same
search code over a different storage (`IndexData`: `HeapData` from JSON,
`BinaryData` over a `ByteBuffer`), so it answers exactly as the index built
from the file. It also keeps what the app's place index builds from the file
besides the search index: the rows its density grid, category chips and
locator are made from, the `"tags"` and `"loc"` sections and each place's
details, so the app keeps this one file per region and not the search file.
Opening Amsterdam takes ~0.1 s and ~6 MB of transient heap instead of ~1.6 s
and ~150 MB, and keeps ~23 MB of heap instead of ~76 MB; the file is 19.7 MB
(8.5 MB as the xz copy the app downloads, 10.4 MB gzipped for older apps). `LoadProbe` (test sources) compares the
two on a real pack (`equiv`: answers; `side`: rows, details, tags, localities;
`side` also needs the kotlin-test jar on the classpath):

```sh
java -cp <classpath as above> org.orbitmaps.search.LoadProbe write amsterdam-search.json.gz amsterdam-search-v2.bin
java -cp <classpath as above> org.orbitmaps.search.LoadProbe equiv amsterdam-search.json.gz amsterdam-search-v2.bin benchmark/queries.json amsterdam
java -cp <classpath as above> org.orbitmaps.search.LoadProbe side amsterdam-search.json.gz amsterdam-search-v2.bin
```

## Layout

```
src/main/kotlin/org/orbitmaps/search/
  SearchIndex.kt      index, matching, ranking, Builder (reads pack JSON)
  TextNormalizer.kt   normalization and phonetic skeleton
  Transliterator.kt   table-driven Cyrillic/Greek/Devanagari → Latin
  Lexicon.kt          abbreviations, synonyms, generic and kind words, compound suffixes
  Fuzzy.kt            bounded Damerau-Levenshtein (whole word and prefix)
  JsonReader.kt       small streaming JSON reader (no dependency)
  PackJson.kt         one pass over a pack's search file (rows, tags, loc, details)
  IndexData.kt        the index's storage: HeapData (built from JSON)
  BinaryData.kt       … or BinaryData (a mapped binary index, FORMAT.md)
  BinaryFormat.kt     binary layout constants and helpers
  BinaryIndexWriter.kt, PackIndex.kt   writing and opening a pack's binary index
src/main/resources/org/orbitmaps/search/translit.tsv
benchmark/queries.json   public query set
src/test/resources/      fixture index, transliteration cases, GeoJSONSeq sample for the builder
```
