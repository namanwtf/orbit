package org.orbitmaps.search

import java.io.Reader

/**
 * One pass over a region pack's search file:
 * `{"v":1|2|3, "tags":{tag:[positions]}, "loc":[localities], "items":[[name,kind,lon,lat,rank(,latin)(,details)]...]}`
 * (infra/scripts/build_search_index.py). The app's place index and the binary index writer
 * ([PackIndex.write]) both read packs through it, so they see the same rows.
 *
 * A row is passed on when it has at least five elements, a name, a longitude and a latitude;
 * an element of an unexpected type counts as missing. After the five fixed elements a string is
 * the Latin form and an object the details (the last of each wins).
 */
object PackJson {
    interface Sink {
        /** The `"v"` number. */
        fun version(v: Int) {}

        /** Whether a `"tags"` section here would be used; when false it is skipped. */
        val wantsTags: Boolean get() = false

        /** Whether the positions of [tag] are kept. */
        fun keepsTag(tag: String): Boolean = true

        /** The `"tags"` section (an object): each kept tag and its positions in `"items"`. */
        fun tags(section: Map<String, IntArray>) {}

        /** The `"loc"` section (an array): the localities the rows' details point at; a non-string is "". */
        fun loc(list: List<String>) {}

        /**
         * Row [index] (its position in `"items"`, counting every element). [name] is a buffer reused for the
         * next row; [details] is the row's details object as [JsonReader.nextValue] reads it.
         */
        fun row(index: Int, name: TextBuffer, kind: String, lon: Double, lat: Double, rank: Int, latin: String?, details: Map<*, *>?)
    }

    fun read(reader: Reader, sink: Sink) {
        val json = JsonReader(reader)
        val name = TextBuffer()
        var kind = ""
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "v" -> if (json.peekKind() == JsonReader.Kind.NUMBER) sink.version(json.nextDouble().toInt()) else json.skipValue()
                "items" -> {
                    json.beginArray()
                    var i = 0
                    while (json.hasNext()) kind = readItem(json, sink, i++, name, kind)
                    json.endArray()
                }
                "tags" -> readTags(json, sink)
                "loc" -> readLoc(json, sink)
                else -> json.skipValue()
            }
        }
        json.endObject()
    }

    private fun readLoc(json: JsonReader, sink: Sink) {
        if (json.peekKind() != JsonReader.Kind.ARRAY) {
            json.skipValue()
            return
        }
        val out = ArrayList<String>()
        json.beginArray()
        while (json.hasNext()) {
            if (json.peekKind() == JsonReader.Kind.STRING) {
                out.add(json.nextString())
            } else {
                json.skipValue()
                out.add("")
            }
        }
        json.endArray()
        sink.loc(out)
    }

    private fun readTags(json: JsonReader, sink: Sink) {
        if (json.peekKind() != JsonReader.Kind.OBJECT || !sink.wantsTags) {
            json.skipValue()
            return
        }
        val section = LinkedHashMap<String, IntArray>()
        json.beginObject()
        while (json.hasNext()) {
            val tag = json.nextName()
            if (json.peekKind() != JsonReader.Kind.ARRAY || !sink.keepsTag(tag)) {
                json.skipValue()
                continue
            }
            var out = IntArray(64)
            var n = 0
            json.beginArray()
            while (json.hasNext()) {
                if (json.peekKind() != JsonReader.Kind.NUMBER) {
                    json.skipValue()
                    continue
                }
                if (n == out.size) out = out.copyOf(n * 2)
                out[n++] = json.nextDouble().toInt()
            }
            json.endArray()
            section[tag] = out.copyOf(n)
        }
        json.endObject()
        sink.tags(section)
    }

    /** Reads one row; returns its kind (the next row's kind is read as this String when equal). */
    private fun readItem(json: JsonReader, sink: Sink, index: Int, name: TextBuffer, lastKind: String): String {
        if (json.peekKind() != JsonReader.Kind.ARRAY) {
            json.skipValue()
            return lastKind
        }
        json.beginArray()
        var size = 0
        var hasName = false
        var kind = ""
        var rowKind = lastKind
        var lon = 0.0
        var lat = 0.0
        var hasLon = false
        var hasLat = false
        var rank = 0
        var latin: String? = null
        var details: Map<*, *>? = null
        while (json.hasNext()) {
            val k = json.peekKind()
            when {
                size == 0 && k == JsonReader.Kind.STRING -> { json.nextString(name); hasName = true }
                size == 1 && k == JsonReader.Kind.STRING -> { kind = json.nextString(rowKind); rowKind = kind }
                size == 2 && k == JsonReader.Kind.NUMBER -> { lon = json.nextDouble(); hasLon = true }
                size == 3 && k == JsonReader.Kind.NUMBER -> { lat = json.nextDouble(); hasLat = true }
                size == 4 && k == JsonReader.Kind.NUMBER -> rank = json.nextDouble().toInt()
                size >= 5 && k == JsonReader.Kind.STRING -> latin = json.nextString()
                size >= 5 && k == JsonReader.Kind.OBJECT -> details = json.nextValue() as Map<*, *>
                else -> json.skipValue()
            }
            size++
        }
        json.endArray()
        if (size >= 5 && hasName && hasLon && hasLat) sink.row(index, name, kind, lon, lat, rank, latin, details)
        return rowKind
    }
}
