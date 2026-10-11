package app.squitter.domain

import java.util.Locale

/** Silhouette families. Each maps to one icon drawn in `ui.map.AircraftIcons`. */
enum class AircraftShape(val scale: Double) {
    QUAD_JET(1.25),
    WIDEBODY(1.15),
    NARROWBODY(0.95),
    REAR_JET(0.8),
    TURBOPROP(0.85),
    LIGHT_TWIN(0.7),
    LIGHT_SINGLE(0.62),
    HELICOPTER(0.75),
    FIGHTER(0.8),
    MIL_TRANSPORT(1.15),
    GLIDER(0.7),
    PARAGLIDER(0.6),
    BALLOON(0.6),
    DRONE(0.65),
    GROUND(0.5),
    UNKNOWN(0.8),
}

/**
 * Maps ICAO type designators to a silhouette. Explicit lists cover common and military
 * types; anything else falls back on the ADS-B emitter category and the type description.
 */
object TypeShapes {
    private val byType: Map<String, AircraftShape> = buildMap {
        fun put(shape: AircraftShape, vararg types: String) = types.forEach { put(it, shape) }
        put(
            AircraftShape.QUAD_JET,
            "A388", "A380", "B741", "B742", "B743", "B744", "B748", "B74S", "B74R", "BLCF", "A342", "A343", "A345",
            "A346", "A124", "A225", "IL96", "IL76", "IL78", "E3TF", "E3CF", "E6", "K35R", "K35E", "K35T", "R135",
            "C135", "VC25", "E4", "B52", "BA11", "VC10", "DC8", "B703", "B707", "C5", "C5M", "C17", "AN22",
        )
        put(
            AircraftShape.WIDEBODY,
            "A306", "A30B", "A310", "A332", "A333", "A337", "A338", "A339", "A359", "A35K", "A3ST", "B762", "B763",
            "B764", "B772", "B773", "B77L", "B77W", "B778", "B779", "B788", "B789", "B78X", "MD11", "DC10", "KC10",
            "KC46", "L101", "IL86", "IL62",
        )
        put(
            AircraftShape.NARROWBODY,
            "A318", "A319", "A320", "A321", "A19N", "A20N", "A21N", "B731", "B732", "B733", "B734", "B735", "B736",
            "B737", "B738", "B739", "B37M", "B38M", "B39M", "B3XM", "B752", "B753", "B712", "MD80", "MD81", "MD82",
            "MD83", "MD87", "MD88", "MD90", "BCS1", "BCS3", "E170", "E75L", "E75S", "E190", "E195", "E290", "E295",
            "C919", "SU95", "T204", "TU54", "A148", "BA46", "B461", "B462", "B463", "RJ70", "RJ85", "RJ1H", "P8",
            "E737", "C40",
        )
        put(
            AircraftShape.REAR_JET,
            "CRJ1", "CRJ2", "CRJ7", "CRJ9", "CRJX", "E135", "E145", "E35L", "E45X", "F28", "F70", "F100", "DC93",
            "DC95", "GLF2", "GLF3", "GLF4", "GLF5", "GLF6", "GLF7", "G150", "G280", "GLEX", "GL5T", "GL7T", "GLXS",
            "CL30", "CL35", "CL60", "C25A", "C25B", "C25C", "C25M", "C500", "C501", "C510", "C525", "C550", "C560",
            "C56X", "C650", "C680", "C68A", "C700", "C750", "LJ35", "LJ40", "LJ45", "LJ60", "LJ75", "E50P", "E55P",
            "E545", "E550", "FA10", "FA20", "FA50", "FA7X", "FA8X", "F900", "F2TH", "H25B", "H25C", "PRM1", "HDJT",
            "SF50", "EA50", "BE40", "ASTR", "GALX", "WW24",
        )
        put(
            AircraftShape.TURBOPROP,
            "AT43", "AT45", "AT46", "AT72", "AT75", "AT76", "DH8A", "DH8B", "DH8C", "DH8D", "SF34", "SB20", "JS31",
            "JS32", "JS41", "D328", "E120", "F50", "F27", "SW4", "B190", "BE20", "BE30", "BE35", "B350", "BE9L",
            "PC12", "PC24", "C208", "C210", "TBM7", "TBM8", "TBM9", "P180", "L410", "AN24", "AN26", "AN28", "AN30",
            "AN32", "AN12", "C295", "CN35", "Y12", "MA60", "DHC6", "DHC7", "SB39", "P3", "EP3", "E2", "C2",
        )
        put(AircraftShape.MIL_TRANSPORT, "C130", "C30J", "A400", "KC39", "C160", "C27J", "AN70", "Y20", "KC2")
        put(
            AircraftShape.LIGHT_TWIN,
            "PA34", "PA31", "PA44", "PA23", "PA30", "PA60", "BE55", "BE58", "BE60", "BE76", "C310", "C340", "C402",
            "C404", "C414", "C421", "C441", "DA42", "DA62", "P68", "AC50", "AEST", "TB21",
        )
        put(
            AircraftShape.LIGHT_SINGLE,
            "C150", "C152", "C162", "C170", "C172", "C177", "C182", "C185", "C195", "C206", "C207", "P28A", "P28B",
            "P28R", "P28T", "P32R", "P32T", "PA18", "PA22", "PA24", "PA28", "PA32", "PA38", "PA46", "M20P", "M20T",
            "SR20", "SR22", "S22T", "DA20", "DA40", "BE33", "BE36", "BE23", "AA1", "AA5", "RV4", "RV6", "RV7", "RV8",
            "RV9", "RV10", "RV12", "RV14", "J3", "CH60", "CH7A", "TB10", "TB20", "DR40", "ULAC", "PC6T", "C77R",
            "COL3", "COL4", "G115", "TOBA", "AT3", "AT5",
        )
        put(
            AircraftShape.HELICOPTER,
            "R22", "R44", "R66", "EC20", "EC25", "EC30", "EC35", "EC45", "EC55", "EC75", "EC120", "EC135", "EC145",
            "H125", "H130", "H135", "H145", "H155", "H160", "H175", "H215", "H225", "AS32", "AS50", "AS55", "AS65",
            "A109", "A119", "A139", "A169", "A189", "AW09", "B06", "B06T", "B105", "B212", "B222", "B230", "B407",
            "B412", "B427", "B429", "B430", "B505", "S76", "S92", "H60", "S61", "S64", "UH1", "UH1Y", "H47", "CH47",
            "H53", "H53S", "AH1", "AH64", "H64", "NH90", "EH10", "MI8", "MI17", "MI24", "MI26", "KA27", "KA52",
            "LYNX", "PUMA", "GAZL", "MD52", "MD60", "MD90H", "EXPL", "BK17", "TIGR", "V22",
        )
        put(
            AircraftShape.FIGHTER,
            "F16", "F15", "F18", "F18S", "F14", "F22", "F35", "F5", "F4", "F117", "A10", "EUFI", "RFAL", "TOR", "GRIF",
            "HAWK", "T38", "T45", "T7", "M346", "L39", "L159", "MG29", "SU27", "SU30", "SU34", "SU35", "SU57", "J10",
            "J20", "JF17", "MIR2", "M2000", "TEX2", "PC21", "PC9", "PC7", "T6", "AJET", "A4", "AV8B", "HAR", "B1", "B2",
            "SR71", "U2", "TU22",
        )
        put(AircraftShape.GLIDER, "GLID", "ASK21", "AS21", "ASW2", "LS8", "DG80", "DUOD", "ARCP", "VENT", "DISC", "G103", "S10S")
        put(AircraftShape.BALLOON, "BALL", "SHIP", "BLMP", "A150", "ZEP")
        put(AircraftShape.DRONE, "Q4", "Q9", "Q1", "HRON", "UAV", "TB2")
    }

    fun shapeFor(ac: Aircraft): AircraftShape {
        // OGN uses B3/B4 for parachutes, hang gliders and paragliders; ADS-B's B4 is mostly microlights.
        if (ac.isOgn && (ac.category == "B3" || ac.category == "B4")) return AircraftShape.PARAGLIDER
        ac.typeCode?.uppercase(Locale.ROOT)?.let { t -> byType[t]?.let { return it } }
        return when (ac.category) {
            "A1" -> AircraftShape.LIGHT_SINGLE
            "A2" -> AircraftShape.REAR_JET
            "A3" -> AircraftShape.NARROWBODY
            "A4" -> AircraftShape.NARROWBODY
            "A5" -> AircraftShape.WIDEBODY
            "A6" -> AircraftShape.FIGHTER
            "A7" -> AircraftShape.HELICOPTER
            "B1" -> AircraftShape.GLIDER
            "B2" -> AircraftShape.BALLOON
            "B6" -> AircraftShape.DRONE
            "C1", "C2", "C3", "C4", "C5" -> AircraftShape.GROUND
            else -> fromDescription(ac.typeDescription)
        }
    }

    private fun fromDescription(desc: String?): AircraftShape {
        val d = desc?.uppercase(Locale.ROOT) ?: return AircraftShape.UNKNOWN
        return when {
            "HELICOPTER" in d || "COPTER" in d -> AircraftShape.HELICOPTER
            "GLIDER" in d || "SAILPLANE" in d -> AircraftShape.GLIDER
            "BALLOON" in d || "AIRSHIP" in d -> AircraftShape.BALLOON
            "CESSNA" in d || "PIPER" in d || "CIRRUS" in d -> AircraftShape.LIGHT_SINGLE
            else -> AircraftShape.UNKNOWN
        }
    }
}

/** Altitude colour ramp in the spirit of tar1090: warm low, cool high. */
object AltitudeColors {
    const val GROUND = 0xFF8A93A0.toInt()
    const val UNKNOWN = 0xFFB0B7C2.toInt()

    /** Stops (feet → ARGB). */
    val STOPS: List<Pair<Int, Int>> = listOf(
        0 to 0xFFFF5A36.toInt(),
        2_000 to 0xFFFF9A2E.toInt(),
        6_000 to 0xFFFFD43A.toInt(),
        10_000 to 0xFF7EE04A.toInt(),
        20_000 to 0xFF2FD4C4.toInt(),
        30_000 to 0xFF4D8DFF.toInt(),
        40_000 to 0xFFB46CFF.toInt(),
        45_000 to 0xFFFF6AE6.toInt(),
    )

    fun colorFor(altitudeFt: Int?, onGround: Boolean): Int {
        if (onGround) return GROUND
        val alt = altitudeFt ?: return UNKNOWN
        if (alt <= STOPS.first().first) return STOPS.first().second
        for (i in 1 until STOPS.size) {
            val (a1, c1) = STOPS[i]
            if (alt <= a1) {
                val (a0, c0) = STOPS[i - 1]
                return lerp(c0, c1, (alt - a0).toFloat() / (a1 - a0))
            }
        }
        return STOPS.last().second
    }

    /** Coarse bucket used to merge trail segments of similar colour. */
    fun bucket(altitudeFt: Int?, onGround: Boolean): Int = when {
        onGround -> -1
        altitudeFt == null -> -2
        else -> (altitudeFt.coerceIn(0, 46_000) / 1_500)
    }

    fun bucketColor(bucket: Int): Int = when (bucket) {
        -1 -> GROUND
        -2 -> UNKNOWN
        else -> colorFor(bucket * 1_500 + 750, false)
    }

    private fun lerp(c0: Int, c1: Int, t: Float): Int {
        fun ch(c: Int, s: Int) = (c shr s) and 0xFF
        fun mix(s: Int) = (ch(c0, s) + (ch(c1, s) - ch(c0, s)) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    fun toHex(argb: Int): String = String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)
}
