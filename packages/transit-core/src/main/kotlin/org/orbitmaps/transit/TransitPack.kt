package org.orbitmaps.transit

import org.orbitmaps.transit.internal.VarintReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

public class PackFormatException(message: String) : IOException(message)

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
 * An Orbit transit pack ("ORTP" v1), decoded into flat primitive arrays.
 *
 * Built offline by infra/packs/transit; the byte layout is in README.md. A pack
 * is immutable and safe to share between threads; [TransitRouter] holds the
 * per-query state.
 */
public class TransitPack private constructor(sections: Map<String, ByteArray>) {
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

    /** CSR: (pattern, position) pairs serving each stop. */
    internal val stopPatStart: IntArray
    internal val stopPatPattern: IntArray
    internal val stopPatPos: IntArray

    internal val grid: StopGrid

    init {
        fun section(tag: String) = sections[tag] ?: throw PackFormatException("missing section '$tag'")

        var r = VarintReader(section("META"))
        val m = LinkedHashMap<String, String>()
        val rawMeta = section("META")
        repeat(r.u()) {
            val kLen = r.u()
            val k = String(rawMeta, r.skip(kLen), kLen, Charsets.UTF_8)
            val vLen = r.u()
            m[k] = String(rawMeta, r.skip(vLen), vLen, Charsets.UTF_8)
        }
        meta = m
        timeZone = try {
            ZoneId.of(m["timezone"] ?: "UTC")
        } catch (e: DateTimeException) {
            ZoneOffset.UTC
        }

        strBytes = section("STRS")
        r = VarintReader(strBytes)
        val nStr = r.u()
        strOffset = IntArray(nStr)
        strLen = IntArray(nStr)
        for (i in 0 until nStr) {
            val len = r.u()
            strLen[i] = len
            strOffset[i] = r.skip(len)
        }
        strCache = arrayOfNulls(nStr)

        r = VarintReader(section("CAL "))
        baseDay = r.uLong()
        numDays = r.u()
        serviceCount = r.u()
        bytesPerService = (numDays + 7) / 8
        val calData = section("CAL ")
        val calOff = r.skip(bytesPerService * serviceCount)
        serviceBits = calData.copyOfRange(calOff, calOff + bytesPerService * serviceCount)

        r = VarintReader(section("AGCY"))
        agencies = List(r.u()) { Agency(str(r.u()), str(r.u()), str(r.u()), str(r.u())) }

        r = VarintReader(section("STOP"))
        val nStops = r.u()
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
        val nRoutes = r.u()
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
        val nPatterns = r.u()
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
            val nProfiles = r.u()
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
        val tacc = sections["TACC"]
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

    /** Stops within [radiusMeters], nearest first, as (stop index, metres). */
    public fun nearbyStops(lat: Double, lon: Double, radiusMeters: Double, limit: Int = Int.MAX_VALUE): List<Pair<Int, Double>> {
        val out = ArrayList<Pair<Int, Double>>()
        grid.forEachWithin(lat, lon, radiusMeters) { s, d -> out.add(s to d) }
        out.sortWith(compareBy({ it.second }, { it.first }))
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    public companion object {
        private const val MAGIC = 0x5054524F // "ORTP" little-endian
        private const val MAJOR = 1
        private const val HEADER = 12
        private const val ENTRY = 24

        /** Decodes a pack held in memory. CRCs are checked unless [verify] is false. */
        @JvmStatic
        @JvmOverloads
        public fun read(bytes: ByteArray, verify: Boolean = true): TransitPack = TransitPack(sections(bytes, verify))

        @JvmStatic
        public fun read(input: InputStream): TransitPack = read(input.readBytes())

        @JvmStatic
        public fun open(file: File): TransitPack = read(file.readBytes())

        private fun sections(data: ByteArray, verify: Boolean): Map<String, ByteArray> {
            if (data.size < HEADER) throw PackFormatException("file too small")
            val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            if (bb.getInt(0) != MAGIC) throw PackFormatException("not an Orbit transit pack")
            val major = bb.getShort(4).toInt() and 0xFFFF
            if (major != MAJOR) throw PackFormatException("unsupported pack version $major")
            val count = bb.getInt(8)
            if (count < 0 || HEADER.toLong() + count.toLong() * ENTRY > data.size) throw PackFormatException("bad directory")
            val out = HashMap<String, ByteArray>()
            for (i in 0 until count) {
                val e = HEADER + i * ENTRY
                val tag = String(data, e, 4, Charsets.US_ASCII)
                val off = bb.getInt(e + 4).toLong() and 0xFFFFFFFFL
                val stored = bb.getInt(e + 8).toLong() and 0xFFFFFFFFL
                val raw = bb.getInt(e + 12).toLong() and 0xFFFFFFFFL
                val crc = bb.getInt(e + 16).toLong() and 0xFFFFFFFFL
                val codec = data[e + 20].toInt()
                if (off + stored > data.size || raw > Int.MAX_VALUE) throw PackFormatException("section '$tag' out of bounds")
                val payload = when (codec) {
                    0 -> data.copyOfRange(off.toInt(), (off + stored).toInt())
                    1 -> inflate(data, off.toInt(), stored.toInt(), raw.toInt(), tag)
                    else -> throw PackFormatException("section '$tag': unknown codec $codec")
                }
                if (payload.size.toLong() != raw) throw PackFormatException("section '$tag' has the wrong size")
                if (verify && CRC32().apply { update(payload) }.value != crc) throw PackFormatException("section '$tag' is corrupt")
                out[tag] = payload
            }
            return out
        }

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
