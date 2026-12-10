# Binary search index (`<region>-search.bin`)

A region pack's search index, built once by the pack pipeline and opened in place on the phone.
Before it, the phone parsed the pack's search file (`<region>-search.json`, 57 MB for Amsterdam)
and built the index in memory each time a region was opened: 1.5 s of CPU and 150 MB of
transient heap on a desktop JVM, several times that on a phone. The binary index is the result
of that build, written to a file the app maps read-only (`FileChannel.map`): opening it reads a
header and a few small tables, and a query reads only the pages it touches.

Writer: `PackIndex.write` (`PackIndex <search.json[.gz]> <out-search.bin>` in
`infra/scripts/package-region.sh`). Reader: `PackIndex.open` / `SearchIndex.open`.
The index is built by the same code the app uses for the JSON (`SearchIndex.Builder`, rows read by
`PackJson`) and then serialized, so the reader answers exactly as an index built from the file:
same entries, order, scores and matched names (`BinaryIndexTest`, and the real-data comparison in
`LoadProbe equiv`).

## Layout

All integers little-endian. Offsets are from the start of the file.

### Header (64 bytes)

| offset | type | field |
|---:|---|---|
| 0 | 8 bytes | magic `ORBSIDX\n` |
| 8 | u32 | format version (1) |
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

- **byte list**: u32 count, u32 offsets[count + 1] (from the end of the offsets, first 0), the bytes.
  Text is UTF-8, except the sorted word lists, which are CESU-8 (each UTF-16 unit encoded on its
  own): byte order is then `String` order, so words are compared and binary-searched in place.
- **list section**: u32 count, u32 byte offsets[count + 1] into the data, the data, 8 zero bytes
  (varints are read 8 bytes at a time).

### Index sections

| id | name | contents |
|---:|---|---|
| 1 | ENTRIES | 16 bytes per entry: i32 lon, i32 lat (micro-degrees), i32 start of the name in TEXT, i32 shared tail (bit 30: the head holds the whole normalized name; -1 none) |
| 2 | ENTRY_KINDS | u8 kind code per entry (read for every entry a query word touches: a column of its own) |
| 23 | ENTRY_META | 8 bytes per entry: rank, words, descriptive words, flags (1 other script than its place, 2 has a name without brackets, 4 a variant of another place), first byte of the normalized name, 0, u16 length of the name head |
| 3 | TEXT | per entry the name head (UTF-8) then its normalized head, up to the next entry's start |
| 4, 5 | TAIL_NAMES, TAIL_NORMS | byte lists: shared tails ("Linnaeusstraat, Amsterdam") and their normalized form |
| 6 | KINDS | byte list of kind names (≤ 256) |
| 7 | REGIONS | u32 count, i32 first entry[count], u32 is-null[count], byte list of names |
| 8 | CORE | u32 count, i32 entries (ascending), byte list of their normalized names without brackets |
| 9 | VARIANTS | (i32 entry, i32 place) pairs, ascending by entry, for the entries that are not their own place |
| 10 | KIND_PLACES | list section per kind code: its places as runs of ascending ids, varint(gap) varint(length - 1) |
| 11 | VOCAB | byte list (CESU-8) of the index words, sorted |
| 12 | WORD_COUNTS | i32 per word: entries that have it |
| 14 | POSTINGS | list section per word: varint(zigzag(delta) << 3 \| flags), flags 1 shared tail, 2 extra, 4 acronym; deltas from the previous entry or the previous tail |
| 16 | TAIL_ENTRIES | list section per tail: its entries as plain ascending i32 (the hottest list: a street's addresses are expanded for every query word its tail has; varints cost 20 % of a heavy query) |
| 17 | SKELS | byte list (CESU-8) of phonetic skeletons, sorted |
| 19 | SKEL_WORDS | list section per skeleton: its words as runs |
| 20, 21 | VOCAB_TRIE, SKEL_TRIE | the typo trees (below) |
| 22 | CHARS | u32 count, i32 code points ≥ U+0080 of the names and Latin forms, ascending |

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
| 32 | ROWS | 40 bytes per kept row: i32 position in `"items"`, i32 name offset, i32 name length (ROW_TEXT), i32 kind (ROW_KINDS), i32 rank, i32 details (DETAILS, -1 none), f64 lon, f64 lat |
| 33 | ROW_TEXT | row names, UTF-8 |
| 34 | ROW_KINDS | byte list |
| 35, 36 | TAGS, TAG_POSITIONS | the `"tags"` section read before the items: byte list of tags; u32 count, u32 starts[count + 1], i32 positions. Absent when the file has none there (packs from before it); an empty section is written, since the app treats it differently |
| 37 | LOC | byte list: the `"loc"` section |
| 39 | DETAILS | byte list: each row's details object as tagged values (null, false, true, f64, string, list, map) |
| 40 | DETAILS_KEYS | 16 bytes per details object: i64 place key, i32 its index, 0; by key, rows of one key in file order |
| 41 | SOURCE | u64 length and 32-byte SHA-256 of the search file the index was written from |

Rows are every row of the file but plain addresses (address rows with no details and no tag):
the density grid, category entries and locator ignore those, and Amsterdam has 755k of them.
The app replays the rows into the builders it fills from the file, so each structure comes out as
it does from the file. Coordinates are kept as the file's doubles, exactly.

## Compatibility

- A phone opens a binary index only when the magic, format version, file length, header CRC,
  fingerprint and Unicode check all match, and the file was written from the search file it has
  (SOURCE length). Otherwise it reads the search file, as before. A read outside the data while in
  use (a damaged file the checks missed) also switches it to the search file.
- The fingerprint covers what the build depends on besides its input: `INDEX_LOGIC_VERSION`
  (bumped when the builder's code writes something else for the same input; `goldenFixture` fails
  until it is), the word lists of `Lexicon` it uses and the transliteration table. A newer app
  with different word lists reads the JSON until the pack is rebuilt.
- The Unicode check covers the Java/Android difference that matters: normalization uses the
  runtime's Unicode tables, which differ between versions for a few characters.
- Older apps ignore the manifest's `search-index` file (unknown kinds are skipped) and keep reading
  the search file.

## Trade-offs

- **Size.** Random access needs fixed-width records and uncompressed text: Amsterdam's index is
  47 MB against 57 MB of JSON (Delhi NCR 18 MB against 10 MB, more rows with details). It is
  published gzipped for the download and stored plain on the phone, next to the gzipped JSON,
  which stays as the fallback. Dropping the JSON download once every phone reads the binary index
  is a later step.
- **No checksum over the data.** Checking 47 MB on every open would read the whole file, which is
  what the format avoids; downloads are checked against the manifest's SHA-256, the header has a
  CRC, every read is bounds-checked, and a failure falls back to the JSON.
- **Keystrokes.** The search code is the same; reads go through a mapped buffer instead of arrays.
  Hot reads are laid out for it (a kind column, tails as plain ints, 8-byte varint reads, the typo
  tree in place of a vocabulary scan), so keystrokes take about as long as before. The per-search
  scratch arrays (16 bytes per entry) are still allocated on the first search.
- **Exactness over compactness.** Coordinates, ranks and names are stored as the index has them,
  not re-derived on the phone, so nothing can drift between the writer and the reader.
