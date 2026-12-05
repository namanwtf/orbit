package org.orbitmaps.app.places

import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import java.io.File

/** Exploration (not assertions): what the offline parsers make of odd input, written to a file. */
class ExploreParsersTest {
    @Test
    fun explore() {
        val out = StringBuilder()
        val ref = LngLat(4.89, 52.37)
        val links = listOf(
            "geo:52.3731,4.8922", "geo:95,200", "geo:52.3731", "geo:", "geo:abc,def", "geo:52,3731,4,8922", "geo:0,0", "geo:0,0?q=", "geo:0,0?q=%E0%A5",
            "geo:52.3731,4.8922?z=99", "geo:-91,0", "geo:52.3731,181", "geo:52.3731,4.8922?q=coffee", "geo:0,0?q=52,3731 4,8922", "geo:0,0?q=4.8922,52.3731",
            "geo:52.3731,4.8922?q=52.3731,4.8922(Name+with+%26+amp)", "geo: 52.3731 , 4.8922", "GEO:52.3731,4.8922", "geo:52.3731,4.8922,10",
            "google.navigation:q=52.3731,4.8922", "google.navigation:q=", "google.navigation:q=Rijksmuseum&mode=w", "google.navigation:ll=52.3,4.9&q=x",
            "https://www.google.com/maps/place/Vondelpark/@52.3579946,4.8686484,15z", "https://www.google.com/maps/@52.3731,4.8922,14z", "https://www.google.com/maps/@52.3731,4.8922",
            "https://www.google.com/maps?q=52.3731,4.8922", "https://www.google.com/maps/search/?api=1&query=Rijksmuseum", "https://www.google.com/maps/dir/?api=1&destination=52.3731,4.8922",
            "https://www.google.com/maps/place/", "https://www.google.com/maps", "https://www.google.com/maps/place/Amsterdam+Centraal/data=!4m2!3m1!1s0x47c609c3db87e4bb:0x6600fd4cb7c0af8d",
            "https://www.google.com/maps/place/Dam+Square/@52.3731,4.8922,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!7e2!8m2!3d52.3731!4d4.8922",
            "https://maps.google.com/?q=52.3731,4.8922", "https://maps.google.com/?ll=95,200", "https://www.google.com/maps/place/%ZZ/@52.3,4.9,15z",
            "https://www.google.com/maps/place/Vondelpark/@abc,def,15z", "https://www.google.com/maps/place/52.3731,+4.8922", "https://www.google.com/maps?q=52,3731,4,8922",
            "https://www.google.com/maps/place/Amsterdam/@52.3731,4.8922,17z/data=!4m5!3m4!1s0x0:0x1!8m2!3d99.0!4d4.8922", "https://goo.gl/maps/abcdef", "https://maps.app.goo.gl/abc123",
            "https://www.google.com/maps/place/Café+Zürich+%26+Bar/@47.37,8.54,17z", "https://www.google.com/maps/place/%F0%9F%8D%95/@52.37,4.89,17z",
            "https://www.google.com/maps/dir/Amsterdam+Centraal/Vondelpark/@52.36,4.88,13z", "https://www.google.com/maps/dir/52.37,4.90/52.36,4.88",
            "https://www.google.com/maps/dir//Dam+Square/@52.37,4.89,15z", "https://www.google.com/maps/d/viewer?mid=abc", "https://www.google.com/maps/embed?pb=!1m18",
            "https://www.google.com/maps/place/Foo/@52.37,4.89,15z?entry=ttu", "https://www.google.com/maps/@?api=1&map_action=map&center=52.37,4.89&zoom=12",
            "https://www.google.com/maps/search/pizza/@52.37,4.89,15z", "https://www.google.com/maps/search/52.37,4.89", "https://www.google.nl/maps?q=Dam", "https://google.com/maps?q=Dam",
            "https://www.openstreetmap.org/#map=17/52.3731/4.8922", "https://www.openstreetmap.org/node/123", "https://osm.org/go/0EEQjE--", "om://map?ll=52.3731,4.8922&n=Dam",
            "https://maps.apple.com/?ll=52.3731,4.8922", "https://waze.com/ul?ll=52.3731,4.8922", "https://example.com/maps", "mailto:a@b.c", "52.3731, 4.8922", "",
            "https://www.google.com/maps/place/Dam/@52.37,4.89,15z/data=!3d1!4d2", "https://www.google.com/maps?q=0,0", "https://www.google.com/maps?q=%2B31+20+1234567",
            "https://www.google.com/maps?q=9F469J7J%2BXX", "https://www.google.com/maps?q=9F469J7J+XX",
        )
        for (l in links) {
            val a = runCatching { MapLinks.parse(l, ref) }.getOrElse { "THROWS $it" }
            val b = runCatching { SharedText.open(l, null, null, ref) }.getOrElse { "THROWS $it" }
            out.append("LINK  $l\n   parse=$a\n   open=$b\n")
        }
        val texts = listOf(
            "Meet me at 52.3731, 4.8922 tonight", "Dinner at 7.30, 8.45 pm", "Rijksmuseum, Museumstraat 1, Amsterdam", "https://maps.app.goo.gl/xyz Cafe Foo", "lat 52.3731 lon 4.8922",
            "52.37N 4.89E", "🍕", "   ", "9F469J7J+XX", "7J7J+XX Amsterdam", "XXXXXXXX+XX", "52,3731 4,8922", "52,3731, 4,8922", "4.8922, 52.3731", "95, 200", "52.3731 4.8922", "52.3731,4.8922",
            "52°22'23\"N 4°53'32\"E", "52 22 23 N 4 53 32 E", "N 52.3731 E 4.8922", "-33.8688, 151.2093", "Total: 10.50, 20.75 EUR", "ETA 12.45, 13.15", "https://www.google.com/maps/place/Dam", "(52.3731, 4.8922)",
            "52.3731°N, 4.8922°E", "52.3731 N, 4.8922 E", "52.3731N/4.8922E", "52.3731,-4.8922", "+52.3731, +4.8922", "5.2373e1, 4.8922", "52.3731;4.8922",
        )
        for (t in texts) {
            val a = runCatching { SharedText.resolve(t, null, ref) }.getOrElse { "THROWS $it" }
            val c = runCatching { CoordinateText.find(t) }.getOrElse { "THROWS $it" }
            out.append("TEXT  '$t'\n   resolve=$a\n   coordFind=$c\n")
        }
        for (code in listOf("9F469J7J+XX", "XXXXXXXX+XX", "9F46+", "7J7J+XX", "7J7J+X", "8FVC9G8F+6X", "8FVC0000+", "+", "9F469J7J+", "9F469J7J+X", "9f469j7j+xx", "9F469J7J+XXX", "9G000000+", "CCCCCCCC+CC", "22222222+22", "7J7J+XX AMSTERDAM")) {
            out.append("PLUS '$code' full=${PlusCode.isFull(code)} short=${PlusCode.isShort(code)} decode=${PlusCode.decode(code)} recover=${PlusCode.recover(code, 52.37, 4.89)}\n")
        }
        out.append("PLUS encode(52.3731,4.8922)=${PlusCode.encode(52.3731, 4.8922)} encode(90,0)=${PlusCode.encode(90.0, 0.0)} encode(-90,-180)=${PlusCode.encode(-90.0, -180.0)} encode(0,180)=${PlusCode.encode(0.0, 180.0)} encode(NaN)=${PlusCode.encode(Double.NaN, 0.0)} encode(95,200)=${PlusCode.encode(95.0, 200.0)}\n")
        val metric = Units(UnitSystem.METRIC)
        val imp = Units(UnitSystem.IMPERIAL, "US")
        for (m in listOf(0.0, 4.9, 5.0, 94.9, 99.5, 100.0, 297.0, 299.0, 975.0, 990.0, 994.0, 995.0, 999.0, 999.9, 1000.0, 1049.0, 1050.0, 9949.0, 9950.0, 9990.0, 10000.0, 10499.0, 10500.0, 99999.0, 1_000_000.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            out.append("DIST ${m}m metric='${metric.distance(m)}' imperial='${imp.distance(m)}' road='${metric.roadDistance(m)}'\n")
        }
        for (s in listOf(0.0, 29.0, 30.0, 59.0, 89.0, 90.0, 3540.0, 3570.0, 3599.0, 3600.0, 3659.0, 86399.0, 90000.0, -3.0, Double.NaN)) {
            out.append("DUR ${s}s '${runCatching { metric.duration(s) }.getOrElse { "THROWS $it" }}'\n")
        }
        File("/tmp/claude-0/-home-user-orbit/d9754b0d-78af-5bb0-b6ac-6ccc5151c97a/scratchpad/qa/user/parsers.txt").also { it.parentFile.mkdirs() }.writeText(out.toString())
    }
}
