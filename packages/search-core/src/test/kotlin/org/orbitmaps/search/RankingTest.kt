package org.orbitmaps.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Matching and ranking behaviours, each on a small hand-made Delhi NCR index. */
class RankingTest {
    private val noida150 = LngLat(77.481, 28.433)
    private val cp = LngLat(77.218, 28.632)

    private val index: SearchIndex = SearchIndex.Builder()
        .add("Connaught Place", "area", 77.2167, 28.6315, 70)
        .add("Prachin Hanuman Mandir", "worship", 77.2150, 28.6303, 45)
        .add("Hanuman Mandir", "worship", 77.2017, 28.6739, 45)
        .add("Hanuman Mandir", "worship", 77.3790, 28.4018, 45)
        .add("Sector 18", "area", 77.3260, 28.5700, 60)
        .add("McDonald's", "food", 77.3255, 28.5695, 30)
        .add("McDonald's", "food", 77.4900, 28.4400, 30)
        .add("DLF Cyber Hub", "landmark", 77.0892, 28.4963, 75)
        .add("Starbucks", "food", 77.0889, 28.4956, 30)
        .add("Starbucks", "food", 77.4820, 28.4340, 30)
        .add("Select Citywalk", "mall", 77.2196, 28.5285, 70)
        .add("Indian Oil", "fuel", 77.4800, 28.4400, 40)
        .add("HP", "fuel", 77.4000, 28.5000, 40)
        .add("HP World", "shop", 77.4700, 28.4300, 30)
        .add("SBI ATM", "amenity", 77.4820, 28.4330, 30)
        .add("Akshardham", "worship", 77.2773, 28.6127, 45)
        .add("Gurdwara Bangla Sahib", "worship", 77.2090, 28.6263, 45)
        .add("Bangla Sahib Road", "road", 77.2095, 28.6280, 30)
        .add("DLF Phase I", "area", 77.0937, 28.4743, 60)
        .add("DLF Phase 2", "area", 77.0890, 28.4880, 60)
        .add("R. K. Puram", "area", 77.1773, 28.5660, 60)
        .add("Kashmere Gate", "metro", 77.2280, 28.6670, 85)
        .add("Kashmere Gate ISBT", "station", 77.2280, 28.6676, 60)
        .add("ISBT", "stop", 77.2290, 28.6680, 35)
        .add("Netaji Subhash Place", "area", 77.1520, 28.6920, 50)
        .add("Greater Kailash I", "area", 77.2330, 28.5490, 50)
        .add("GK Traders", "shop", 77.4810, 28.4340, 30)
        .build()

    private fun top(q: String, near: LngLat = noida150, n: Int = 3) = index.search(q, near, n)

    private fun first(q: String, near: LngLat = noida150) = top(q, near).first()

    @Test
    fun aCategoryListsItsNearestPlaces() {
        val hits = top("petrol pump")
        assertEquals(listOf("Indian Oil", "HP"), hits.map { it.name }.take(2), hits.toString())
        assertEquals("SBI ATM", first("atm").name)
    }

    @Test
    fun wordsThatOnlySayNearbyAreDropped() {
        assertEquals("SBI ATM", first("atm near me").name)
        assertEquals("Indian Oil", first("nearest petrol pump").name)
    }

    @Test
    fun aNameWithACategoryFindsThatNameInTheCategory() {
        val hit = first("hp petrol pump")
        assertEquals("HP", hit.name)
        assertEquals("fuel", hit.kind)
    }

    @Test
    fun shortFormsAreSpeltOut() {
        assertEquals("Connaught Place", first("cp").name)
        assertEquals("Netaji Subhash Place", first("nsp").name)
        // the short form with a numeral, before a shop next to the user that has the short form in its name
        assertEquals("Greater Kailash I", first("gk 1").name)
    }

    @Test
    fun wordsWrittenAsOneOrSplitStillMatch() {
        assertEquals("DLF Cyber Hub", first("cyberhub").name)
        assertEquals("DLF Cyber Hub", first("cyberh").name) // still typing the second part
        assertEquals("Select Citywalk", first("select city walk").name)
    }

    @Test
    fun lettersInARowFormOneWord() {
        assertEquals("R. K. Puram", first("rk puram").name)
    }

    @Test
    fun arabicAndRomanNumeralsMeetInNames() {
        assertEquals("DLF Phase I", first("dlf phase 1").name)
        assertEquals("DLF Phase 2", first("dlf phase ii").name)
    }

    @Test
    fun oneTypoInALongWordStillRanksFirst() {
        assertEquals("Akshardham", first("akshardam").name)
    }

    @Test
    fun aWordThatSaysWhatThePlaceIsNeedNotBeTyped() {
        // "Gurdwara" names the kind of place: "bangla sahib" covers the gurdwara's name, not the road's "Road"
        assertEquals("Gurdwara Bangla Sahib", first("bangla sahib").name)
    }

    @Test
    fun aPlaceNamedLastIsWhereToLook() {
        // the McDonald's at Sector 18, not the one next to the user
        val hit = first("mcdonalds sector 18")
        assertEquals("McDonald's", hit.name)
        assertEquals(77.3255, hit.lon)
        // around it, nearness to it decides: the temple at CP, not the one 5 km away with the exact name
        val mandir = first("hanuman mandir cp")
        assertEquals("Prachin Hanuman Mandir", mandir.name, top("hanuman mandir cp").toString())
    }

    @Test
    fun aPlaceNamedFirstIsWhereToLookWhenNothingHasAllTheWords() {
        val hit = first("cyber hub starbucks")
        assertEquals("Starbucks", hit.name)
        assertEquals(77.0889, hit.lon)
        // a place with every word is the answer, not an "ISBT" near Kashmere Gate
        assertEquals("Kashmere Gate ISBT", first("kashmere gate isbt").name)
    }

    @Test
    fun afterAPlaceNamedFirstTheWordsMustBeAWholeName() {
        val idx = SearchIndex.Builder()
            .add("Artis", "landmark", 4.9127, 52.3673, 75)
            .add("Zooful", "shop", 4.9130, 52.3680, 25)
            .add("Starbucks", "food", 4.9131, 52.3671, 30)
            .build()
        val near = LngLat(4.8952, 52.3702)
        // "zoo" is a word of the shop's name, not its name: the zoo itself comes first
        assertEquals("Artis", idx.search("artis zoo", near).first().name)
        assertEquals("Starbucks", idx.search("artis starbucks", near).first().name)
    }

    @Test
    fun allPartsOfAWordWrittenAsOneMustMatch() {
        val idx = SearchIndex.Builder()
            .add("Amster Bar", "food", 4.90, 52.37, 30)
            .add("Delta Park", "park", 4.90, 52.37, 55)
            .add("Cyber Hub", "landmark", 4.95, 52.30, 75)
            .build()
        // "amster" + "d...": nothing has both, so the park with only a "d" word is not a result
        assertTrue(idx.search("amsterd", LngLat(4.9, 52.37)).none { it.name == "Delta Park" })
        assertEquals("Cyber Hub", idx.search("cyberhub").first().name)
    }

    @Test
    fun aQueryThatIsAPlacesWholeNameIsNotSearchedAroundAnotherPlace() {
        val idx = SearchIndex.Builder()
            .add("Amsterdam Zuid", "station", 4.8714, 52.3387, 85)
            .add("Zuid", "area", 4.8700, 52.3400, 70)
            .add("Amsterdam Bar", "food", 4.8701, 52.3401, 30)
            .add("Amsterdam", "city", 4.8924, 52.3731, 100)
            .build()
        assertEquals("Amsterdam Zuid", idx.search("amsterdam zuid", LngLat(4.89, 52.37)).first().name)
    }

    @Test
    fun aHousingSocietyIsFoundByItsName() {
        // As build_search_index.py writes them from OSM: societies mapped as a residential area
        // (Galaxy Vega) and as one building=yes node whose name says it is housing (Aditya
        // Celebrity Homes), and the roads, shops and areas around them sharing some of their words.
        val idx = SearchIndex.Builder()
            .add("Galaxy Vega", "residential", 77.45536, 28.59276, 40)
            .add("Galaxy Shoppe", "mall", 77.42596, 28.61957, 65)
            .add("Galaxy Plaza", "shop", 77.45100, 28.59000, 25)
            .add("Gaur City", "area", 77.42543, 28.61048, 70)
            .add("Aditya Celebrity Homes", "residential", 77.38395, 28.57072, 40)
            .add("Aditya Celebrity Inner Road", "road", 77.38370, 28.56936, 30)
            .add("Aditya Birla Store", "shop", 77.38500, 28.57200, 25)
            .add("Sector 76", "area", 77.38500, 28.56800, 70)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        val sector76 = LngLat(77.386, 28.566)
        // the exact name, from a few km away and from next door
        assertEquals("Galaxy Vega", idx.search("galaxy vega", noidaWest).first().name)
        assertEquals("Galaxy Vega", idx.search("galaxy vega", sector76).first().name)
        assertEquals("Galaxy Vega", idx.search("galaxy veg", noidaWest).first().name) // still typing
        // the society, not the road inside it named after it
        for (q in listOf("aditya celebrity homes", "aditya celebrity", "aditya celeb")) {
            for (near in listOf(sector76, noidaWest)) {
                val hits = idx.search(q, near, 3)
                assertEquals("Aditya Celebrity Homes", hits.first().name, "$q: $hits")
                assertEquals("residential", hits.first().kind)
            }
        }
        // a word for what the place is ("society", "apartments") need not be in its name
        assertEquals("Galaxy Vega", idx.search("galaxy vega society", noidaWest).first().name)
        assertEquals("Galaxy Vega", idx.search("galaxy vega apartments", sector76).first().name)
    }

    @Test
    fun aSocietyNamedOnlyByItsBuildingIsStillFoundByItsWholeName() {
        // a building=yes node the builder cannot tell is housing stays a modest "building"
        val idx = SearchIndex.Builder()
            .add("Aditya Celebrity", "building", 77.38395, 28.57072, 15)
            .add("Aditya Celebrity Inner Road", "road", 77.38370, 28.56936, 30)
            .build()
        assertEquals("Aditya Celebrity", idx.search("aditya celebrity", LngLat(77.386, 28.566)).first().name)
    }

    @Test
    fun aSocietyIsWhereToLookButNotACategoryPlace() {
        val idx = SearchIndex.Builder()
            .add("Galaxy Vega", "residential", 77.45536, 28.59276, 40)
            .add("Apollo Pharmacy", "amenity", 77.45560, 28.59300, 25)
            .add("Apollo Pharmacy", "amenity", 77.43010, 28.60010, 25)
            .add("Police Colony", "residential", 77.43020, 28.60020, 40)
            .add("Bisrakh Police Station", "amenity", 77.44000, 28.59500, 25)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        // "… galaxy vega": the pharmacy at the society, not the one next to the user
        assertEquals(77.4556, idx.search("apollo pharmacy galaxy vega", noidaWest).first().lon)
        // a society called "Police Colony" is not a police station
        val police = idx.search("police", noidaWest, 5)
        assertEquals("Bisrakh Police Station", police.first().name, police.toString())
    }

    @Test
    fun aPlaceQualifiedAfterACommaIsStillNamedByTheQuery() {
        val idx = SearchIndex.Builder()
            .add("Yatharth Hospital, Gautam Buddha Nagar", "hospital", 77.3900, 28.5600, 60)
            .add("Yatharth Hospital", "hospital", 77.5000, 28.4500, 60)
            .build()
        val sector62 = LngLat(77.36, 28.62)
        assertEquals("Yatharth Hospital, Gautam Buddha Nagar", idx.search("yatharth hospital", sector62).first().name)
    }

    @Test
    fun anAcronymOfThreeOrMoreLettersStandsForTheWholeName() {
        val idx = SearchIndex.Builder()
            .add("Gautam Buddha University", "education", 77.5360, 28.4240, 50)
            .add("Jaypee Institute of Information Technology", "education", 77.3680, 28.6300, 50)
            .add("Connaught Place", "area", 77.2167, 28.6315, 70)
            .add("Red Fort", "landmark", 77.2410, 28.6562, 88)
            .add("Cervena pevnost", "landmark", 77.2410, 28.6562, 88)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        assertEquals("Gautam Buddha University", idx.search("gbu", noidaWest).first().name)
        assertEquals("Jaypee Institute of Information Technology", idx.search("jiit", noidaWest).first().name) // "of" left out
        // two letters stand for too many names ("cp" is the lexicon's Connaught Place, not "Cervena pevnost")
        assertEquals("Connaught Place", idx.search("cp", noidaWest).first().name)
    }

    @Test
    fun aWordSayingWhatThePlaceIsBelongsToTheWordsBeforeIt() {
        val idx = SearchIndex.Builder()
            .add("Ambience Mall", "mall", 77.0968, 28.5048, 65)
            .add("Gurgaon Central Mall", "mall", 77.0300, 28.4600, 65)
            .add("Gurugram", "city", 77.0266, 28.4595, 100)
            .add("Gurgaon", "city", 77.0266, 28.4595, 100)
            .build()
        val hits = idx.search("ambience mall gurgaon", LngLat(77.43, 28.60), 3)
        assertEquals("Ambience Mall", hits.first().name, hits.toString())
    }

    @Test
    fun aCategoryWordMayEndThePlaceToLookAround() {
        // "market" is a category, but no market is called "starbucks": Khan Market is where to look
        val idx = SearchIndex.Builder()
            .add("Khan Market", "metro", 77.2283, 28.6030, 85)
            .add("Khanna Market", "mall", 77.2000, 28.6400, 55)
            .add("Starbucks", "food", 77.22706, 28.60086, 30)
            .add("Starbucks", "food", 77.0889, 28.4956, 30)
            .build()
        val hits = idx.search("starbucks khan market", LngLat(77.089, 28.495), 3)
        assertEquals(77.22706, hits.first().lon, hits.toString())
    }

    @Test
    fun thePlaceNamedFirstMaySayWhichOfThoseNamedLastIsMeant() {
        val idx = SearchIndex.Builder()
            .add("Indira Gandhi International Airport", "airport", 77.0971, 28.5554, 95)
            .add("Terminal 3", "airport", 77.0857, 28.5550, 95)
            .add("Terminal 1", "airport", 77.1210, 28.5620, 95)
            .add("Humayun's Tomb", "landmark", 77.2507, 28.5933, 88)
            .add("Humayun Museum", "landmark", 77.2451, 28.5938, 75)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        assertEquals("Terminal 3", idx.search("igi t3", noidaWest).first().name)
        assertEquals("Terminal 1", idx.search("igi terminal 1", noidaWest).first().name)
        // "Humayun's" is also "humayun": the tomb has both words, the museum only one
        val cp = LngLat(77.218, 28.632)
        assertEquals("Humayun's Tomb", idx.search("humayun tomb", cp).first().name)
        assertEquals("Humayun's Tomb", idx.search("humayun tomb ", cp).first().name)
    }

    @Test
    fun aBankIsFoundByItsShortName() {
        val idx = SearchIndex.Builder()
            .add("State Bank of India ATM", "amenity", 77.4700, 28.5700, 25)
            .add("SBI ATM", "amenity", 77.5800, 28.5000, 25)
            .add("HDFC Bank ATM", "amenity", 77.4650, 28.5750, 25)
            .add("HDFC ATM", "amenity", 77.5800, 28.4900, 25)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        assertEquals("State Bank of India ATM", idx.search("sbi atm", noidaWest).first().name)
        assertEquals("HDFC Bank ATM", idx.search("hdfc atm", noidaWest).first().name)
    }

    @Test
    fun everydayWordsForWhatPeopleLookFor() {
        val idx = SearchIndex.Builder()
            .add("Gupta Medical Store", "shop", 77.4310, 28.6010, 25)
            .add("Medical College", "education", 77.4300, 28.6000, 50)
            .add("Iron Gym", "amenity", 77.4320, 28.6020, 25)
            .add("Looks Unisex Salon", "shop", 77.4330, 28.6030, 25)
            .add("Shree Krishna PG", "hotel", 77.4340, 28.6040, 40)
            .add("Indian Oil", "fuel", 77.4350, 28.6050, 45)
            .add("Atta Market", "mall", 77.3260, 28.5700, 55)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        fun first(q: String) = idx.search(q, noidaWest).first().name
        assertEquals("Gupta Medical Store", first("dawai ki dukan"))
        assertEquals("Gupta Medical Store", first("medicine"))
        assertEquals("Iron Gym", first("gym"))
        assertEquals("Looks Unisex Salon", first("salon"))
        assertEquals("Shree Krishna PG", first("pg"))
        assertEquals("Indian Oil", first("petrol pump kahan hai"))
        assertEquals("Atta Market", first("market"))
    }

    @Test
    fun aStationComesAfterThePlaceItIsNamedAfter() {
        val idx = SearchIndex.Builder()
            .add("A.I.I.M.S.", "metro", 77.20781, 28.56686, 85)
            .add("All India Institute of Medical Sciences", "education", 77.21217, 28.56478, 50)
            .add("Delhi", "city", 77.2090, 28.6139, 100)
            .add("Sikandarpur", "metro", 77.0930, 28.4815, 85)
            .add("Sikandarpur Pond", "park", 77.0935, 28.4820, 55)
            .build()
        val noida18 = LngLat(77.3255, 28.570)
        val hits = idx.search("aiims delhi", noida18, 3)
        assertEquals(listOf("All India Institute of Medical Sciences", "A.I.I.M.S."), hits.map { it.name }.take(2), hits.toString())
        // unless the query asks for the station
        assertEquals("A.I.I.M.S.", idx.search("aiims metro", noida18).first().name)
        // a place the query names only in part is not what the station is named after
        assertEquals("Sikandarpur", idx.search("sikandarpur", noida18).first().name)
    }

    @Test
    fun aWordBeginningTheNamesOfSeveralPlacesAroundNamesThem() {
        fun index(societies: Int) = SearchIndex.Builder()
            .add("Amrapali", "shop", 77.2274, 28.6008, 25) // a jeweller 20 km away
            .apply {
                listOf("Amrapali Leisure Park" to 77.4400, "Amrapali Princely Estate" to 77.4250, "Amrapali Dream Valley" to 77.4350)
                    .take(societies).forEach { (name, lon) -> add(name, "residential", lon, 28.6050, 40) }
            }
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        // two societies around: the place called just that word
        assertEquals("Amrapali", index(2).search("amrapali", noidaWest).first().name)
        // a builder's three: those
        val hits = index(3).search("amrapali", noidaWest, 4)
        assertEquals("residential", hits.first().kind, hits.toString())    }

    @Test
    fun oneSiteUnderTwoNamesIsListedOnce() {
        val idx = SearchIndex.Builder()
            .add("Ambience Mall", "mall", 77.09679, 28.50418, 65)
            .add("Ambience Mall, Gurugram", "mall", 77.09690, 28.50430, 65)
            .add("Ambience Mall", "mall", 77.15491, 28.54117, 65) // Vasant Kunj: another mall
            .add("JIIT", "education", 77.36566, 28.51936, 50)
            .add("Jaypee Institute of Information Technology", "education", 77.36600, 28.51950, 50)
            .add("Jaypee Institute of Information Technology, Noida", "education", 77.37208, 28.63004, 50) // Sector 62
            .add("WeWork", "office", 77.08875, 28.50566, 34)
            .add("WeWork", "office", 77.09259, 28.48042, 34) // 2.8 km away: another centre
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        fun names(q: String) = idx.search(q, noidaWest, 5).map { "${it.name} ${it.lon}" }
        assertEquals(2, names("ambience mall").size, names("ambience mall").toString())
        assertEquals(2, names("jiit").size, names("jiit").toString())
        assertEquals(2, names("wework").size, names("wework").toString())
    }

    @Test
    fun namesJoinedBySlashAreAlternatives() {
        val idx = SearchIndex.Builder()
            .add("Fortis Memorial Research Institute / Fortis Vivekanand Hospital", "hospital", 77.07287, 28.45679, 60)
            .add("Fortis Hospital", "hospital", 77.16034, 28.51929, 60) // Vasant Kunj, in Delhi
            .add("Gurugram", "city", 77.0266, 28.4595, 100)
            .add("Gurgaon", "city", 77.0266, 28.4595, 100)
            .build()
        val hits = idx.search("fortis gurgaon", LngLat(77.43, 28.60), 3)
        assertEquals(77.07287, hits.first().lon, hits.toString())
    }

    @Test
    fun aPhraseMayStandForAnotherName() {
        val idx = SearchIndex.Builder()
            .add("Smart Bazaar", "shop", 77.4400, 28.6100, 25)
            .add("Reliance Smart", "shop", 77.1000, 28.7000, 25)
            .add("Reliance Trends", "shop", 77.4310, 28.6010, 25)
            .build()
        val noidaWest = LngLat(77.43, 28.60)
        val hits = idx.search("reliance smart", noidaWest, 3).map { it.name }
        assertEquals(listOf("Smart Bazaar", "Reliance Smart"), hits.take(2), hits.toString())
        assertEquals("Reliance Trends", idx.search("reliance trends", noidaWest).first().name)
    }

    @Test
    fun theNearestOfSeveralEqualNamesComesFirst() {
        val hits = top("starbucks")
        assertEquals(77.4820, hits.first().lon)
        assertTrue(hits.size == 2, hits.toString())
    }
}
