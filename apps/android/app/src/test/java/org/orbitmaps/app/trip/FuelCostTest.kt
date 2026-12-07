package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode
import java.io.File

class FuelCostTest {
    private val petrol = Vehicle(FuelType.PETROL, per100 = 100.0 / 15.0, price = 100.0) // 15 km/l at 100 per litre

    @Test
    fun costIsLitresTimesPrice() {
        // 150 km at 15 km/l = 10 l = 1000.
        assertEquals(1000.0, FuelCost.cost(150_000.0, petrol)!!, 1e-6)
        assertEquals(0.0, FuelCost.cost(0.0, petrol)!!, 0.0)
    }

    @Test
    fun noCostUntilConsumptionAndPriceAreSet() {
        assertNull(FuelCost.cost(10_000.0, Vehicle()))
        assertNull(FuelCost.cost(10_000.0, Vehicle(per100 = 7.0)))
        assertNull(FuelCost.cost(10_000.0, Vehicle(price = 100.0)))
        assertFalse(Vehicle(per100 = 0.0, price = 1.0).ready)
        assertTrue(Vehicle(per100 = 7.0, price = 0.0).ready)
        assertNull(FuelCost.cost(Double.NaN, petrol))
        assertNull(FuelCost.cost(-1.0, petrol))
    }

    @Test
    fun electricCostIsKwhTimesPrice() {
        val ev = Vehicle(FuelType.ELECTRIC, per100 = 16.0, price = 8.0)
        assertEquals(16.0 * 8.0 * 0.5, FuelCost.cost(50_000.0, ev)!!, 1e-6)
    }

    @Test
    fun metricConsumptionRoundTrips() {
        assertEquals(100.0 / 12.5, FuelCost.toPer100(FuelType.DIESEL, false, 12.5)!!, 1e-9)
        assertEquals(12.5, FuelCost.fromPer100(FuelType.DIESEL, false, 8.0), 1e-9)
        assertEquals(18.0, FuelCost.toPer100(FuelType.ELECTRIC, false, 18.0)!!, 0.0)
        assertEquals(100.0 / 30.0, FuelCost.toPer100(FuelType.CNG, false, 30.0)!!, 1e-9)
    }

    @Test
    fun mpgIsUsGallonsPerMile() {
        // 30 mpg = 7.84 l/100 km.
        assertEquals(7.8405, FuelCost.toPer100(FuelType.PETROL, true, 30.0)!!, 1e-3)
        for (mpg in listOf(18.0, 30.0, 52.5)) {
            assertEquals(mpg, FuelCost.fromPer100(FuelType.PETROL, true, FuelCost.toPer100(FuelType.PETROL, true, mpg)!!), 1e-9)
        }
        // 20 kWh per 100 mi = 12.43 kWh per 100 km.
        assertEquals(12.427, FuelCost.toPer100(FuelType.ELECTRIC, true, 20.0)!!, 1e-3)
    }

    @Test
    fun gallonPriceBecomesLitrePrice() {
        assertEquals(1.0, FuelCost.toUnitPrice(FuelType.PETROL, true, 3.785411784)!!, 1e-9)
        assertEquals(3.785411784, FuelCost.fromUnitPrice(FuelType.PETROL, true, 1.0), 1e-9)
        // Electric and CNG prices are never per gallon.
        assertEquals(0.3, FuelCost.toUnitPrice(FuelType.ELECTRIC, true, 0.3)!!, 0.0)
    }

    @Test
    fun badNumbersAreRejected() {
        assertNull(FuelCost.toPer100(FuelType.PETROL, false, 0.0))
        assertNull(FuelCost.toPer100(FuelType.PETROL, false, -3.0))
        assertNull(FuelCost.toUnitPrice(FuelType.PETROL, false, -1.0))
        assertNull(FuelCost.parseNumber(""))
        assertNull(FuelCost.parseNumber("abc"))
        assertNull(FuelCost.parseNumber("NaN"))
        assertEquals(94.5, FuelCost.parseNumber(" 94,5 ")!!, 0.0)
    }

    @Test
    fun moneyShowsWholeUnitsFromTwentyUp() {
        assertEquals("₹420", FuelCost.money(419.6, "₹"))
        assertEquals("₹12.5", FuelCost.money(12.5, "₹"))
        assertEquals("₹3", FuelCost.money(3.0, "₹"))
        assertEquals("420", FuelCost.money(420.2, null))
        assertEquals("420", FuelCost.money(420.2, " "))
    }

    @Test
    fun fieldTextHasNoTrailingZeros() {
        assertEquals("15", FuelCost.field(15.0, 1))
        assertEquals("15.3", FuelCost.field(15.26, 1))
        assertEquals("94.5", FuelCost.field(94.50, 2))
    }

    @Test
    fun symbolFollowsTheCountryUnlessTheUserTypedOne() {
        assertEquals("₹", FuelCost.symbolFor("IN"))
        assertEquals("₹", FuelCost.symbolFor("in"))
        assertEquals("€", FuelCost.symbolFor("NL"))
        assertEquals("£", FuelCost.symbolFor("GB"))
        assertNull(FuelCost.symbolFor(null))
        assertNull(FuelCost.symbolFor("X"))
        assertEquals("Rs", FuelCost.symbol(Vehicle(symbol = " Rs "), "IN"))
        assertEquals("₹", FuelCost.symbol(Vehicle(), "IN"))
        assertEquals("", FuelCost.symbol(Vehicle(), null))
    }

    @Test
    fun summaryNamesTollsOnlyWhenKnownAndPositive() {
        assertEquals("≈ ₹420 fuel · 2 tolls", FuelCost.summary("₹420", 2))
        assertEquals("≈ ₹420 fuel · 1 toll", FuelCost.summary("₹420", 1))
        assertEquals("≈ ₹420 fuel", FuelCost.summary("₹420", null))
        assertEquals("≈ ₹420 fuel", FuelCost.summary("₹420", 0))
        assertEquals("2 tolls", FuelCost.summary(null, 2))
        assertNull(FuelCost.summary(null, null))
    }

    @Test
    fun unitLabelsFollowTheUnitSetting() {
        assertEquals("km/l", FuelCost.consumptionUnit(FuelType.PETROL, false))
        assertEquals("mpg", FuelCost.consumptionUnit(FuelType.DIESEL, true))
        assertEquals("kWh/100 km", FuelCost.consumptionUnit(FuelType.ELECTRIC, false))
        assertEquals("kWh/100 mi", FuelCost.consumptionUnit(FuelType.ELECTRIC, true))
        assertEquals("litre", FuelCost.priceUnit(FuelType.PETROL, false))
        assertEquals("gallon", FuelCost.priceUnit(FuelType.PETROL, true))
        assertEquals("kg", FuelCost.priceUnit(FuelType.CNG, true))
    }

    @Test
    fun onlyACarTripHasAFuelCost() {
        // The vehicle in Settings is the car: a two-wheeler has no consumption of its own there, and a
        // bicycle or a walk burns no fuel, so none of them shows the car's cost.
        assertTrue(FuelCost.appliesTo(TravelMode.DRIVE))
        assertFalse(FuelCost.appliesTo(TravelMode.TWO_WHEELER))
        assertFalse(FuelCost.appliesTo(TravelMode.BIKE))
        assertFalse(FuelCost.appliesTo(TravelMode.WALK))
        assertEquals(1000.0, FuelCost.cost(150_000.0, petrol, TravelMode.DRIVE)!!, 1e-6)
        assertNull(FuelCost.cost(150_000.0, petrol, TravelMode.TWO_WHEELER))
        assertNull(FuelCost.cost(150_000.0, petrol, TravelMode.BIKE))
        assertNull(FuelCost.cost(150_000.0, petrol, TravelMode.WALK))
    }

    @Test
    fun theRouteSheetCostFollowsTheModeOfTheRoutesShown() {
        // Before: the cost was judged on the picked/saved mode, so routes of another mode carried a car cost.
        val sheet = listOf(File("src/main/java/org/orbitmaps/app/ui/RouteSheet.kt"), File("app/src/main/java/org/orbitmaps/app/ui/RouteSheet.kt"))
            .first { it.isFile }.readText()
        assertTrue(sheet.contains("val routesMode = routing.choice.mode"))
        assertTrue(sheet.contains("val showCost = FuelCost.appliesTo(routesMode) && vehicle.ready"))
        assertFalse(sheet.contains("travel.mode == TravelMode.DRIVE"))
    }
    @Test
    fun imperialCngIsMilesPerKgBothWays() {
        // 40 mi/kg = 64.37 km/kg = 1.5534 kg per 100 km.
        val per100 = FuelCost.toPer100(FuelType.CNG, true, 40.0)!!
        assertEquals(100.0 / (40.0 * 1.609344), per100, 1e-9)
        assertEquals(40.0, FuelCost.fromPer100(FuelType.CNG, true, per100), 1e-9)
        // The same car typed in km/kg gives the same stored consumption.
        assertEquals(FuelCost.toPer100(FuelType.CNG, false, 40.0 * 1.609344)!!, per100, 1e-9)
        // 100 mi at 40 mi/kg burns 2.5 kg: at 3 a kg that is 7.5.
        val v = Vehicle(FuelType.CNG, per100, 3.0)
        assertEquals(7.5, FuelCost.cost(100 * 1609.344, v)!!, 1e-9)
    }

    @Test
    fun imperialCngRoundTripsAnyValue() {
        for (shown in listOf(0.5, 12.0, 33.3, 80.0)) {
            val back = FuelCost.fromPer100(FuelType.CNG, true, FuelCost.toPer100(FuelType.CNG, true, shown)!!)
            assertEquals(shown, back, 1e-9)
        }
    }

    @Test
    fun theDefaultCurrencyIsTheHomeRegionsNotWhereThePhoneIs() {
        assertEquals("₹", FuelCost.homeSymbol(Vehicle(), java.util.Locale("en", "IN")))
        assertEquals("£", FuelCost.homeSymbol(Vehicle(), java.util.Locale("en", "GB")))
        // A symbol the user typed wins.
        assertEquals("Rs", FuelCost.homeSymbol(Vehicle(symbol = " Rs "), java.util.Locale("en", "GB")))
        assertEquals("", FuelCost.homeSymbol(Vehicle(), java.util.Locale("en")))
    }

    @Test
    fun theFuelSymbolInTheAppFollowsTheHomeRegion() {
        // Before: the blank symbol followed the country the phone was in (readCountry(origin())).
        val vm = listOf(File("src/main/java/org/orbitmaps/app/AppViewModel.kt"), File("app/src/main/java/org/orbitmaps/app/AppViewModel.kt"))
            .first { it.isFile }.readText()
        assertTrue(vm.contains("FuelCost.homeSymbol(v)"))
        assertFalse(vm.contains("FuelCost.symbol(v, readCountry(origin()))"))
    }
}
