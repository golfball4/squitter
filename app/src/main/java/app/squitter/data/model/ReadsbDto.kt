package app.squitter.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Response of the readsb / ADSBx-v2 compatible APIs. adsb.lol and adsb.fi v3 use `ac`,
 * adsb.fi v2 uses `aircraft`; both are accepted.
 */
@Serializable
data class ReadsbResponse(
    val ac: List<AircraftDto>? = null,
    val aircraft: List<AircraftDto>? = null,
    /** Server time in epoch seconds (some servers send millis). */
    val now: Double? = null,
) {
    val all: List<AircraftDto> get() = ac ?: aircraft.orEmpty()
}

@Serializable
data class AircraftDto(
    val hex: String,
    /** Source of the data: adsb_icao, mlat, tisb_icao, mode_s, adsr_icao, ... */
    val type: String? = null,
    val flight: String? = null,
    /** Registration (from the aggregator's database). */
    val r: String? = null,
    /** ICAO type designator. */
    val t: String? = null,
    val desc: String? = null,
    val ownOp: String? = null,
    val year: String? = null,
    /** Barometric altitude in feet, or the string "ground". */
    @SerialName("alt_baro") @Serializable(with = AltitudeSerializer::class) val altBaro: Altitude? = null,
    @SerialName("alt_geom") val altGeom: Int? = null,
    val gs: Double? = null,
    val ias: Int? = null,
    val tas: Int? = null,
    val mach: Double? = null,
    val track: Double? = null,
    @SerialName("true_heading") val trueHeading: Double? = null,
    @SerialName("mag_heading") val magHeading: Double? = null,
    @SerialName("calc_track") val calcTrack: Double? = null,
    @SerialName("baro_rate") val baroRate: Int? = null,
    @SerialName("geom_rate") val geomRate: Int? = null,
    val squawk: String? = null,
    val emergency: String? = null,
    val category: String? = null,
    @SerialName("nav_altitude_mcp") val navAltitudeMcp: Int? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    /** Rough (receiver-estimated) position when no real position is known. */
    @SerialName("rr_lat") val rrLat: Double? = null,
    @SerialName("rr_lon") val rrLon: Double? = null,
    @SerialName("seen_pos") val seenPos: Double? = null,
    val seen: Double? = null,
    val rssi: Double? = null,
    val messages: Long? = null,
    val nic: Int? = null,
    @SerialName("nac_p") val nacP: Int? = null,
    val sil: Int? = null,
    val version: Int? = null,
    /** Bit field: 1 military, 2 interesting, 4 PIA, 8 LADD. */
    val dbFlags: Int? = null,
    /** Field names whose values were derived from MLAT / TIS-B. Non-empty means MLAT/TIS-B. */
    val mlat: List<String>? = null,
    val tisb: List<String>? = null,
    val alert: Int? = null,
    val spi: Int? = null,
)

sealed interface Altitude {
    data object Ground : Altitude
    data class Feet(val value: Int) : Altitude
}

object AltitudeSerializer : KSerializer<Altitude?> {
    override val descriptor = PrimitiveSerialDescriptor("Altitude", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): Altitude? {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() as? JsonPrimitive ?: return null
        if (element.isString) return if (element.content == "ground") Altitude.Ground else null
        return element.intOrNull?.let { Altitude.Feet(it) }
            ?: element.doubleOrNull?.let { Altitude.Feet(it.toInt()) }
    }

    override fun serialize(encoder: Encoder, value: Altitude?) {
        when (value) {
            Altitude.Ground -> encoder.encodeString("ground")
            is Altitude.Feet -> encoder.encodeInt(value.value)
            null -> encoder.encodeNull()
        }
    }
}
