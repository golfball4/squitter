package app.squitter.domain

import app.squitter.data.settings.AircraftFilter
import app.squitter.domain.PositionSource.MLAT
import java.util.Locale

private fun csv(text: String): List<String> =
    text.split(',', ' ', ';').map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }

/** Compiled form of [AircraftFilter] so per-aircraft checks don't re-split strings. */
class FilterMatcher(private val filter: AircraftFilter) {
    private val types = csv(filter.types)
    private val operators = csv(filter.operator)
    private val squawks = csv(filter.squawks)

    fun matches(ac: Aircraft): Boolean {
        if (filter.militaryOnly && !ac.isMilitary) return false
        if (filter.laddPiaOnly && !(ac.isLadd || ac.isPia)) return false
        if (filter.mlatOnly && ac.source != MLAT) return false
        if (filter.interestingOnly && !Interesting.isInteresting(ac)) return false
        if (!filter.showOnGround && ac.onGround) return false
        if (!filter.showAirborne && !ac.onGround) return false
        val alt = if (ac.onGround) 0 else ac.altitudeFt
        if (filter.minAltitudeFt != null && (alt == null || alt < filter.minAltitudeFt)) return false
        if (filter.maxAltitudeFt != null && (alt == null || alt > filter.maxAltitudeFt)) return false
        if (types.isNotEmpty()) {
            val t = ac.typeCode?.uppercase(Locale.ROOT) ?: return false
            if (types.none { t.startsWith(it) }) return false
        }
        if (operators.isNotEmpty()) {
            val op = ac.operator?.uppercase(Locale.ROOT).orEmpty()
            val cs = ac.callsign?.uppercase(Locale.ROOT).orEmpty()
            if (operators.none { op.contains(it) || cs.startsWith(it) }) return false
        }
        if (squawks.isNotEmpty()) {
            val sq = ac.squawk ?: return false
            if (squawks.none { sq.startsWith(it) }) return false
        }
        return true
    }
}

/** Ready-made lists for discovering particular kinds of traffic. */
enum class Preset(val label: String, val description: String) {
    TANKERS("Tankers", "Air-to-air refuelling aircraft"),
    ISR("AWACS & ISR", "Airborne early warning, surveillance and reconnaissance"),
    VIP("VIP & government", "Air Force One, SAM flights, government transports"),
    HELICOPTERS("Police & medical helicopters", "Air ambulances, police and rescue helicopters"),
    GLIDERS_BALLOONS("Gliders & balloons", "Sailplanes, balloons and airships"),
    MILITARY("All military", "Everything flagged as military");

    fun matches(ac: Aircraft): Boolean {
        val type = ac.typeCode?.uppercase(Locale.ROOT).orEmpty()
        val cs = ac.callsign?.uppercase(Locale.ROOT).orEmpty()
        val op = ac.operator?.uppercase(Locale.ROOT).orEmpty()
        return when (this) {
            TANKERS -> type in TANKER_TYPES || (ac.isMilitary && type in TANKER_MIL_ONLY_TYPES) ||
                TANKER_CALLSIGNS.any { cs.startsWith(it) }
            ISR -> type in ISR_TYPES || ISR_CALLSIGNS.any { cs.startsWith(it) } ||
                (ac.isMilitary && type in ISR_MIL_ONLY_TYPES)
            VIP -> type == "VC25" || type == "E4" || VIP_CALLSIGNS.any { cs.startsWith(it) } ||
                (ac.isMilitary && type in VIP_MIL_TYPES) || ac.hex in VIP_HEXES
            HELICOPTERS -> TypeShapes.shapeFor(ac) == AircraftShape.HELICOPTER &&
                (HELI_KEYWORDS.any { op.contains(it) || cs.startsWith(it) } || ac.emergencyStatus == "lifeguard")
            GLIDERS_BALLOONS -> ac.category == "B1" || ac.category == "B2" ||
                TypeShapes.shapeFor(ac).let { it == AircraftShape.GLIDER || it == AircraftShape.BALLOON }
            MILITARY -> ac.isMilitary
        }
    }

    /** Whether worldwide data for this preset can come from the /v2/mil feed. */
    val coveredByMilitaryFeed: Boolean get() = this in setOf(TANKERS, ISR, VIP, MILITARY)

    private companion object {
        val TANKER_TYPES = setOf("K35R", "K35E", "K35T", "KC46", "KC10", "KC39", "IL78", "KC2")
        val TANKER_MIL_ONLY_TYPES = setOf("A332", "A333", "A310", "B762", "B763", "DC10", "C30J", "C130", "A400")
        val TANKER_CALLSIGNS = listOf("TEAL", "QUID", "PACK", "GOLD", "SHELL", "ARCO", "TABOR", "BLUE", "ETHYL", "MMF", "TARTN", "ASCOT")
        val ISR_TYPES = setOf("E3TF", "E3CF", "E737", "E2", "E6", "E8", "R135", "P8", "P3", "U2", "Q4", "Q9", "EP3", "E7", "SB39", "GLEX")
        val ISR_MIL_ONLY_TYPES = setOf("B350", "PC12", "CL60", "C208", "DH8B", "BE20", "GLF5", "C295", "B190")
        val ISR_CALLSIGNS = listOf("NATO", "FORTE", "HOMER", "JAKE", "DUKE", "MAGIC", "SNOOP", "OLIVE", "TOPCAT", "RRR77")
        val VIP_CALLSIGNS = listOf("SAM", "AF1", "AF2", "EXEC", "VENUS", "KRF", "GAF6", "CTM00", "ASY0", "CFC0")
        val VIP_MIL_TYPES = setOf("B752", "B737", "B738", "GLF5", "GLF6", "GLEX", "B742", "B748", "A319", "A321", "A332", "A343", "A359", "FA7X", "F900", "CL60")
        val VIP_HEXES = setOf("adfdf8", "adfdf9", "adfeb7", "adfeb8", "adfeb9")
        val HELI_KEYWORDS = listOf("POLICE", "SHERIFF", "MEDIC", "MED", "LIFE", "HEMS", "AMBULANCE", "MERCY", "CAREFLIGHT", "RESCUE", "COAST", "UKP", "NPAS", "HLE", "AIR AMB", "STATE PATROL", "EMS", "HELP")
    }
}

/** What makes an aircraft worth a second look. */
object Interesting {
    /** Notable airframe types (rare, large, special purpose). */
    val NOTABLE_TYPES = setOf(
        "A3ST", "A337", "BLCF", "A124", "A225", "AN22", "B52", "B1", "B2", "U2", "E4", "VC25", "C5M", "C5",
        "A400", "C17", "K35R", "KC46", "E3TF", "E3CF", "E6", "R135", "Q4", "F22", "F35", "F16", "F15", "F18", "EUFI",
        "RFAL", "TOR", "A10", "V22", "H47", "C2", "CONC", "SR71", "B748", "A388", "SGUP", "GLID", "BALL", "SHIP",
        "IL76", "IL78", "AN12", "AN26", "TU95", "TU16", "TU22", "TU16", "MG29", "SU27", "SU30", "SU35", "M28", "B377",
    )

    fun isInteresting(ac: Aircraft): Boolean =
        ac.isMilitary || ac.isInteresting || ac.isLadd || ac.isPia || ac.emergency != null ||
            ac.typeCode?.uppercase(Locale.ROOT) in NOTABLE_TYPES

    /** Short reason shown in lists, most important first. */
    fun reason(ac: Aircraft): String? = when {
        ac.emergency != null -> "Squawk ${ac.squawk ?: ""} ${ac.emergency!!.label}".trim()
        ac.typeCode?.uppercase(Locale.ROOT) in NOTABLE_TYPES -> "Notable type"
        ac.isMilitary -> "Military"
        ac.isPia -> "PIA (privacy address)"
        ac.isLadd -> "LADD (blocked on other trackers)"
        ac.isInteresting -> "Flagged interesting"
        else -> null
    }
}
