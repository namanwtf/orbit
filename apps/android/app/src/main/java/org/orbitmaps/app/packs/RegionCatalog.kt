package org.orbitmaps.app.packs

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/**
 * A region of the manifest as the region browser shows it: where it sits in
 * the continent → country tree and what a search can find it by.
 */
data class CatalogEntry(
    val region: RegionPack,
    /** ISO 3166-1 alpha-2, from the manifest or else the offline country table; null when unknown. */
    val country: String?,
    /** "Netherlands"; null when the country is unknown. */
    val countryName: String?,
    /** Continent slug ("europe"), [Continents.OTHER] when neither the manifest nor the country tells. */
    val continent: String,
    /** The country group the region is listed under ("cc:DE", or the group path / region id without a country). */
    val groupKey: String,
    /** "Germany": the country group's title. */
    val groupName: String,
    /** Levels between the country and the region ("Bayern" for Oberbayern); empty when there are none. */
    val within: String,
    /** Accent-folded, lower-case name ("sao paulo"). */
    internal val nameKey: String,
    /** Accent-folded words of the name. */
    internal val nameWords: List<String>,
    /** Accent-folded words of everything a search matches: name, group path, country, its code, continent, id. */
    internal val words: List<String>,
) {
    /** "Bayern · Germany": where the region lies, for rows shown outside their country group. */
    val where: String
        get() = listOfNotNull(within.ifEmpty { null }, groupName.takeIf { !it.equals(region.name, ignoreCase = true) })
            .joinToString(" · ")
}

/**
 * The manifest's regions indexed for the Offline regions browser: built once
 * per manifest (off the main thread: it looks up countries and names for
 * every region), then searched and grouped as the user types or opens groups.
 * Plain Kotlin, unit-tested; nothing here touches the network.
 */
class RegionCatalog private constructor(val entries: List<CatalogEntry>, private val collator: Collator) {
    private val byId = entries.associateBy { it.region.id }

    operator fun get(id: String): CatalogEntry? = byId[id]

    val size: Int get() = entries.size

    /**
     * The regions matching [query], best first: the name starting with the
     * query, then every word in the name, then matches through the group path,
     * the country or the continent ("germany" lists Germany's states). Accent-
     * and case-insensitive ("sao" finds São Paulo, "munchen" München); each
     * word of the query must start a word of the region. A blank query matches
     * nothing (the browser shows the tree instead).
     */
    fun search(query: String, among: (CatalogEntry) -> Boolean = { true }): List<CatalogEntry> {
        val q = RegionSearch.Query(query)
        if (q.isBlank) return emptyList()
        return entries.asSequence()
            .filter(among)
            .mapNotNull { e -> q.rank(e)?.let { it to e } }
            .sortedWith(compareBy<Pair<Int, CatalogEntry>> { it.first }.then { a, b -> compareEntries(a.second, b.second) })
            .map { it.second }
            .toList()
    }

    /**
     * Regions around [position], computed on the phone (the position is never
     * sent): those holding it, the smallest first (the city before its
     * province before its country), then those within [RegionSuggest.NEARBY_M],
     * closest first; at most [limit].
     *
     * A region holds the position when its border says so ([borders], for the
     * regions it knows), else when its box contains it. Boxes of neighbouring
     * states overlap near their borders, so a region known only by its box is
     * "here" ([NearRegion.here]) only when it is the smallest, or nests with
     * every region already found here (the country around its city); the
     * others are listed as nearby.
     *
     * A nearby region is ranked by the distance to its border when [borders]
     * knows it ([RegionBorders.distanceM]), else to its box. A box is only a
     * rough outline: the corner of a large state's box can lie next to the
     * position while the state itself is a hundred kilometres away, and the
     * box of a state next door often contains the position. The box serves as
     * a cheap first test instead: a region whose box is farther than
     * [RegionSuggest.NEARBY_M] is never measured, so only a handful of
     * outlines are looked at.
     *
     * A group region that another listed region belongs to (a zone around its
     * state, a state around its district: [Supersession.replaces]) comes after
     * every region that is not one: it is a bigger download of the same
     * ground, so it takes only the rows the neighbours leave.
     */
    fun near(
        position: LngLat,
        among: (CatalogEntry) -> Boolean = { true },
        limit: Int = NEAR_LIMIT,
        borders: RegionBorders? = null,
    ): List<NearRegion> {
        val boxHits = ArrayList<Pair<CatalogEntry, Boolean?>>()
        val nearby = ArrayList<NearRegion>()
        for (e in entries) {
            if (!among(e)) continue
            // The cheap first test: the border lies within the box, so it is no nearer than the box.
            val boxM = RegionSuggest.distanceToBox(e.region, position)
            if (boxM > RegionSuggest.NEARBY_M) continue
            val id = e.region.id
            val byBorder = borders?.contains(id, position)
            if (byBorder == true || (byBorder == null && boxM == 0.0)) {
                boxHits += e to byBorder
                continue
            }
            // Outside: measured to the border when it is known, else to the box.
            val d = if (byBorder == false) borders?.distanceM(id, position) ?: boxM else boxM
            if (d <= RegionSuggest.NEARBY_M) nearby += NearRegion(e, d, here = false)
        }
        boxHits.sortWith(
            compareBy<Pair<CatalogEntry, Boolean?>> { RegionSuggest.areaKm2(it.first.region) }
                .thenBy { haversine(position, LngLat(it.first.region.center[0], it.first.region.center[1])) },
        )
        val here = ArrayList<NearRegion>()
        val overlapping = ArrayList<NearRegion>()
        for ((e, byBorder) in boxHits) {
            val isHere = byBorder == true || here.isEmpty() || here.all { nested(it.entry.region.bbox, e.region.bbox) }
            if (isHere) here += NearRegion(e, 0.0, here = true) else overlapping += NearRegion(e, 0.0, here = false)
        }
        nearby.sortBy { it.distanceM }
        val ranked = here + overlapping + nearby
        val regions = ranked.map { it.entry.region }
        val (groups, rest) = ranked.partition { n -> regions.any { Supersession.replaces(it, n.entry.region) } }
        return (rest + groups).take(limit)
    }

    /** One box (west, south, east, north) lies within the other. */
    private fun nested(a: List<Double>, b: List<Double>): Boolean {
        if (a.size != 4 || b.size != 4) return false
        fun within(x: List<Double>, y: List<Double>) = x[0] >= y[0] && x[1] >= y[1] && x[2] <= y[2] && x[3] <= y[3]
        return within(a, b) || within(b, a)
    }

    /**
     * The continent → country tree of the regions [among] accepts. A country
     * with one region shows that region straight under its continent; one
     * with several gets a collapsible group. [isOpen] says which continents
     * and groups are open (by [BrowseRow.key]); rows of closed ones are left
     * out, so the list holds only what is on screen.
     */
    fun tree(among: (CatalogEntry) -> Boolean = { true }, isOpen: (String) -> Boolean): List<BrowseRow> {
        val rows = ArrayList<BrowseRow>()
        val continents = entries.filter(among).groupBy { it.continent }
        val order = Comparator<String> { a, b ->
            val (ra, na) = Continents.order(a)
            val (rb, nb) = Continents.order(b)
            if (ra != rb) ra.compareTo(rb) else collator.compare(na, nb)
        }
        for (slug in continents.keys.sortedWith(order)) {
            val inContinent = continents.getValue(slug)
            val cKey = "c:$slug"
            val cOpen = isOpen(cKey)
            val groups = inContinent.groupBy { it.groupKey }
            rows += BrowseRow.Continent(cKey, slug, Continents.name(slug), regions = inContinent.size, countries = groups.size, open = cOpen)
            if (!cOpen) continue
            for (g in groups.values.sortedWith { a, b -> collator.compare(a[0].groupName, b[0].groupName) }) {
                if (g.size == 1) {
                    rows += BrowseRow.Region("r:" + g[0].region.id, g[0], nested = false)
                    continue
                }
                val gKey = "g:" + g[0].groupKey
                val gOpen = isOpen(gKey)
                rows += BrowseRow.Country(gKey, g[0].groupName, regions = g.size, open = gOpen)
                if (gOpen) g.sortedWith(::compareInGroup).forEach { rows += BrowseRow.Region("r:" + it.region.id, it, nested = true) }
            }
        }
        return rows
    }

    /** Within a country: by the levels between country and region, then by name ("Bayern" before "Bayern · Oberbayern"). */
    private fun compareInGroup(a: CatalogEntry, b: CatalogEntry): Int {
        val c = collator.compare(a.within + "\u0000" + a.region.name, b.within + "\u0000" + b.region.name)
        return if (c != 0) c else a.region.id.compareTo(b.region.id)
    }

    private fun compareEntries(a: CatalogEntry, b: CatalogEntry): Int {
        val c = collator.compare(a.region.name, b.region.name)
        if (c != 0) return c
        val d = collator.compare(a.where, b.where)
        return if (d != 0) d else a.region.id.compareTo(b.region.id)
    }

    companion object {
        /** Near you lists at most this many regions (a city, its province, its country and a neighbour or two). */
        const val NEAR_LIMIT = 6

        val EMPTY = of(emptyList())

        /**
         * The browser's catalogue of [regions]: superseded regions (split into
         * smaller ones, [Supersession]) are left out, so neither the tree,
         * the search, Near you nor the towns offer them; an installed copy is
         * listed under On this phone through [entry].
         */
        fun of(regions: List<RegionPack>, locale: Locale = Locale.ENGLISH): RegionCatalog {
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
            return RegionCatalog(Supersession.offered(regions).map { entry(it, locale) }, collator)
        }

        /** One region's place in the tree and its search words (also for installed regions the manifest no longer lists). */
        fun entry(region: RegionPack, locale: Locale = Locale.ENGLISH): CatalogEntry {
            // An extract spanning several countries is listed under the first one it names.
            val code = region.country ?: region.countries.firstOrNull() ?: RegionSuggest.countryOf(region)
            val countryName = code?.let { RegionSuggest.countryName(it, locale) }
            val continent = region.continent ?: Continents.of(code) ?: Continents.OTHER
            val groupName = countryName ?: region.path.firstOrNull() ?: region.name
            val groupKey = when {
                code != null -> "cc:$code"
                region.path.isNotEmpty() -> "p:" + RegionSearch.fold(region.path[0])
                else -> "id:" + region.id
            }
            // The levels below the country: the path without its first entry (the country itself).
            val within = region.path.drop(1).filter { !it.equals(region.name, ignoreCase = true) }.joinToString(" · ")
            val nameKey = RegionSearch.fold(region.name)
            val words = buildList {
                addAll(RegionSearch.words(nameKey))
                region.path.forEach { addAll(RegionSearch.words(RegionSearch.fold(it))) }
                countryName?.let { addAll(RegionSearch.words(RegionSearch.fold(it))) }
                code?.let { add(it.lowercase(Locale.ROOT)) }
                region.countries.forEach { c ->
                    add(c.lowercase(Locale.ROOT))
                    addAll(RegionSearch.words(RegionSearch.fold(RegionSuggest.countryName(c, locale))))
                }
                addAll(RegionSearch.words(RegionSearch.fold(Continents.name(continent))))
                addAll(RegionSearch.words(region.id))
            }.distinct()
            return CatalogEntry(
                region = region,
                country = code,
                countryName = countryName,
                continent = continent,
                groupKey = groupKey,
                groupName = groupName,
                within = within,
                nameKey = nameKey,
                nameWords = RegionSearch.words(nameKey),
                words = words,
            )
        }
    }
}

/**
 * What the region browser lists below "On this phone": with a query, the
 * matching [results] (flat, best first); without one, [near] (regions around
 * the position) and the continent → country [rows].
 */
data class BrowseModel(
    val searching: Boolean,
    val near: List<NearRegion>,
    val rows: List<BrowseRow>,
    val results: List<CatalogEntry>,
) {
    /** The keys of what the list shows, for the accessibility tree key (see ui/Accessibility.kt ReportContentChange). */
    fun visibleKeys(): List<String> = buildList {
        near.forEach { add("n:" + it.entry.region.id) }
        rows.forEach { add(if (it is BrowseRow.Continent && it.open || it is BrowseRow.Country && it.open) it.key + "+" else it.key) }
        results.forEach { add("q:" + it.region.id) }
    }

    companion object {
        val EMPTY = BrowseModel(false, emptyList(), emptyList(), emptyList())
    }
}

/** Builds the region browser's list from the catalog; plain Kotlin, run off the main thread. */
object RegionBrowse {
    /**
     * Up to this many downloadable regions, every continent and country is
     * open from the start (the list is short, as with today's city regions);
     * a world manifest starts with the continents closed.
     */
    const val OPEN_ALL_UP_TO = 30

    fun openByDefault(available: Int): Boolean = available <= OPEN_ALL_UP_TO

    /** [toggled] holds the keys the user opened or closed, against [openByDefault]. */
    fun toggle(toggled: Set<String>, key: String): Set<String> = if (key in toggled) toggled - key else toggled + key

    /**
     * The list for [query] and [position], leaving out [hidden] regions (on the
     * phone or half-downloaded: they have their own sections).
     *
     * A short list ([openByDefault]) shows every region at once, so a region
     * already under Near you is not listed again under All regions (no
     * duplicate rows; with one region, All regions is not shown at all). A
     * long list starts closed and the user opens a country to see all of it,
     * so there the country stays complete.
     */
    fun build(
        catalog: RegionCatalog,
        hidden: Set<String>,
        query: String,
        position: LngLat?,
        toggled: Set<String>,
        borders: RegionBorders? = null,
    ): BrowseModel {
        val among = { e: CatalogEntry -> e.region.id !in hidden }
        if (!RegionSearch.Query(query).isBlank) return BrowseModel(true, emptyList(), emptyList(), catalog.search(query, among))
        val byDefault = openByDefault(catalog.entries.count(among))
        val near = position?.let { catalog.near(it, among, borders = borders) }.orEmpty()
        val shownNear = if (byDefault) near.mapTo(HashSet()) { it.entry.region.id } else emptySet()
        val inTree = { e: CatalogEntry -> among(e) && e.region.id !in shownNear }
        return BrowseModel(false, near, catalog.tree(inTree) { (it in toggled) != byDefault }, emptyList())
    }
}

/**
 * A region of Near you, with the distance from the position to its border
 * (to its box when the border is not known; 0 inside it); [here]: it holds
 * the position ([RegionCatalog.near]).
 */
data class NearRegion(val entry: CatalogEntry, val distanceM: Double, val here: Boolean)

/** A row of the All regions tree; [key] is unique in the list and stable across updates (LazyColumn keys). */
sealed interface BrowseRow {
    val key: String

    data class Continent(override val key: String, val slug: String, val name: String, val regions: Int, val countries: Int, val open: Boolean) : BrowseRow

    data class Country(override val key: String, val name: String, val regions: Int, val open: Boolean) : BrowseRow

    /** [nested]: listed inside a country group (its row then names the levels below the country, not the country). */
    data class Region(override val key: String, val entry: CatalogEntry, val nested: Boolean) : BrowseRow
}

/** Accent-insensitive matching for the region search. */
object RegionSearch {
    private val MARKS = Regex("\\p{M}+")
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    /** Letters that do not decompose into a base letter and a mark. */
    private val SPECIAL = mapOf('ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'đ' to "d", 'ð' to "d", 'ł' to "l", 'ı' to "i", 'þ' to "th")

    /** "São Paulo" → "sao paulo"; "Łódź" → "lodz". */
    fun fold(s: String): String {
        val lower = s.lowercase(Locale.ROOT)
        val sb = StringBuilder(lower.length)
        for (ch in lower) sb.append(SPECIAL[ch] ?: ch)
        return MARKS.replace(Normalizer.normalize(sb, Normalizer.Form.NFD), "")
    }

    /** The words of a folded string ("delhi-ncr" → [delhi, ncr]). */
    fun words(folded: String): List<String> = folded.split(SEPARATORS).filter(String::isNotEmpty)

    /** A typed query, folded once. */
    class Query(raw: String) {
        private val folded = fold(raw).trim()
        private val tokens = words(folded)
        private val joined = tokens.joinToString(" ")

        val isBlank: Boolean get() = tokens.isEmpty()

        /** Null when [e] does not match; else 0 (name starts with the query), 1 (in the name), 2 (via group, country, continent). */
        fun rank(e: CatalogEntry): Int? {
            if (tokens.isEmpty()) return null
            if (!tokens.all { t -> e.words.any { it.startsWith(t) } }) return null
            return when {
                e.nameWords.joinToString(" ").startsWith(joined) -> 0
                tokens.all { t -> e.nameWords.any { it.startsWith(t) } } -> 1
                else -> 2
            }
        }

        fun matches(e: CatalogEntry): Boolean = rank(e) != null
    }
}

/**
 * Installed regions with a newer version in the manifest, for "Update all";
 * [replaced]: installed regions the manifest marks superseded (split into
 * smaller regions), which are listed as replaced and never updated.
 */
data class UpdateSummary(val regions: List<RegionPack>, val downloadBytes: Long, val replaced: List<RegionPack> = emptyList()) {
    val isEmpty: Boolean get() = regions.isEmpty()

    companion object {
        val NONE = UpdateSummary(emptyList(), 0)

        /**
         * The changed files ([needs]) updates are offered for: none while the region list is
         * the built-in index ([builtInList], no network yet), whose entries have no version and
         * only a stand-in file, so every region on the phone would look out of date and an
         * update of it would fail.
         */
        fun updateNeeds(needs: Map<String, SpaceNeed>, builtInList: Boolean): Map<String, SpaceNeed> =
            if (builtInList) emptyMap() else needs

        /**
         * The manifest's version of every [installed] region that has changed
         * files ([needs], per id, as the Offline regions screen computes them),
         * leaving out regions the manifest no longer lists and those already
         * downloading ([busy]). A region the manifest marks superseded is not
         * updated, whatever changed: it goes to [UpdateSummary.replaced]. In
         * the order of [installed].
         */
        fun of(installed: List<InstalledRegion>, remote: Map<String, RegionPack>, needs: Map<String, SpaceNeed>, busy: Set<String>): UpdateSummary {
            val regions = ArrayList<RegionPack>()
            val replaced = ArrayList<RegionPack>()
            var bytes = 0L
            for (i in installed) {
                val id = i.pack.id
                val r = remote[id] ?: continue
                if (r.superseded) {
                    replaced += r
                    continue
                }
                val need = needs[id] ?: continue
                if (need.isEmpty || id in busy) continue
                regions += r
                bytes += need.downloadBytes
            }
            return if (regions.isEmpty() && replaced.isEmpty()) NONE else UpdateSummary(regions, bytes, replaced)
        }
    }
}

/**
 * Region borders finer than the manifest's boxes, such as the simplified
 * border polygons of a bundled world-borders file. Optional: without one
 * (or for a region it does not know) the box decides.
 */
fun interface RegionBorders {
    /** True or false when [regionId]'s border is known; null when it is not. */
    fun contains(regionId: String, p: LngLat): Boolean?

    /** Metres from [p] to [regionId]'s border (0 inside it); null when the border is not known. */
    fun distanceM(regionId: String, p: LngLat): Double? = null
}

/**
 * Borders as rings of points per region id (outer rings and holes together):
 * a point is inside when it is inside an odd number of the region's rings,
 * the rule of the world-borders file. Plain Kotlin, for that file's reader
 * and for tests.
 */
class RingBorders(private val rings: Map<String, List<List<LngLat>>>) : RegionBorders {
    override fun contains(regionId: String, p: LngLat): Boolean? {
        val rs = rings[regionId]?.takeIf { it.isNotEmpty() } ?: return null
        var inside = false
        for (ring in rs) {
            // Rings that cross the antimeridian keep longitudes beyond 180°.
            if (RegionLocator.inRing(ring, p.lon, p.lat) || (p.lon < 0 && RegionLocator.inRing(ring, p.lon + 360, p.lat))) inside = !inside
        }
        return inside
    }

    /** The rings as [lon0, lat0, lon1, lat1, …], made on the first distance asked. */
    private val flat: Map<String, List<DoubleArray>> by lazy {
        rings.mapValues { (_, rs) ->
            rs.map { ring ->
                DoubleArray(ring.size * 2).also { a ->
                    ring.forEachIndexed { i, q ->
                        a[2 * i] = q.lon
                        a[2 * i + 1] = q.lat
                    }
                }
            }
        }
    }

    override fun distanceM(regionId: String, p: LngLat): Double? {
        val inside = contains(regionId, p) ?: return null
        return if (inside) 0.0 else RingDistance.metres(flat.getValue(regionId), p)
    }
}

/**
 * Which regions of a region list lie at a point, worked out on the phone
 * (nothing is sent): a region holds the point when its border says so
 * ([borders], for the regions it knows), else when its box contains it.
 * Boxes that cross the antimeridian (west > east, or an east edge beyond
 * 180°) are understood. A linear scan: a world list of a few thousand boxes
 * takes well under a millisecond per point.
 */
class RegionLocator(val regions: List<RegionPack>, private val borders: RegionBorders? = null) {
    /** Every region holding [p], the smallest first (a city before its province before its country). */
    fun at(p: LngLat): List<RegionPack> {
        val hits = regions.filter { holds(it, p) }
        if (hits.size < 2) return hits
        return hits.sortedWith(compareBy<RegionPack> { RegionSuggest.areaKm2(it) }.thenBy { haversine(p, LngLat(it.center[0], it.center[1])) })
    }

    /** True when [region] holds [p]: its border when known, else its box. */
    fun holds(region: RegionPack, p: LngLat): Boolean {
        if (!boxContains(region.bbox, p.lon, p.lat)) return false
        return borders?.contains(region.id, p) ?: true
    }

    companion object {
        val EMPTY = RegionLocator(emptyList())

        /** [bbox] (west, south, east, north) contains the point; antimeridian-crossing boxes too. */
        fun boxContains(bbox: List<Double>, lon: Double, lat: Double): Boolean {
            if (bbox.size != 4 || lat < bbox[1] || lat > bbox[3]) return false
            val w = bbox[0]
            val e = bbox[2]
            if (w > e) return lon >= w || lon <= e
            return (lon >= w && lon <= e) ||
                (e > 180 && lon + 360 >= w && lon + 360 <= e) ||
                (w < -180 && lon - 360 >= w && lon - 360 <= e)
        }

        /** Even-odd test of [ring] (closed or not) at [lon], [lat]. */
        fun inRing(ring: List<LngLat>, lon: Double, lat: Double): Boolean {
            if (ring.size < 3) return false
            var inside = false
            var j = ring.size - 1
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[j]
                if ((a.lat > lat) != (b.lat > lat) && lon < (b.lon - a.lon) * (lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
                j = i
            }
            return inside
        }
    }
}

/** A place an offline search found for the region downloader: a town or city and where it is. */
data class TownHit(val name: String, val position: LngLat, val detail: String? = null)

/**
 * The offline place search the region downloader asks for towns: the
 * installed region's index, and a bundled world index when the app has one.
 * Runs on the phone; what is typed is never sent.
 */
fun interface TownLookup {
    suspend fun find(query: String, limit: Int): List<TownHit>
}

/** "Zwolle is in Overijssel": a town the downloader search found and the region that holds it. */
data class TownInRegion(val town: TownHit, val entry: CatalogEntry, val onPhone: Boolean) {
    /** Unique in the list (LazyColumn key). */
    val key: String get() = entry.region.id + "|" + RegionSearch.fold(town.name).trim()

    val text: String get() = "${town.name} is in ${entry.region.name}"
}

/** Towns found by the downloader search, matched to the regions that hold them. */
object TownRegions {
    /** At most this many towns are listed under the region matches. */
    const val LIMIT = 5

    /** Place kinds a region search can mean: settlements and areas (a pack index's "city" and "area", a world index's "region"). */
    val KINDS = setOf("city", "town", "village", "hamlet", "suburb", "area", "region")

    /**
     * For each of [hits] (best first) the smallest region that holds it;
     * regions [onPhone] are marked, so the row says so instead of offering a
     * download. A town is dropped when no region of [catalog] holds it, when
     * its name is the region's own ("Berlin is in Berlin" says nothing), or
     * when an earlier hit already named the same town in the same region.
     */
    fun of(hits: List<TownHit>, catalog: RegionCatalog, locator: RegionLocator, onPhone: Set<String>, limit: Int = LIMIT): List<TownInRegion> {
        val out = ArrayList<TownInRegion>()
        val seen = HashSet<String>()
        for (h in hits) {
            if (out.size >= limit) break
            val region = locator.at(h.position).firstOrNull() ?: continue
            val entry = catalog[region.id] ?: continue
            val town = RegionSearch.fold(h.name).trim()
            if (town.isEmpty() || town == entry.nameKey) continue
            if (!seen.add(region.id + "|" + town)) continue
            out += TownInRegion(h, entry, region.id in onPhone)
        }
        return out
    }
}
