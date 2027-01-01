package org.orbitmaps.transit

import org.orbitmaps.transit.internal.VarintReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.time.zone.ZoneRulesException
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** The file is not a transit pack this reader can use (damaged, foreign or of another format). */
public open class PackFormatException(message: String) : IOException(message)

/**
 * The pack's major format version is not [supported]: a pack from a newer
 * builder than this reader ([newerThanReader]: the app needs an update) or
 * from an older one (the pack needs rebuilding). Downloading the same file
 * again does not help either way.
 */
public class UnsupportedPackVersionException(public val version: Int, public val supported: Int) :
    PackFormatException("unsupported pack version $version (this reader reads $supported)") {
    public val newerThanReader: Boolean get() = version > supported
}

/**
 * The pack's META names no usable time zone. Every time in a pack is local to
 * that zone, so a pack without one cannot be read correctly. [zone] is the
 * name it gives (null when it gives none); [unknownHere] is true when the name
 * is a well-formed IANA name that this device's time-zone data does not have
 * (a zone newer than the device's data), false when the name is missing or
 * malformed (a broken pack).
 */
public class PackTimeZoneException(public val zone: String?, public val unknownHere: Boolean, message: String) :
    PackFormatException(message)

/** A stop (platform) a vehicle calls at. */
public data class Stop(
    val index: Int,
    val name: String,
    val lat: Double,
    val lon: Double,
    val gtfsId: String,
    val platform: String,
    val stationName: String,
    val stationId: String,
    /** 0 unknown, 1 accessible, 2 not accessible (GTFS wheelchair_boarding). */
    val wheelchair: Int,
)

/** A line as riders know it ("M1", "22", "Northern line"). */
public data class Route(
    val index: Int,
    val shortName: String,
    val longName: String,
    val gtfsRouteType: Int,
    val mode: TransitMode,
    /** 0xRRGGBB, or null when the feed has none. */
    val color: Int?,
    val textColor: Int?,
    val agency: Agency,
    val gtfsId: String,
) {
    /** What to print on a line badge. */
    val name: String get() = shortName.ifEmpty { longName }
}

public data class Agency(val name: String, val url: String, val timeZone: String, val gtfsId: String)

/**
 * A street entrance or exit of a station (GTFS stops.txt location_type 2), from
 * the optional `ENTR` section. [stationId] is the [Stop.stationId] of the
 * station's platforms; [name] is the feed's own name for it (may be empty).
 * [wheelchair] is its step-free status (0 unknown, 1 accessible, 2 not; GTFS
 * wheelchair_boarding), from the optional `ENTA` section — 0 in packs without it.
 */
public data class StationEntrance(
    val name: String,
    val lat: Double,
    val lon: Double,
    val stationId: String,
    val wheelchair: Int = 0,
)

/**
 * An Orbit transit pack ("ORTP" v1), decoded into flat primitive arrays.
 *
 * Built offline by infra/packs/transit; the byte layout is in README.md. A pack
 * is immutable and safe to share between threads; [TransitRouter] holds the
 * per-query state.
 */
public class TransitPack private constructor(sections: (String) -> ByteArray?) {
    public val meta: Map<String, String>
    public val timeZone: ZoneId

    private val strBytes: ByteArray
    private val strOffset: IntArray
    private val strLen: IntArray
    private val strCache: Array<String?>

    internal val baseDay: Long
    internal val numDays: Int
    private val bytesPerService: Int
    private val serviceBits: ByteArray
    internal val serviceCount: Int

    public val agencies: List<Agency>

    internal val stopLatE6: IntArray
    internal val stopLonE6: IntArray
    private val stopName: IntArray
    private val stopGtfsId: IntArray
    private val stopPlatform: IntArray
    private val stopStationName: IntArray
    private val stopStationId: IntArray
    internal val stopWheelchair: ByteArray
    internal val stopMinChange: IntArray

    private val routeShort: IntArray
    private val routeLong: IntArray
    internal val routeType: IntArray
    private val routeColor: IntArray
    private val routeTextColor: IntArray
    private val routeAgency: IntArray
    private val routeGtfsId: IntArray
    internal val routeMode: Array<TransitMode>

    internal val patternRoute: IntArray
    internal val patternHeadsign: IntArray
    /** CSR: stops of pattern p are patternStops[patternStopStart[p] until patternStopStart[p + 1]]. */
    internal val patternStopStart: IntArray
    internal val patternStops: IntArray
    /** Per pattern position: bit 0 no pickup, bit 1 no drop-off. */
    internal val patternFlags: ByteArray
    /** CSR: trips of pattern p are patternTripStart[p] until patternTripStart[p + 1], FIFO-ordered. */
    internal val patternTripStart: IntArray

    internal val tripPattern: IntArray
    internal val tripStartTime: IntArray
    /** Offset into [profileTimes] of the trip's (arr0, dep0, arr1, dep1, ...) profile. */
    internal val tripProfile: IntArray
    internal val tripService: IntArray
    private val tripGtfsId: IntArray
    /** Per trip: 0 unknown, 1 accessible, 2 not accessible (GTFS trips.txt wheelchair_accessible). */
    internal val tripWheelchair: ByteArray
    internal val profileTimes: IntArray

    /** CSR footpaths: transfers of stop s are xferStart[s] until xferStart[s + 1]. */
    internal val xferStart: IntArray
    internal val xferTarget: IntArray
    internal val xferMeters: IntArray
    internal val xferMinSec: IntArray

    /** Station entrances and exits (optional `ENTR` section, minor version 2); empty in older packs. */
    public val entrances: List<StationEntrance>

    /** CSR: (pattern, position) pairs serving each stop. */
    internal val stopPatStart: IntArray
    internal val stopPatPattern: IntArray
    internal val stopPatPos: IntArray

    internal val grid: StopGrid

    init {
        // Each section is fetched (read, inflated, checked) once, when it is decoded, and dropped
        // afterwards unless kept: the whole file is never in memory next to its decoded arrays.
        fun section(tag: String) = sections(tag) ?: throw PackFormatException("missing section '$tag'")

        val rawMeta = section("META")
        var r = VarintReader(rawMeta)
        val m = LinkedHashMap<String, String>()
        repeat(r.u()) {
            val kLen = r.u()
            val k = String(rawMeta, r.skip(kLen), kLen, Charsets.UTF_8)
            val vLen = r.u()
            m[k] = String(rawMeta, r.skip(vLen), vLen, Charsets.UTF_8)
        }
        meta = m
        // Every time in the pack is local to this zone: without it they cannot be read (never a silent UTC).
        timeZone = zone(m["timezone"])

        strBytes = section("STRS")
        r = VarintReader(strBytes)
        val nStr = r.count()
        strOffset = IntArray(nStr)
        strLen = IntArray(nStr)
        for (i in 0 until nStr) {
            val len = r.u()
            strLen[i] = len
            strOffset[i] = r.skip(len)
        }
        strCache = arrayOfNulls(nStr)

        val calData = section("CAL ")
        r = VarintReader(calData)
        baseDay = r.uLong()
        if (baseDay > MAX_EPOCH_DAY) throw PackFormatException("first service day $baseDay is out of range")
        numDays = r.u()
        serviceCount = r.u()
        // In Long: (numDays + 7) and the product overflow Int for corrupt counts, and a wrapped
        // product would pass the bounds check and fail later, inside routing.
        val perService = (numDays.toLong() + 7) / 8
        val calBytes = perService * serviceCount
        if (calBytes > Int.MAX_VALUE) throw PackFormatException("calendar of $serviceCount services × $numDays days is too large")
        bytesPerService = perService.toInt()
        val calOff = r.skip(calBytes.toInt())
        serviceBits = calData.copyOfRange(calOff, calOff + calBytes.toInt())

        r = VarintReader(section("AGCY"))
        agencies = List(r.count(4)) { Agency(str(checkStr(r.u())), str(checkStr(r.u())), str(checkStr(r.u())), str(checkStr(r.u()))) }

        r = VarintReader(section("STOP"))
        val nStops = r.count(9)
        stopLatE6 = IntArray(nStops)
        stopLonE6 = IntArray(nStops)
        stopName = IntArray(nStops)
        stopGtfsId = IntArray(nStops)
        stopPlatform = IntArray(nStops)
        stopStationName = IntArray(nStops)
        stopStationId = IntArray(nStops)
        stopWheelchair = ByteArray(nStops)
        stopMinChange = IntArray(nStops)
        var lat = 0
        var lon = 0
        for (i in 0 until nStops) {
            lat += r.z()
            lon += r.z()
            stopLatE6[i] = lat
            stopLonE6[i] = lon
            stopName[i] = checkStr(r.u())
            stopGtfsId[i] = checkStr(r.u())
            stopPlatform[i] = checkStr(r.u())
            stopStationName[i] = checkStr(r.u())
            stopStationId[i] = checkStr(r.u())
            stopWheelchair[i] = r.u().toByte()
            stopMinChange[i] = r.u()
        }

        r = VarintReader(section("ROUT"))
        val nRoutes = r.count(7)
        routeShort = IntArray(nRoutes)
        routeLong = IntArray(nRoutes)
        routeType = IntArray(nRoutes)
        routeColor = IntArray(nRoutes)
        routeTextColor = IntArray(nRoutes)
        routeAgency = IntArray(nRoutes)
        routeGtfsId = IntArray(nRoutes)
        for (i in 0 until nRoutes) {
            routeShort[i] = checkStr(r.u())
            routeLong[i] = checkStr(r.u())
            routeType[i] = r.u()
            routeColor[i] = r.u() - 1
            routeTextColor[i] = r.u() - 1
            routeAgency[i] = r.u().also { if (it >= agencies.size) throw PackFormatException("bad agency index") }
            routeGtfsId[i] = checkStr(r.u())
        }
        routeMode = Array(nRoutes) { TransitMode.fromGtfs(routeType[it]) }

        val patt = section("PATT")
        r = VarintReader(patt)
        val nPatterns = r.count()
        patternRoute = IntArray(nPatterns)
        patternHeadsign = IntArray(nPatterns)
        patternStopStart = IntArray(nPatterns + 1)
        patternTripStart = IntArray(nPatterns + 1)
        val pStops = IntList()
        val pFlags = ByteList()
        val tStart = IntList()
        val tProfile = IntList()
        val tService = IntList()
        val tGtfs = IntList()
        val tPattern = IntList()
        val prof = IntList()
        for (p in 0 until nPatterns) {
            patternRoute[p] = r.u().also { if (it >= nRoutes) throw PackFormatException("bad route index") }
            patternHeadsign[p] = checkStr(r.u())
            val k = r.u()
            if (k < 2) throw PackFormatException("pattern with fewer than two stops")
            patternStopStart[p] = pStops.size
            var s = r.u()
            pStops.add(s)
            for (i in 1 until k) {
                s += r.z()
                pStops.add(s)
            }
            if (r.byte() != 0) {
                repeat(k) { pFlags.add(r.byte().toByte()) }
            } else {
                repeat(k) { pFlags.add(0) }
            }
            val nProfiles = r.count()
            val profileBase = IntArray(nProfiles)
            for (q in 0 until nProfiles) {
                profileBase[q] = prof.size
                var t = 0
                prof.add(0)
                t += r.u()
                prof.add(t)
                for (i in 1 until k) {
                    t += r.u()
                    prof.add(t)
                    t += r.u()
                    prof.add(t)
                }
            }
            patternTripStart[p] = tStart.size
            var start = 0
            repeat(r.u()) {
                start += r.u()
                tStart.add(start)
                val q = r.u()
                if (q >= nProfiles) throw PackFormatException("bad profile index")
                tProfile.add(profileBase[q])
                tService.add(r.u().also { if (it >= serviceCount) throw PackFormatException("bad service index") })
                tGtfs.add(checkStr(r.u()))
                tPattern.add(p)
            }
        }
        patternStopStart[nPatterns] = pStops.size
        patternTripStart[nPatterns] = tStart.size
        patternStops = pStops.toArray()
        for (s in patternStops) if (s < 0 || s >= nStops) throw PackFormatException("bad stop index")
        patternFlags = pFlags.toArray()
        tripStartTime = tStart.toArray()
        tripProfile = tProfile.toArray()
        tripService = tService.toArray()
        tripGtfsId = tGtfs.toArray()
        tripPattern = tPattern.toArray()
        profileTimes = prof.toArray()

        // Optional since minor version 1; older packs have no trip accessibility data.
        val tacc = sections("TACC")
        tripWheelchair = ByteArray(tripStartTime.size)
        if (tacc != null) {
            r = VarintReader(tacc)
            if (r.u() != tripWheelchair.size) throw PackFormatException("TACC trip count does not match PATT")
            for (t in tripWheelchair.indices) tripWheelchair[t] = r.byte().toByte()
        }

        r = VarintReader(section("XFER"))
        xferStart = IntArray(nStops + 1)
        val xt = IntList()
        val xm = IntList()
        val xs = IntList()
        for (i in 0 until nStops) {
            xferStart[i] = xt.size
            var prev = i
            for (j in 0 until r.u()) {
                prev += if (j == 0) r.z() else r.u()
                if (prev < 0 || prev >= nStops) throw PackFormatException("bad transfer target")
                xt.add(prev)
                xm.add(r.u())
                xs.add(r.u())
            }
        }
        xferStart[nStops] = xt.size
        xferTarget = xt.toArray()
        xferMeters = xm.toArray()
        xferMinSec = xs.toArray()

        // Optional since minor version 2; older packs and feeds without entrances have none.
        val entr = sections("ENTR")
        entrances = if (entr == null) {
            emptyList()
        } else {
            r = VarintReader(entr)
            val count = r.count(4)
            val eLats = IntArray(count)
            val eLons = IntArray(count)
            val eNames = IntArray(count)
            val eStations = IntArray(count)
            var eLat = 0
            var eLon = 0
            for (i in 0 until count) {
                eLat += r.z()
                eLon += r.z()
                eLats[i] = eLat
                eLons[i] = eLon
                eNames[i] = checkStr(r.u())
                eStations[i] = checkStr(r.u())
            }
            // Optional since minor version 3: per-entrance step-free status, in ENTR order.
            val wheel = ByteArray(count)
            val enta = sections("ENTA")
            if (enta != null) {
                val ra = VarintReader(enta)
                if (ra.u() != count) throw PackFormatException("ENTA entrance count does not match ENTR")
                for (i in 0 until count) wheel[i] = ra.byte().toByte()
            }
            List(count) { StationEntrance(str(eNames[it]), eLats[it] / 1e6, eLons[it] / 1e6, str(eStations[it]), wheel[it].toInt()) }
        }

        // Stop -> (pattern, position) index, built here rather than stored.
        val counts = IntArray(nStops + 1)
        for (s in patternStops) counts[s + 1]++
        for (i in 0 until nStops) counts[i + 1] += counts[i]
        stopPatStart = counts.copyOf()
        stopPatPattern = IntArray(patternStops.size)
        stopPatPos = IntArray(patternStops.size)
        val fill = counts.copyOf()
        for (p in 0 until nPatterns) {
            for (i in patternStopStart[p] until patternStopStart[p + 1]) {
                val s = patternStops[i]
                val at = fill[s]++
                stopPatPattern[at] = p
                stopPatPos[at] = i - patternStopStart[p]
            }
        }
        grid = StopGrid(stopLatE6, stopLonE6)
    }

    private fun checkStr(i: Int): Int {
        if (i < 0 || i >= strCache.size) throw PackFormatException("bad string index $i")
        return i
    }

    internal fun str(i: Int): String {
        strCache[i]?.let { return it }
        val s = String(strBytes, strOffset[i], strLen[i], Charsets.UTF_8)
        strCache[i] = s
        return s
    }

    public val region: String get() = meta["region"].orEmpty()
    public val name: String get() = meta["name"].orEmpty()

    /** Attribution text the app must show wherever pack data is displayed. */
    public val attribution: String get() = meta["attribution"].orEmpty()
    public val firstServiceDay: LocalDate get() = LocalDate.ofEpochDay(baseDay)
    public val lastServiceDay: LocalDate get() = LocalDate.ofEpochDay(baseDay + numDays - 1)
    public val stopCount: Int get() = stopLatE6.size
    public val routeCount: Int get() = routeShort.size
    public val patternCount: Int get() = patternRoute.size
    public val tripCount: Int get() = tripStartTime.size

    public fun stop(i: Int): Stop = Stop(
        i, str(stopName[i]), stopLatE6[i] / 1e6, stopLonE6[i] / 1e6, str(stopGtfsId[i]), str(stopPlatform[i]),
        str(stopStationName[i]), str(stopStationId[i]), stopWheelchair[i].toInt(),
    )

    public fun route(i: Int): Route = Route(
        i, str(routeShort[i]), str(routeLong[i]), routeType[i], routeMode[i],
        routeColor[i].takeIf { it >= 0 }, routeTextColor[i].takeIf { it >= 0 }, agencies[routeAgency[i]], str(routeGtfsId[i]),
    )

    internal fun stopName(i: Int): String = str(stopName[i])
    internal fun tripGtfsId(t: Int): String = str(tripGtfsId[t])
    internal fun tripWheelchair(t: Int): Int = tripWheelchair[t].toInt()
    internal fun stopLat(i: Int): Double = stopLatE6[i] / 1e6
    internal fun stopLon(i: Int): Double = stopLonE6[i] / 1e6

    /** Does service [service] run on day [dayIndex] (days since [firstServiceDay])? */
    internal fun active(service: Int, dayIndex: Int): Boolean {
        if (dayIndex < 0 || dayIndex >= numDays) return false
        return (serviceBits[service * bytesPerService + (dayIndex ushr 3)].toInt() shr (dayIndex and 7)) and 1 != 0
    }

    internal fun arrival(trip: Int, pos: Int): Int = tripStartTime[trip] + profileTimes[tripProfile[trip] + 2 * pos]
    internal fun departure(trip: Int, pos: Int): Int = tripStartTime[trip] + profileTimes[tripProfile[trip] + 2 * pos + 1]

    /**
     * The feed's minimum time (seconds) for changing from a vehicle at stop [from]
     * to one at stop [to] (GTFS transfers.txt min_transfer_time; for the same stop,
     * its largest same-stop rule), or 0 when the feed gives none. Walking time is
     * not included: this is only what the timetable itself asks for.
     */
    public fun minTransferSec(from: Int, to: Int): Int {
        if (from !in 0 until stopCount || to !in 0 until stopCount) return 0
        if (from == to) return stopMinChange[from].takeIf { it < NO_CHANGE_SEC } ?: 0
        for (x in xferStart[from] until xferStart[from + 1]) if (xferTarget[x] == to) return xferMinSec[x]
        return 0
    }

    /** Stops within [radiusMeters], nearest first, as (stop index, metres). */
    public fun nearbyStops(lat: Double, lon: Double, radiusMeters: Double, limit: Int = Int.MAX_VALUE): List<Pair<Int, Double>> {
        val out = ArrayList<Pair<Int, Double>>()
        grid.forEachWithin(lat, lon, radiusMeters) { s, d -> out.add(s to d) }
        out.sortWith(compareBy({ it.second }, { it.first }))
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    public companion object {
        /** A same-stop minimum change time this long or longer means "no changing here" (GTFS transfer type 3). */
        internal const val NO_CHANGE_SEC: Int = 3 * 86400

        private const val MAGIC = 0x5054524F // "ORTP" little-endian
        private const val MAJOR = 1
        private const val HEADER = 12
        private const val ENTRY = 24

        /** 9999-12-31: a first service day after it is not a real one (and would not make a LocalDate). */
        private const val MAX_EPOCH_DAY = 2_932_896L

        /** Decodes a pack held in memory. CRCs are checked unless [verify] is false. */
        @JvmStatic
        @JvmOverloads
        public fun read(bytes: ByteArray, verify: Boolean = true): TransitPack {
            val dir = directory(bytes, bytes.size.toLong())
            return TransitPack { tag -> dir[tag]?.let { e -> e.decode(bytes, e.offset.toInt(), verify) } }
        }

        @JvmStatic
        public fun read(input: InputStream): TransitPack = read(input.readBytes())

        /**
         * Decodes the pack in [file] one section at a time: the file is never
         * held in memory as a whole (only the section being decoded, and the
         * string table that stays), and sections this reader does not use are
         * not read at all.
         */
        @JvmStatic
        public fun open(file: File): TransitPack = RandomAccessFile(file, "r").use { raf ->
            val size = raf.length()
            if (size < HEADER) throw PackFormatException("file too small")
            val head = ByteArray(HEADER)
            raf.readFully(head)
            val dirBytes = ByteArray(directorySize(head, size).toInt())
            raf.seek(0)
            raf.readFully(dirBytes)
            val dir = directory(dirBytes, size)
            TransitPack { tag ->
                dir[tag]?.let { e ->
                    val stored = ByteArray(e.stored.toInt())
                    raf.seek(e.offset)
                    raf.readFully(stored)
                    e.decode(stored, 0, verify = true)
                }
            }
        }

        /** Checks the header at the start of [head]; returns the byte size of header plus directory. */
        private fun directorySize(head: ByteArray, fileSize: Long): Long {
            if (head.size < HEADER || fileSize < HEADER) throw PackFormatException("file too small")
            val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            if (bb.getInt(0) != MAGIC) throw PackFormatException("not an Orbit transit pack")
            val major = bb.getShort(4).toInt() and 0xFFFF
            if (major != MAJOR) throw UnsupportedPackVersionException(major, MAJOR)
            val count = bb.getInt(8)
            val size = HEADER.toLong() + count.toLong() * ENTRY
            if (count < 0 || size > fileSize) throw PackFormatException("bad directory")
            return size
        }

        private class Entry(val tag: String, val offset: Long, val stored: Long, val raw: Long, val crc: Long, val codec: Int) {
            /** The section's bytes, from its stored form at [off] in [data]. */
            fun decode(data: ByteArray, off: Int, verify: Boolean): ByteArray {
                val len = stored.toInt()
                val payload = when (codec) {
                    0 -> if (off == 0 && len == data.size) data else data.copyOfRange(off, off + len)
                    1 -> inflate(data, off, len, raw.toInt(), tag)
                    else -> throw PackFormatException("section '$tag': unknown codec $codec")
                }
                if (payload.size.toLong() != raw) throw PackFormatException("section '$tag' has the wrong size")
                if (verify && CRC32().apply { update(payload) }.value != crc) throw PackFormatException("section '$tag' is corrupt")
                return payload
            }
        }

        /** The directory of a file of [fileSize] bytes whose header and directory start [data]. */
        private fun directory(data: ByteArray, fileSize: Long): Map<String, Entry> {
            val count = ((directorySize(data, fileSize) - HEADER) / ENTRY).toInt()
            if (data.size < HEADER + count * ENTRY) throw PackFormatException("bad directory")
            val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val out = HashMap<String, Entry>()
            for (i in 0 until count) {
                val e = HEADER + i * ENTRY
                val tag = String(data, e, 4, Charsets.US_ASCII)
                val off = bb.getInt(e + 4).toLong() and 0xFFFFFFFFL
                val stored = bb.getInt(e + 8).toLong() and 0xFFFFFFFFL
                val raw = bb.getInt(e + 12).toLong() and 0xFFFFFFFFL
                val crc = bb.getInt(e + 16).toLong() and 0xFFFFFFFFL
                val codec = data[e + 20].toInt()
                if (off + stored > fileSize || raw > Int.MAX_VALUE) throw PackFormatException("section '$tag' out of bounds")
                // Sizes that cannot be true are refused before anything is allocated for them
                // (zlib expands at most about 1032:1).
                if ((codec == 0 && raw != stored) || (codec == 1 && raw > stored * 1032 + 64)) {
                    throw PackFormatException("section '$tag' has the wrong size")
                }
                out[tag] = Entry(tag, off, stored, raw, crc, codec)
            }
            return out
        }

        /** The zone a pack's META `timezone` names; see [PackTimeZoneException]. */
        internal fun zone(name: String?): ZoneId {
            if (name.isNullOrBlank()) throw PackTimeZoneException(null, false, "the pack names no time zone")
            return try {
                ZoneId.of(name)
            } catch (e: ZoneRulesException) {
                // A zone renamed after this device's time-zone data was made: the same rules under the earlier name.
                RENAMED_ZONES[name]?.let { old -> runCatching { ZoneId.of(old) }.getOrNull() }
                    ?: throw PackTimeZoneException(name, true, "time zone '$name' is not known on this device")
            } catch (e: DateTimeException) {
                throw PackTimeZoneException(name, false, "'$name' is not a time zone")
            }
        }

        /** IANA zones renamed in recent years -> the earlier name, which older time-zone data has. */
        private val RENAMED_ZONES = mapOf(
            "Europe/Kyiv" to "Europe/Kiev",
            "America/Nuuk" to "America/Godthab",
            "Pacific/Kanton" to "Pacific/Enderbury",
            "Asia/Yangon" to "Asia/Rangoon",
            "Asia/Kolkata" to "Asia/Calcutta",
            "Asia/Ho_Chi_Minh" to "Asia/Saigon",
            "Asia/Kathmandu" to "Asia/Katmandu",
            "Atlantic/Faroe" to "Atlantic/Faeroe",
        )

        private fun inflate(data: ByteArray, off: Int, len: Int, raw: Int, tag: String): ByteArray {
            val inf = Inflater()
            try {
                inf.setInput(data, off, len)
                val out = ByteArray(raw)
                var n = 0
                while (n < raw) {
                    val got = inf.inflate(out, n, raw - n)
                    if (got == 0 && (inf.finished() || inf.needsInput() || inf.needsDictionary())) break
                    n += got
                }
                if (n != raw) throw PackFormatException("section '$tag' is truncated")
                return out
            } catch (e: DataFormatException) {
                throw PackFormatException("section '$tag': ${e.message}")
            } finally {
                inf.end()
            }
        }
    }
}

/** Growable primitive lists for decoding without boxing. */
internal class IntList(capacity: Int = 16) {
    private var a = IntArray(capacity)
    var size: Int = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }

    fun toArray(): IntArray = a.copyOf(size)
}

internal class ByteList(capacity: Int = 16) {
    private var a = ByteArray(capacity)
    var size: Int = 0
        private set

    fun add(v: Byte) {
        if (size == a.size) a = a.copyOf(a.size * 2)
        a[size++] = v
    }

    fun toArray(): ByteArray = a.copyOf(size)
}
