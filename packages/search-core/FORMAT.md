# Binary search index (`<region>-search-v2.bin`)

A region pack's search index, built once by the pack pipeline and opened in place on the phone.
The pack's search file (`<region>-search.json`, 57 MB for Amsterdam) is what the index is built
from; parsing it on the phone took 1.5 s of CPU and 150 MB of transient heap on a desktop JVM,
several times that on a phone. The binary index is the result of that build, written to a file the
app maps read-only (`FileChannel.map`): opening it reads a header and a few small tables, and a
query reads only the pages it touches. It also holds everything else the app takes from the
search file, so a phone keeps this one file per region and not the JSON.

Writer: `PackIndex.write` (`PackIndex <search.json[.gz]> <out.bin>` in
`infra/scripts/build-search-binary.sh`). Reader: `PackIndex.open` / `SearchIndex.open`.
The index is built by the same code the app used for the JSON (`SearchIndex.Builder`, rows read by
`PackJson`) and then serialized, so the reader answers exactly as an index built from the file:
same entries, order, scores and matched names (`BinaryIndexTest`, and on real packs
`LoadProbe equiv` for answers and `LoadProbe side` for rows, details, tags and localities).

## Layout

All integers little-endian. Offsets are from the start of the file.

### Header (64 bytes)

| offset | type | field |
|---:|---|---|
| 0 | 8 bytes | magic `ORBSIDX\n` |
| 8 | u32 | format version (2) |
| 12 | u32 | flags: 1 pack sections present, 2 the search file has address rows |
| 16 | u64 | file length (a truncated file fails here) |
| 24 | u64 | fingerprint: 64 bits of SHA-256 of the index logic version and the word lists and transliteration table the builder used |
| 32 | u64 | Unicode check: 64 bits of SHA-256 of the properties the normalizer reads for each non-ASCII character of the names |
| 40 | u32 | number of sections |
| 44 | u32 | entries |
| 48 | u32 | places |
| 52 | u32 | `"v"` of the search file |
| 56 | u32 | CRC32 of the header and section table (this field as zeros) |
| 60 | u32 | reserved |

Then the section table, 24 bytes per section: u32 id, u32 reserved, u64 offset, u64 length.
Sections start on 8-byte boundaries; unknown ids are ignored, so a later version can add sections.

### Shared layouts

- **packed ints**: u32 count, u32 blocks, then per block of 64 values 8 bytes (i32 least value,
  u32 data offset << 6 | bit width), the blocks' bits (each value less the block's least, low bits
  first), 8 zero bytes. A value is read in place with one 8-byte read; neighbouring values are
  alike (coordinates along a street, growing offsets), so a block needs a few bits per value.
- **packed pairs**: two packed columns interleaved, for values read together (an entry's
  longitude and latitude): per block 16 bytes (i32 least first, i32 least second, u32 data
  offset, u8 width of the first, u8 width of the second, 2 zero bytes), then each pair's two
  differences side by side.
- **list**: u32 length of the offsets, u32 1 when they are plain u32 (else packed ints), the
  `count + 1` offsets of the items in the data (first 0), the data, 8 zero bytes (varints are read
  8 bytes at a time). The sorted word lists, which a keystroke binary-searches and walks, have
  plain offsets; the others are packed.
- **byte list**: a list of byte strings. Text is UTF-8, except the sorted word lists, which are
  CESU-8 (each UTF-16 unit encoded on its own): byte order is then `String` order, so words are
  compared and binary-searched in place.

### Index sections

| id | name | contents |
|---:|---|---|
| 1 | ENTRY_ATTRS | u32 width (2 or 4), u32 0, then each entry's attribute number in that many bytes |
| 2 | ATTRS | u32 count, u32 0, 8 bytes per attribute: kind code, rank, words, descriptive words, flags (1 other script than its place, 2 has a name without brackets), first byte of the normalized name, 0, 0 |
| 3 | ENTRY_COORDS | u32 longitude scale, u32 latitude scale, packed pairs: micro-degrees divided by the scale (10 when every value divides by it: packs carry five decimals) |
| 5 | ENTRY_NAMES | packed ints: each entry's name number in NAMES |
| 6 | ENTRY_TAILS | packed ints: 0 no shared tail, else 1 + 2 × tail + 1 when the head holds the whole normalized name |
| 7 | ENTRY_PLACES | packed ints: entry less its place (0 for a place itself) |
| 8 | NAMES | byte list, most used first: varint(head length << 2 \| rule), the head, then the normalized head only for rule 0 (rule 1: the normalized head is the head; rule 2: it is the head in ASCII lower case) |
| 9, 10 | TAIL_NAMES, TAIL_NORMS | byte lists: shared tails ("Linnaeusstraat, Amsterdam") and their normalized form |
| 11 | KINDS | byte list of kind names (≤ 256) |
| 12 | REGIONS | u32 count, i32 first entry[count], u32 is-null[count], byte list of names |
| 13 | CORE | u32 count, i32 entries (ascending), byte list of their normalized names without brackets |
| 14 | KIND_PLACES | list per kind code: its places as runs of ascending ids, varint(gap) varint(length - 1) |
| 15 | VOCAB | byte list (CESU-8, plain offsets) of the index words, sorted |
| 16 | WORD_COUNTS | packed ints: entries that have each word |
| 17 | POSTINGS | list per word: varint(zigzag(delta) << 3 \| flags), flags 1 shared tail, 2 extra, 4 acronym; deltas from the previous entry or the previous tail |
| 18 | TAIL_ENTRIES | list per tail: its entries as varint(gap - 1) from -1 |
| 19 | SKELS | byte list (CESU-8, plain offsets) of phonetic skeletons, sorted |
| 20 | SKEL_WORDS | list per skeleton: its words as runs |
| 21, 22 | VOCAB_TRIE, SKEL_TRIE | the typo trees (below) |
| 23 | CHARS | u32 count, i32 code points ≥ U+0080 of the names and Latin forms, ascending |

What scoring reads of every entry a query word touches (kind, rank, word counts, flags, first
byte of the normalized name) takes few distinct values: Amsterdam's 820k entries have 6,283
combinations. Each is kept once (ATTRS, loaded into one array when the file is opened) and an
entry holds its number, one 2-byte read for all of them. Names repeat (house numbers on every
street, chains in every street): Amsterdam's 820k entries have 103k distinct names.

### Typo tree

The in-memory index finds typo candidates by trying every word of the vocabulary (50k for
Amsterdam) on each keystroke. The binary index walks a radix tree instead, so a keystroke visits
only the branches that can still be within k edits:

- u32 count, u32 0, then 12 bytes per node in preorder: u32 first word, u32 end of subtree (next
  node after it), u16 label start, u16 label length (bytes of the first word's CESU-8). A node is
  the run of sorted words that share its prefix; its words are `[first word, first word of the
  subtree end)`.
- The walk keeps one column of the edit-distance table (optimal string alignment, as `Fuzzy`) per
  character of the path, only within the band |i − j| ≤ k. At a depth j in [|token| − k,
  |token| + k] whose last cell is within k, every word below has a prefix within k edits: the
  whole run is yielded and the branch left. A branch is left as well when two consecutive columns
  exceed k everywhere, or at depth |token| + k.
- It yields, ascending, every word the typo scan can accept (by the whole word or by a prefix) and
  a few more; the scan then checks each one as it does in memory, so the result is the same.

### Pack sections

What the app's place index takes from the search file besides the search index:

| id | name | contents |
|---:|---|---|
| 32 | ROW_ENTRIES | packed ints: the entry each kept row made, or -1 |
| 33 | ROW_ITEMS | packed ints: the row's position in `"items"` less its entry (0 for most rows) |
| 34 | ROW_DETAILS | packed ints: 1 + the row's details object in DETAILS, or 0 |
| 35 | ROW_OTHERS | u32 count, u32 0, then for each row its entry does not give back exactly: i32 row, i32 rank, f64 lon, f64 lat, u32 name length, u32 kind length, name, kind (UTF-8), aligned to 4 |
| 36, 37 | TAGS, TAG_POSITIONS | the `"tags"` section read before the items: byte list of tags; u32 count, u32 starts[count + 1], i32 positions. Absent when the file has none there (packs from before it); an empty section is written, since the app treats it differently |
| 38 | LOC | byte list: the `"loc"` section |
| 39 | DETAILS | byte list of details objects as tagged values: null, false, true, f64, string, list, map, and integers as zigzag varints; a string or key is varint(number << 1 \| 1) in DETAIL_STRINGS or varint(length << 1) and its UTF-8 |
| 40 | DETAIL_KEYS | i64 place key per details object, ascending; the objects of one key in file order |
| 41 | DETAIL_STRINGS | byte list: the strings found in more than one details object, most frequent first |
| 42 | SOURCE | u64 length and 32-byte SHA-256 of the search file the index was written from |

Rows are every row of the file but plain addresses (address rows with no details and no tag):
the density grid, category entries and locator ignore those, and Amsterdam has 755k of them.
A row's name, kind, rank and coordinates are those of the entry it made, read from the index
sections; the writer checks each one and keeps the few that differ (a name cut short, a rank past
a byte, coordinates with more decimals) whole in ROW_OTHERS, so every row comes back exactly as
the file has it. The app replays the rows into the builders it fills from the file, so each
structure comes out as it does from the file.

## Compatibility

- A phone opens a binary index only when the magic, format version, file length, header CRC,
  fingerprint and Unicode check all match. Anything else, a version 1 file included, is refused
  with an `IndexFormatException`, and the app offers the region as an update.
- The manifest lists this file as `search-index-v2`. Apps that read version 1 look for
  `search-index` and skip kinds they do not know, so they keep reading the search file, which the
  manifest keeps listing for them.
- The fingerprint covers what the build depends on besides its input: `INDEX_LOGIC_VERSION`
  (bumped when the builder's code writes something else for the same input; `goldenFixture` fails
  until it is), the word lists of `Lexicon` it uses and the transliteration table. A newer app
  with different word lists treats the file as out of date until the pack is rebuilt.
- The Unicode check covers the Java/Android difference that matters: normalization uses the
  runtime's Unicode tables, which differ between versions for a few characters.

## Trade-offs

- **Size.** Amsterdam's index is 19.7 MB (version 1: 46.9 MB; the JSON: 57 MB), Delhi NCR's
  8.4 MB (version 1: 18.4 MB). Most of the saving is in not repeating what the index already has:
  rows are read from their entries, attribute combinations and names are kept once, and columns
  are bit-packed. It is published with a gzip copy (10.4 MB for Amsterdam) and an xz copy (8.5 MB,
  `<region>-search-v2.bin.xz`, which apps that know it download instead; `infra/README.md`, "Pack
  size"), and stored plain on the phone: the download is decompressed once, as it streams in, into
  exactly this file.
- **No checksum over the data.** Checking the file on every open would read all of it, which is
  what the format avoids; downloads are checked against the manifest's SHA-256, the header has a
  CRC, every read is bounds-checked, and a failure marks the region for an update.
- **Keystrokes.** The search code is the same; reads go through a mapped buffer instead of arrays.
  Hot reads are laid out for it (one attribute number per entry, both coordinates in one read,
  plain offsets for the word lists, 8-byte varint reads, the typo tree in place of a vocabulary
  scan), so keystrokes take about as long as with version 1. The per-search scratch arrays
  (16 bytes per entry) are still allocated on the first search.
- **No per-block compression.** Deflating blocks would make the file smaller still but cost CPU
  on every read of a cold block; bit packing keeps reads in place.
- **Exactness over compactness.** Coordinates, ranks and names are stored as the index has them,
  not re-derived on the phone, so nothing can drift between the writer and the reader.
