package org.orbitmaps.guidance.speed

import org.orbitmaps.guidance.SpeedUnit
import org.orbitmaps.guidance.SpeedUnit.KMH
import org.orbitmaps.guidance.SpeedUnit.MPH
import org.orbitmaps.guidance.speed.RoadClass.LIVING_STREET
import org.orbitmaps.guidance.speed.RoadClass.PRIMARY
import org.orbitmaps.guidance.speed.RoadClass.RESIDENTIAL
import org.orbitmaps.guidance.speed.RoadClass.SECONDARY
import org.orbitmaps.guidance.speed.RoadClass.SERVICE
import org.orbitmaps.guidance.speed.RoadClass.TERTIARY
import org.orbitmaps.guidance.speed.RoadClass.TRUNK
import org.orbitmaps.guidance.speed.RoadClass.UNCLASSIFIED
import kotlin.math.roundToInt

/**
 * Default (implicit) speed limits of one country, for passenger cars, in the
 * unit the country posts limits in.
 *
 * Policy, applied to every row:
 * - Where national law defines a default for a context, that legal default is
 *   used (it is what applies where no sign is posted).
 * - Where the law sets none (e.g. motorways that are always signed), the most
 *   common posted value is used and [confidence] is lowered via the resolver.
 * - Where the row is a deliberate simplification (US: no national rules, only
 *   state law), [approximate] is set and the app should say "approx." in UI.
 *
 * The primary source for every row is the OSM wiki page "Default speed limits"
 * (https://wiki.openstreetmap.org/wiki/Default_speed_limits), cross-checked
 * against the national rule named in [source].
 */
public data class CountryRule(
    val code: String,
    val unit: SpeedUnit,
    /** How much the row itself can be trusted (0..1), before per-road factors. */
    val confidence: Double,
    /** General default inside built-up areas. */
    val urban: Int,
    /** General default outside built-up areas (single carriageway). */
    val rural: Int,
    /** Motorway default; null with [motorwayAdvisory] set means no general limit. */
    val motorway: Int?,
    /** Advisory speed where motorways have no general limit (DE: 130). */
    val motorwayAdvisory: Int? = null,
    /** True when [motorway] is a typical posted value rather than a legal default. */
    val motorwaySignedOnly: Boolean = false,
    val urbanMotorway: Int? = null,
    /** Roads reserved for motor vehicles (`motorroad=yes`): Kraftfahrstraße, autoweg, route express. */
    val motorroad: Int? = null,
    /** Outside built-up areas on dual carriageways (physically separated directions). */
    val ruralDual: Int? = null,
    /** Outside built-up areas with two or more lanes in the direction of travel, not separated. */
    val ruralMultiLane: Int? = null,
    /** Inside built-up areas on roads with a single lane per direction (ES: 30). */
    val urbanSingleLane: Int? = null,
    /** Living streets / woonerf / shared zones, when the law gives a number. */
    val livingStreet: Int? = null,
    /** Value used for "walking pace" rules (`maxspeed=walk`, Schrittgeschwindigkeit). */
    val walk: Int = 7,
    val urbanByClass: Map<RoadClass, Int> = emptyMap(),
    val ruralByClass: Map<RoadClass, Int> = emptyMap(),
    val approximate: Boolean = false,
    /** Rural/urban defaults differ by region and no subdivision was given. */
    val variesBySubdivision: Boolean = false,
    val source: String,
)

/**
 * The table: 38 countries on every inhabited continent, plus subdivision
 * overrides where the rule really is regional (GB-WLS, BE regions, AU-WA/NT,
 * CA-QC). Values are in each row's own [CountryRule.unit].
 */
internal object CountryRules {
    private val rows: List<CountryRule> = listOf(
        // ---- Europe ----
        CountryRule(
            "NL", KMH, 0.85, urban = 50, rural = 80, motorway = 100, motorroad = 100, livingStreet = 15, walk = 15,
            // RVV 1990 art. 20-22: 50 inside / 80 outside built-up areas, autoweg 100,
            // autosnelweg 130 but 100 between 06:00 and 19:00 nationwide since 2020
            // (signed); 100 is what applies by day and the safe default. Woonerf:
            // "stapvoets", interpreted as about 15 km/h.
            source = "RVV 1990 art. 20-22; woonerf art. 45; motorway 100 by day since 16 March 2020",
        ),
        CountryRule(
            "DE", KMH, 0.9, urban = 50, rural = 100, motorway = null, motorwayAdvisory = 130, motorroad = 100,
            livingStreet = 7,
            // StVO §3(3): 50 / 100; Autobahn has no general limit, Richtgeschwindigkeit
            // 130 (Autobahn-Richtgeschwindigkeits-Verordnung); Kraftfahrstraße 100 outside
            // built-up areas only (same as rural). Verkehrsberuhigter Bereich: Schrittgeschwindigkeit.
            source = "StVO §3(3), §42 Anlage 3 Zeichen 325.1; Autobahn-Richtgeschwindigkeits-VO",
        ),
        CountryRule(
            "FR", KMH, 0.85, urban = 50, rural = 80, motorway = 130, urbanMotorway = 110, motorroad = 110,
            ruralDual = 110, ruralMultiLane = 90, livingStreet = 20,
            // Code de la route R413-2: 50 in agglomeration, 80 on bidirectional rural
            // roads without central separator (since 1 July 2018; some départements
            // restored 90 on signed sections), 90 with ≥2 lanes in one direction,
            // 110 on dual carriageways / routes express, 130 autoroute (110 in rain).
            // Zone de rencontre 20 (R110-2).
            source = "Code de la route R413-2, R110-2; décret 2018-487",
        ),
        CountryRule(
            "GB", MPH, 0.85, urban = 30, rural = 60, motorway = 70, ruralDual = 70, livingStreet = 20, walk = 4,
            // Road Traffic Regulation Act 1984 s.81 (restricted roads: street lighting,
            // 30 mph); national speed limit: 60 single, 70 dual, 70 motorway. Home zones
            // have no statutory number; 20 mph is the usual zone value (low confidence).
            source = "Road Traffic Regulation Act 1984 s.81-86; Highway Code rule 124",
        ),
        CountryRule(
            "IT", KMH, 0.85, urban = 50, rural = 90, motorway = 130, urbanMotorway = 130,
            ruralByClass = mapOf(TRUNK to 110),
            // Codice della strada art. 142: centri abitati 50, extraurbane secondarie e
            // locali 90, extraurbane principali 110 (usually tagged trunk), autostrade 130.
            source = "Codice della strada art. 142",
        ),
        CountryRule(
            "ES", KMH, 0.8, urban = 50, rural = 90, motorway = 120, ruralDual = 120, urbanSingleLane = 30,
            livingStreet = 20,
            urbanByClass = mapOf(RESIDENTIAL to 30, TERTIARY to 30, UNCLASSIFIED to 30, SERVICE to 20),
            // Reglamento General de Circulación art. 48 and 50 (RD 970/2020, in force
            // 11 May 2021): urban 50 with ≥2 lanes per direction, 30 with one lane per
            // direction, 20 on single-platform streets; autopistas y autovías 120,
            // carreteras convencionales 90 (since 2019).
            source = "Reglamento General de Circulación art. 48, 50; RD 970/2020",
        ),
        CountryRule(
            "PL", KMH, 0.85, urban = 50, rural = 90, motorway = 140, motorroad = 100, ruralDual = 100,
            livingStreet = 20,
            // Prawo o ruchu drogowym art. 20: obszar zabudowany 50 (day and night since
            // 2021), poza 90, dwujezdniowa z 2 pasami w każdym kierunku 100, ekspresowa
            // jednojezdniowa 100 / dwujezdniowa 120, autostrada 140; strefa zamieszkania 20.
            source = "Prawo o ruchu drogowym art. 20",
        ),
        CountryRule(
            "SE", KMH, 0.75, urban = 50, rural = 70, motorway = 110, motorwaySignedOnly = true, livingStreet = 7,
            // Trafikförordningen 3 kap. 17 §: 50 inom tättbebyggt område, 70 utanför;
            // motorways are always signed (110 or 120). Gångfartsområde: walking pace.
            source = "Trafikförordningen (1998:1276) 3 kap. 17 §",
        ),
        CountryRule(
            "CH", KMH, 0.9, urban = 50, rural = 80, motorway = 120, motorroad = 100, livingStreet = 20,
            // Verkehrsregelnverordnung VRV art. 4a: 50 / 80 / Autostrasse 100 /
            // Autobahn 120; Begegnungszone 20 (SSV art. 22b).
            source = "VRV art. 4a; SSV art. 22b",
        ),
        CountryRule(
            "AT", KMH, 0.9, urban = 50, rural = 100, motorway = 130, livingStreet = 5, walk = 5,
            // StVO 1960 §20(2): 50 Ortsgebiet, 100 Freiland, 130 Autobahn; Wohnstraße
            // Schrittgeschwindigkeit (§76b), Begegnungszone 20 (§76c, signed).
            source = "StVO 1960 §20(2), §76b, §76c",
        ),
        CountryRule(
            "BE", KMH, 0.6, urban = 50, rural = 70, motorway = 120, ruralDual = 120, livingStreet = 20,
            variesBySubdivision = true,
            // Code de la route / Wegcode art. 11: 50 in built-up areas (Brussels-Capital
            // 30 since 2021), outside: Flanders 70 (since 2017), Wallonia 90; ≥2×2 lanes
            // with median and motorways 120; woonerf / zone résidentielle 20 (art. 22bis).
            source = "Wegcode / Code de la route art. 11, 22bis; regional decrees",
        ),
        CountryRule(
            "DK", KMH, 0.85, urban = 50, rural = 80, motorway = 110, motorroad = 80, livingStreet = 15, walk = 15,
            // Færdselsloven §42: 50 / 80 / motorvej 110 (130 where signed); motortrafikvej
            // 80 by default; opholds- og legeområde 15.
            source = "Færdselsloven §42-43",
        ),
        CountryRule(
            "NO", KMH, 0.75, urban = 50, rural = 80, motorway = 100, motorwaySignedOnly = true, livingStreet = 7,
            // Trafikkreglene §13: 50 in tettbygd strøk, 80 elsewhere; motorways are
            // always signed (90-110). Gatetun: walking pace.
            source = "Trafikkregler for gående og kjørende §13",
        ),
        CountryRule(
            "FI", KMH, 0.75, urban = 50, rural = 80, motorway = 100, motorwaySignedOnly = true, livingStreet = 20,
            // Tieliikennelaki 729/2018 §103 and the general limits decision: 50 in
            // built-up areas, 80 elsewhere; motorways signed (120 summer / 100 winter).
            // Pihakatu 20.
            source = "Tieliikennelaki 729/2018; yleisrajoituspäätös",
        ),
        CountryRule(
            "PT", KMH, 0.85, urban = 50, rural = 90, motorway = 120, motorroad = 100,
            // Código da Estrada art. 27: 50 dentro das localidades, 90 fora, 100 vias
            // reservadas a automóveis e motociclos, 120 autoestradas.
            source = "Código da Estrada art. 27",
        ),
        CountryRule(
            "IE", KMH, 0.75, urban = 50, rural = 80, motorway = 120,
            ruralByClass = mapOf(TRUNK to 100, PRIMARY to 100, TERTIARY to 60, UNCLASSIFIED to 60, RESIDENTIAL to 60, SERVICE to 60),
            // Road Traffic Act 2004 s.5-9: built-up 50, regional 80, national roads 100
            // (OSM trunk/primary), motorway 120; local roads 60 since February 2025.
            source = "Road Traffic Act 2004 s.5-9; Road Traffic Act 2024 (local roads 60)",
        ),
        CountryRule(
            "CZ", KMH, 0.85, urban = 50, rural = 90, motorway = 130, urbanMotorway = 80, motorroad = 110,
            livingStreet = 20,
            // Zákon 361/2000 Sb. §18: obec 50 (80 on motorways in a municipality), mimo
            // obec 90, silnice pro motorová vozidla 110, dálnice 130; obytná zóna 20.
            source = "Zákon č. 361/2000 Sb. §18, §39",
        ),
        CountryRule(
            "RU", KMH, 0.85, urban = 60, rural = 90, motorway = 110, livingStreet = 20,
            // ПДД РФ п. 10.2-10.3: населённые пункты 60, жилые зоны 20, вне 90,
            // автомагистрали 110.
            source = "Правила дорожного движения РФ п. 10.2-10.3",
        ),
        CountryRule(
            "TR", KMH, 0.75, urban = 50, rural = 90, motorway = 120, ruralDual = 110,
            // Karayolları Trafik Yönetmeliği md. 100: yerleşim yeri 50, iki yönlü
            // karayolu 90, bölünmüş yol 110, otoyol 120 (cars).
            source = "Karayolları Trafik Yönetmeliği md. 100",
        ),
        // ---- Africa ----
        CountryRule(
            "ZA", KMH, 0.85, urban = 60, rural = 100, motorway = 120,
            // National Road Traffic Regulations reg. 292: 60 urban, 100 outside urban
            // areas, 120 on freeways.
            source = "National Road Traffic Regulations 2000, reg. 292",
        ),
        CountryRule(
            "NG", KMH, 0.5, urban = 50, rural = 80, motorway = 100,
            // FRSC Nigeria Highway Code, cars: built-up areas 50, highways 80,
            // expressways 100. Enforcement and signage vary; moderate confidence.
            source = "FRSC Nigeria Highway Code (speed limits for private cars)",
        ),
        CountryRule(
            "KE", KMH, 0.45, urban = 50, rural = 100, motorway = 100, motorwaySignedOnly = true,
            // Traffic Act Cap. 403 s.42 and the Traffic Rules: 50 in urban areas, 100 on
            // open roads for cars; Nairobi Expressway is signed (80). Low confidence.
            source = "Traffic Act Cap. 403 s.42; Traffic Rules",
        ),
        CountryRule(
            "EG", KMH, 0.35, urban = 60, rural = 90, motorway = 100, motorwaySignedOnly = true,
            // Traffic Law 66/1973 as amended and executive regulations: 60 in cities, 90 on
            // regular highways, signed up to 100-120 on desert/ring roads. Low confidence.
            source = "Traffic Law 66/1973 (amended 2014) executive regulations",
        ),
        // ---- Asia ----
        CountryRule(
            "IN", KMH, 0.4, urban = 50, rural = 70, motorway = 100, urbanMotorway = 80, ruralDual = 100,
            urbanByClass = mapOf(TRUNK to 60, UNCLASSIFIED to 30, RESIDENTIAL to 30, LIVING_STREET to 20, SERVICE to 20),
            ruralByClass = mapOf(TERTIARY to 50, UNCLASSIFIED to 40, RESIDENTIAL to 30, LIVING_STREET to 20, SERVICE to 20),
            // MoRTH notification S.O. 4951(E), 6 April 2018 (M1 vehicles): expressways 120,
            // four-lane divided highways 100, roads within municipal limits 70, other
            // roads 70. States and cities notify lower limits, so every value here is
            // the conservative common posted value, not the national ceiling:
            // - expressways (highway=motorway): 100, what most are posted at for cars
            //   (120 is the ceiling, rarely signed); 80 inside built-up areas, where
            //   city stretches are posted lower than the open road;
            // - four-lane divided national highways (oneway trunk outside towns): 100;
            // - urban trunk roads (national highways and arterials through a city): 60,
            //   below the 70 municipal ceiling;
            // - other urban roads 50; unclassified and residential streets 30, as city
            //   notifications post colony and residential roads (Delhi: 30);
            // - minor roads keep low values outside towns too: the 70 of "other roads" is a
            //   ceiling for open highways, never what a village lane or a residential street
            //   is driven at, and a dense Indian suburb with few mapped shops can read as
            //   "rural" to the app. Tertiary 50, unclassified 40, residential 30, service
            //   and living streets 20, whatever the context.
            // Low confidence: the HUD shows these as estimates only.
            // Cross-checked against https://wiki.openstreetmap.org/wiki/Default_speed_limits (India).
            source = "MoRTH S.O. 4951(E) (2018); state and city notifications",
        ),
        CountryRule(
            "CN", KMH, 0.6, urban = 50, rural = 70, motorway = 120,
            urbanByClass = mapOf(RESIDENTIAL to 30, LIVING_STREET to 30, SERVICE to 30, UNCLASSIFIED to 30),
            ruralByClass = mapOf(RESIDENTIAL to 40, SERVICE to 40, UNCLASSIFIED to 40),
            // 道路交通安全法实施条例 第45-46条: roads without centre line 30 (city) /
            // 40 (highway); one lane per direction 50 / 70; expressway at most 120.
            // Multi-lane urban roads have no default and are signed.
            source = "道路交通安全法实施条例 第45、46、78条",
        ),
        CountryRule(
            "JP", KMH, 0.8, urban = 60, rural = 60, motorway = 100,
            urbanByClass = mapOf(RESIDENTIAL to 30, LIVING_STREET to 30, SERVICE to 30),
            ruralByClass = mapOf(RESIDENTIAL to 30, LIVING_STREET to 30, SERVICE to 30),
            // 道路交通法施行令 第11条: 法定速度 60 on general roads; 100 on expressways
            // (some sections signed 110/120). From 1 September 2026 general roads without a
            // centre line or median default to 30 (生活道路の法定速度30km/h); OSM
            // residential/service roads are the closest proxy for those.
            source = "道路交通法施行令 第11条, 第27条; 2026-09-01 生活道路 30 km/h",
        ),
        CountryRule(
            "KR", KMH, 0.7, urban = 50, rural = 60, motorway = 100, motorroad = 90, ruralMultiLane = 80,
            urbanByClass = mapOf(RESIDENTIAL to 30, LIVING_STREET to 30, SERVICE to 30),
            // 도로교통법 시행규칙 제19조 (안전속도 5030, 2021): urban 50, residential 30;
            // outside cities 60 (one lane per direction) / 80 (two or more); 자동차전용도로
            // 90; 고속도로 100 (signed up to 120).
            source = "도로교통법 시행규칙 제19조",
        ),
        CountryRule(
            "ID", KMH, 0.7, urban = 50, rural = 80, motorway = 100,
            urbanByClass = mapOf(RESIDENTIAL to 30, LIVING_STREET to 30, SERVICE to 30),
            // Peraturan Menteri Perhubungan PM 111/2015: jalan bebas hambatan 100 (min 60),
            // antarkota 80, kawasan perkotaan 50, kawasan permukiman 30.
            source = "Peraturan Menteri Perhubungan PM 111 Tahun 2015",
        ),
        CountryRule(
            "TH", KMH, 0.6, urban = 80, rural = 90, motorway = 120,
            // Land Traffic Act B.E. 2522 and the 2008 Ministerial Regulation: cars 80 in
            // Bangkok, Pattaya and municipal areas, 90 elsewhere; 120 on motorways
            // (Ministerial Regulation 2021). Many urban roads are signed far lower.
            source = "Land Traffic Act B.E. 2522 s.67; Ministerial Regulations 2008, 2021",
        ),
        CountryRule(
            "PH", KMH, 0.5, urban = 30, rural = 80, motorway = 100,
            urbanByClass = mapOf(TRUNK to 40, PRIMARY to 40, SECONDARY to 40),
            // Republic Act 4136 s.35: open country 80, through streets/boulevards 40, city
            // and municipal streets 30, crowded streets 20; expressways 100 (DOTr/TRB).
            source = "Republic Act No. 4136 s.35; DOTr-DPWH-TRB Joint Memorandum Circular 2018-001",
        ),
        // ---- Oceania ----
        CountryRule(
            "AU", KMH, 0.8, urban = 50, rural = 100, motorway = 110, motorwaySignedOnly = true, livingStreet = 10,
            variesBySubdivision = true,
            // Australian Road Rules r.25: default urban 50 (built-up area), elsewhere 100
            // (WA and NT 110); motorways are signed (100-110); shared zone 10 (r.24).
            source = "Australian Road Rules r.24-25; state road rules",
        ),
        CountryRule(
            "NZ", KMH, 0.8, urban = 50, rural = 100, motorway = 100,
            // Land Transport Rule: Setting of Speed Limits 2024: urban 50, rural 100;
            // some motorways and expressways signed 110.
            source = "Land Transport Rule: Setting of Speed Limits 2024",
        ),
        // ---- North and Central America ----
        CountryRule(
            "US", MPH, 0.35, urban = 25, rural = 55, motorway = 65, urbanMotorway = 55,
            urbanByClass = mapOf(PRIMARY to 35, SECONDARY to 35, TERTIARY to 30, TRUNK to 45, LIVING_STREET to 15, SERVICE to 15),
            ruralByClass = mapOf(TRUNK to 65, RESIDENTIAL to 25, SERVICE to 15),
            approximate = true,
            // There are no national limits; each state's code defines defaults (urban
            // district 25-30 mph, rural 55-65, interstates 55-85). These are state-agnostic
            // approximations of the common values and are always flagged approximate.
            source = "State vehicle codes; FHWA/IIHS state speed limit summaries (state-agnostic approximation)",
        ),
        CountryRule(
            "CA", KMH, 0.65, urban = 50, rural = 80, motorway = 100, variesBySubdivision = true,
            // Provincial Highway Traffic Acts: 50 in municipalities, 80 elsewhere (Quebec
            // 90 on numbered highways), 100 on freeways (110 posted on some in BC/ON).
            source = "Provincial Highway Traffic Acts (ON HTA s.128, BC MVA s.146, QC CSR art. 328)",
        ),
        CountryRule(
            "MX", KMH, 0.4, urban = 50, rural = 80, motorway = 110, urbanMotorway = 80, ruralDual = 90,
            urbanByClass = mapOf(SECONDARY to 40, TERTIARY to 40, RESIDENTIAL to 30, LIVING_STREET to 20, SERVICE to 20),
            // Ley General de Movilidad y Seguridad Vial (2022) art. 49 sets maxima: acceso
            // controlado 80 urban, arterials 50, collectors 40, local streets 30, shared
            // 10-20; federal highways 110 (Reglamento de Tránsito en Carreteras Federales).
            source = "Ley General de Movilidad y Seguridad Vial art. 49; Reglamento de Tránsito en Carreteras Federales",
        ),
        // ---- South America ----
        CountryRule(
            "BR", KMH, 0.7, urban = 60, rural = 100, motorway = 110, urbanMotorway = 80, ruralDual = 110,
            urbanByClass = mapOf(TRUNK to 80, SECONDARY to 40, TERTIARY to 40, RESIDENTIAL to 30, LIVING_STREET to 30, SERVICE to 30, UNCLASSIFIED to 30),
            ruralByClass = mapOf(UNCLASSIFIED to 60, RESIDENTIAL to 60, SERVICE to 60),
            // Código de Trânsito Brasileiro art. 61 (Lei 13.281/2016): urban trânsito
            // rápido 80, arterial 60, coletora 40, local 30; rural rodovias pista dupla 110,
            // pista simples 100, estradas (unpaved) 60.
            source = "Código de Trânsito Brasileiro art. 61",
        ),
        CountryRule(
            "AR", KMH, 0.65, urban = 40, rural = 110, motorway = 130, ruralDual = 120,
            urbanByClass = mapOf(TRUNK to 60, PRIMARY to 60, SECONDARY to 60),
            // Ley Nacional de Tránsito 24.449 art. 51: zona urbana calles 40, avenidas 60;
            // rutas 110 (cars), semiautopistas 120, autopistas 130.
            source = "Ley 24.449 art. 51",
        ),
        CountryRule(
            "CL", KMH, 0.75, urban = 50, rural = 100, motorway = 120,
            // Ley de Tránsito 18.290 art. 145-150 (urban 50 since Ley 21.103, 2018): rural
            // 100, autopistas 120.
            source = "Ley 18.290 art. 145-150; Ley 21.103",
        ),
    )

    private val byCode: Map<String, CountryRule> = rows.associateBy { it.code }

    /** Regional rules that differ from the country row. */
    private val subdivisions: Map<String, (CountryRule) -> CountryRule> = mapOf(
        // Wales: 20 mph default on restricted roads since 17 September 2023.
        "GB-WLS" to { r -> r.copy(urban = 20, confidence = 0.8, source = r.source + "; Restricted Roads (20 mph) (Wales) Order 2022") },
        "BE-VLG" to { r -> r.copy(rural = 70, confidence = 0.8, variesBySubdivision = false) },
        "BE-WAL" to { r -> r.copy(rural = 90, confidence = 0.8, variesBySubdivision = false) },
        // Brussels-Capital Region: 30 in the whole region since 1 January 2021.
        "BE-BRU" to { r -> r.copy(urban = 30, rural = 70, confidence = 0.8, variesBySubdivision = false) },
        "AU-WA" to { r -> r.copy(rural = 110, variesBySubdivision = false) },
        "AU-NT" to { r -> r.copy(rural = 110, variesBySubdivision = false) },
        "CA-QC" to { r -> r.copy(rural = 90, variesBySubdivision = false) },
    )

    /**
     * Fallback for countries without a row: the most common pattern worldwide
     * (50 urban / 80 rural / 100 motorway, km/h). Very low confidence.
     */
    private val world = CountryRule(
        "ZZ", KMH, 0.2, urban = 50, rural = 80, motorway = 100, motorwaySignedOnly = true,
        source = "worldwide fallback (most common default pattern)",
    )

    val supported: Set<String> get() = byCode.keys

    fun find(code: String): CountryRule? {
        val c = code.trim().uppercase()
        val base = byCode[c.substringBefore('-')] ?: return null
        val sub = subdivisions[c]
        return if (sub != null) sub(base) else base
    }

    fun findOrWorld(code: String, unit: SpeedUnit): CountryRule {
        find(code)?.let { return it }
        if (unit == KMH) return world
        fun mph(v: Int) = (unit.fromKmh(v.toDouble()) / 5).roundToInt() * 5
        return world.copy(unit = unit, urban = mph(50), rural = mph(80), motorway = mph(100))
    }
}
