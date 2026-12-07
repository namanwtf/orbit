package org.orbitmaps.app.trip

import org.orbitmaps.app.nav.TravelMode
import java.util.Currency
import java.util.Locale

/** What the vehicle burns. Petrol and diesel are priced per litre, CNG per kg, electric per kWh. */
enum class FuelType(val label: String) {
    PETROL("Petrol"),
    DIESEL("Diesel"),
    CNG("CNG"),
    ELECTRIC("Electric"),
    ;

    companion object {
        fun parse(stored: String?): FuelType = entries.firstOrNull { it.name == stored } ?: PETROL
    }
}

/**
 * The user's vehicle for trip cost. [per100] is the consumption in one fixed
 * unit whatever the display units are: litres, kg or kWh per 100 km;
 * [price] is the price of one litre, kg or kWh. Both are null until set.
 */
data class Vehicle(
    val fuel: FuelType = FuelType.PETROL,
    val per100: Double? = null,
    val price: Double? = null,
    /** Currency symbol typed by the user; blank = from the phone's region (FuelCost.homeSymbol). */
    val symbol: String = "",
) {
    /** Cost is shown only once consumption and price are both set. */
    val ready: Boolean get() = per100 != null && per100 > 0 && price != null && price >= 0
}

/** Pure cost maths and number formatting for the trip cost (no Android). */
object FuelCost {
    private const val KM_PER_MILE = 1.609344
    private const val LITRES_PER_US_GALLON = 3.785411784
    private const val MPG_FACTOR = 100.0 * LITRES_PER_US_GALLON / KM_PER_MILE // L/100km = this / mpg

    /**
     * Whether a trip in [mode] has a fuel cost from the vehicle in Settings: only a car trip. The
     * vehicle's consumption is the car's (there is no two-wheeler consumption to use), and a
     * bicycle or a walk burns no fuel, so those show no cost rather than the car's.
     */
    fun appliesTo(mode: TravelMode): Boolean = mode == TravelMode.DRIVE

    /** Fuel cost of [distanceM] metres travelled in [mode]; null when it has none ([appliesTo]) or the vehicle is not set up. */
    fun cost(distanceM: Double, v: Vehicle, mode: TravelMode): Double? = if (appliesTo(mode)) cost(distanceM, v) else null

    /** Fuel or energy cost of [distanceM] metres, in the price's currency; null when the vehicle is not set up or the distance is unusable. */
    fun cost(distanceM: Double, v: Vehicle): Double? {
        if (!v.ready || !distanceM.isFinite() || distanceM < 0) return null
        return distanceM / 1000.0 * v.per100!! / 100.0 * v.price!!
    }

    /** The unit label of the consumption field for [fuel] in the display system. */
    fun consumptionUnit(fuel: FuelType, imperial: Boolean): String = when (fuel) {
        FuelType.PETROL, FuelType.DIESEL -> if (imperial) "mpg" else "km/l"
        FuelType.CNG -> if (imperial) "mi/kg" else "km/kg"
        FuelType.ELECTRIC -> if (imperial) "kWh/100 mi" else "kWh/100 km"
    }

    /** The unit label of the price field. */
    fun priceUnit(fuel: FuelType, imperial: Boolean): String = when (fuel) {
        FuelType.PETROL, FuelType.DIESEL -> if (imperial) "gallon" else "litre"
        FuelType.CNG -> "kg"
        FuelType.ELECTRIC -> "kWh"
    }

    /** The number the user typed in [consumptionUnit] to the fixed per-100-km unit; null for a value that cannot be a consumption. */
    fun toPer100(fuel: FuelType, imperial: Boolean, shown: Double): Double? {
        if (!shown.isFinite() || shown <= 0) return null
        return when (fuel) {
            FuelType.PETROL, FuelType.DIESEL -> if (imperial) MPG_FACTOR / shown else 100.0 / shown
            FuelType.CNG -> if (imperial) 100.0 / (KM_PER_MILE * shown) else 100.0 / shown
            FuelType.ELECTRIC -> if (imperial) shown / KM_PER_MILE else shown
        }
    }

    /** The inverse of [toPer100]: what the field shows for a stored consumption. */
    fun fromPer100(fuel: FuelType, imperial: Boolean, per100: Double): Double = when (fuel) {
        FuelType.PETROL, FuelType.DIESEL -> if (imperial) MPG_FACTOR / per100 else 100.0 / per100
        FuelType.CNG -> if (imperial) 100.0 / (KM_PER_MILE * per100) else 100.0 / per100
        FuelType.ELECTRIC -> if (imperial) per100 * KM_PER_MILE else per100
    }

    /** The price typed per [priceUnit] to the stored price per litre / kg / kWh. */
    fun toUnitPrice(fuel: FuelType, imperial: Boolean, shown: Double): Double? {
        if (!shown.isFinite() || shown < 0) return null
        return if (imperial && (fuel == FuelType.PETROL || fuel == FuelType.DIESEL)) shown / LITRES_PER_US_GALLON else shown
    }

    fun fromUnitPrice(fuel: FuelType, imperial: Boolean, price: Double): Double =
        if (imperial && (fuel == FuelType.PETROL || fuel == FuelType.DIESEL)) price * LITRES_PER_US_GALLON else price

    /** A number typed in a field: a comma or a dot decimal, no grouping; null for anything else. */
    fun parseNumber(text: String): Double? {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return null
        return t.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** A number for a field: at most [decimals] decimals, no trailing zeros, dot decimal. */
    fun field(value: Double, decimals: Int = 2): String {
        val s = String.format(Locale.ROOT, "%.${decimals}f", value)
        return if ('.' in s) s.trimEnd('0').trimEnd('.') else s
    }

    /** "₹420", "$12.5", or just "420" with no symbol. Whole units from 20 up, one decimal below. */
    fun money(amount: Double, symbol: String?): String {
        val n = if (amount >= 20) Math.round(amount).toString() else String.format(Locale.ROOT, "%.1f", amount).removeSuffix(".0")
        return (symbol?.trim().orEmpty()) + n
    }

    /** Currency symbols for common countries; others fall back to the JDK's currency code for the country. */
    private val SYMBOLS = mapOf(
        "IN" to "₹", "US" to "$", "CA" to "$", "AU" to "$", "NZ" to "$", "SG" to "$", "HK" to "$", "MX" to "$",
        "GB" to "£", "IE" to "€", "JP" to "¥", "CN" to "¥", "KR" to "₩", "TH" to "฿", "VN" to "₫", "PH" to "₱",
        "ID" to "Rp", "MY" to "RM", "PK" to "Rs", "LK" to "Rs", "NP" to "Rs", "BD" to "৳", "TR" to "₺", "RU" to "₽",
        "UA" to "₴", "PL" to "zł", "CZ" to "Kč", "HU" to "Ft", "CH" to "CHF", "SE" to "kr", "NO" to "kr", "DK" to "kr",
        "BR" to "R$", "ZA" to "R", "NG" to "₦", "KE" to "KSh", "EG" to "E£", "AE" to "AED", "SA" to "SAR", "IL" to "₪",
        "DE" to "€", "FR" to "€", "IT" to "€", "ES" to "€", "PT" to "€", "NL" to "€", "BE" to "€", "AT" to "€", "FI" to "€",
        "GR" to "€", "LU" to "€", "SK" to "€", "SI" to "€", "EE" to "€", "LV" to "€", "LT" to "€", "HR" to "€", "MT" to "€", "CY" to "€",
    )

    /** The symbol for an ISO country code, or null when unknown (the cost is then a plain number). */
    fun symbolFor(country: String?): String? {
        val cc = country?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 } ?: return null
        SYMBOLS[cc]?.let { return it }
        return runCatching { Currency.getInstance(Locale("", cc)).currencyCode }.getOrNull()
    }

    /** The symbol cost is shown with: the user's own, else the country's, else none. */
    fun symbol(v: Vehicle, country: String?): String = v.symbol.trim().ifEmpty { symbolFor(country).orEmpty() }

    /**
     * The symbol for the user's own prices: the one they typed, else the currency of the phone's
     * region ([locale]). Not the country the phone is in now: prices are typed in the user's own
     * currency, and a drive abroad does not change them.
     */
    fun homeSymbol(v: Vehicle, locale: Locale = Locale.getDefault()): String = symbol(v, locale.country)

    /**
     * The facts line under a route option: "≈ ₹420 fuel · 2 tolls". [tolls] is
     * null when the pack cannot count them: they are then left out rather
     * than shown as none. Null when there is nothing to say.
     */
    fun summary(costText: String?, tolls: Int?): String? {
        val parts = buildList {
            if (costText != null) add("≈ $costText fuel")
            if (tolls != null && tolls > 0) add(if (tolls == 1) "1 toll" else "$tolls tolls")
        }
        return parts.joinToString(" · ").ifEmpty { null }
    }
}
