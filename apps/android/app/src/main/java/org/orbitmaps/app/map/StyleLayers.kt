package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LayoutPropertyValue
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PaintPropertyValue
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer

/** A style property's value as MapLibre's Android API takes it. */
sealed interface LayerValue {
    /** An expression, as JSON. */
    data class Expr(val json: String) : LayerValue
    data class Text(val value: String) : LayerValue
    data class Num(val value: Float) : LayerValue
    data class Flag(val value: Boolean) : LayerValue
    data class Nums(val values: List<Float>) : LayerValue
    data class Texts(val values: List<String>) : LayerValue
}

/**
 * Reads a style layer's JSON values (pure, unit-tested): MapLibre for
 * Android adds layers as objects, not JSON, so a layer added in place (a
 * source re-pointed, [StylePlan]) is rebuilt from the same JSON the style was
 * loaded from. Every value of the exported styles must read
 * (StyleLayersTest), else the in-place change falls back to a reload.
 */
object LayerValues {
    /** Properties whose value is an array constant rather than an expression. */
    private val LITERAL_ARRAYS = setOf(
        "text-font", "text-offset", "icon-offset", "line-dasharray", "icon-text-fit-padding", "text-variable-anchor",
        "fill-translate", "line-translate", "icon-translate", "text-translate", "circle-translate", "fill-extrusion-translate",
        "text-writing-mode", "icon-padding",
    )

    /** Operators an array constant of those properties could be mistaken for. */
    private val OPERATORS = setOf("literal", "get", "match", "case", "coalesce", "step", "interpolate", "concat", "format", "to-string", "string", "array", "let", "var")

    /** [value] of property [name], or null when it cannot be expressed (a legacy {"stops": …} function). */
    fun of(name: String, value: Any?): LayerValue? = when (value) {
        is String -> LayerValue.Text(value)
        is Boolean -> LayerValue.Flag(value)
        is Number -> LayerValue.Num(value.toFloat())
        is JSONArray -> array(name, value)
        else -> null
    }

    private fun array(name: String, a: JSONArray): LayerValue? {
        val items = (0 until a.length()).map { a.opt(it) }
        val flat = items.none { it is JSONArray || it is JSONObject }
        val first = items.firstOrNull()
        val literal = flat && (name in LITERAL_ARRAYS || first !is String) && !(first is String && first in OPERATORS)
        return when {
            literal && items.all { it is Number } -> LayerValue.Nums(items.map { (it as Number).toFloat() })
            literal && items.all { it is String } -> LayerValue.Texts(items.map { it as String })
            first is String -> LayerValue.Expr(a.toString())
            else -> null
        }
    }

    /** Every paint and layout value of [layer], or null when one cannot be read. */
    fun all(layer: JSONObject): List<Pair<Boolean, Pair<String, LayerValue>>>? {
        val out = ArrayList<Pair<Boolean, Pair<String, LayerValue>>>()
        for ((paint, key) in listOf(true to "paint", false to "layout")) {
            val props = layer.optJSONObject(key) ?: continue
            for (name in props.keys()) {
                val v = of(name, props.opt(name)) ?: return null
                out.add(paint to (name to v))
            }
        }
        return out
    }
}

/** Builds MapLibre layer objects from style JSON ([LayerValues]); null for a layer it cannot build. */
object StyleLayers {
    fun create(spec: JSONObject): Layer? {
        val id = spec.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val source = spec.optString("source")
        val values = LayerValues.all(spec) ?: return null
        val sourceLayer = spec.optString("source-layer").takeIf { it.isNotEmpty() }
        val filter = spec.optJSONArray("filter")?.let { Expression.Converter.convert(it.toString()) }
        val layer: Layer = when (spec.optString("type")) {
            "fill" -> FillLayer(id, source).apply { sourceLayer?.let(::setSourceLayer); filter?.let(::setFilter) }
            "line" -> LineLayer(id, source).apply { sourceLayer?.let(::setSourceLayer); filter?.let(::setFilter) }
            "symbol" -> SymbolLayer(id, source).apply { sourceLayer?.let(::setSourceLayer); filter?.let(::setFilter) }
            "circle" -> CircleLayer(id, source).apply { sourceLayer?.let(::setSourceLayer); filter?.let(::setFilter) }
            "fill-extrusion" -> FillExtrusionLayer(id, source).apply { sourceLayer?.let(::setSourceLayer); filter?.let(::setFilter) }
            "background" -> BackgroundLayer(id)
            else -> return null
        }
        if (spec.has("minzoom")) layer.minZoom = spec.optDouble("minzoom").toFloat()
        if (spec.has("maxzoom")) layer.maxZoom = spec.optDouble("maxzoom").toFloat()
        val props: Array<PropertyValue<*>> = values.map { (paint, nv) ->
            val (name, v) = nv
            val value: Any = when (v) {
                is LayerValue.Expr -> Expression.Converter.convert(v.json)
                is LayerValue.Text -> v.value
                is LayerValue.Num -> v.value
                is LayerValue.Flag -> v.value
                is LayerValue.Nums -> v.values.toTypedArray()
                is LayerValue.Texts -> v.values.toTypedArray()
            }
            if (paint) PaintPropertyValue(name, value) else LayoutPropertyValue(name, value)
        }.toTypedArray()
        layer.setProperties(*props)
        return layer
    }
}
