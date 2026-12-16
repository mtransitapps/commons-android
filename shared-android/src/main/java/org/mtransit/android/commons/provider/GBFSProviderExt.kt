package org.mtransit.android.commons.provider

import androidx.annotation.VisibleForTesting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.jsonRunCatching
import org.mtransit.android.commons.provider.GBFSProvider.LOG_TAG
import org.mtransit.commons.jsonArrayOrNull
import org.mtransit.commons.jsonObjectOrNull
import org.mtransit.commons.jsonPrimitiveOrNull

private val gbfsJson = Json {
    allowTrailingComma = true // do not fail on trailing comma
    coerceInputValues = true // Falls back to default Kotlin values if org.json outputs null or mismatched types
    ignoreUnknownKeys = true // new keys might be added/updated between main app and agency module app releases
    isLenient = true // allows unquoted strings or malformed formatting (if legacy org.json writers were used)
}

// region station information

private const val JSON_DATA = "data"
private const val JSON_STATIONS = "stations"
private const val JSON_STATION_ID = "station_id"
private const val JSON_NAME = "name"
private const val JSON_SHORT_NAME = "short_name"
private const val JSON_LAT = "lat"
private const val JSON_LON = "lon"
private const val JSON_CAPACITY = "capacity"

internal fun String.toJStationInfoListOrDefault() = jsonRunCatching(LOG_TAG) {
    gbfsJson.parseToJsonElement(this).jsonObject.toJStationInfoList()
}.getOrDefault(emptyList())

private fun JsonObject.toJStationInfoList() =
    get(JSON_DATA)?.jsonObjectOrNull?.get(JSON_STATIONS)?.jsonArrayOrNull?.mapNotNull { jStation ->
        jStation.jsonObjectOrNull?.toJStationInfo()
    }.orEmpty()

private fun JsonObject.toJStationInfo() = GBFSProvider.JStationInformation.JData.JStation(
    this[JSON_STATION_ID]?.jsonPrimitiveOrNull?.contentOrNull,
    this[JSON_NAME]?.jsonPrimitiveOrNull?.contentOrNull,
    this[JSON_SHORT_NAME]?.jsonPrimitiveOrNull?.contentOrNull,
    this[JSON_LAT]?.jsonPrimitiveOrNull?.doubleOrNull,
    this[JSON_LON]?.jsonPrimitiveOrNull?.doubleOrNull,
    this[JSON_CAPACITY]?.jsonPrimitiveOrNull?.intOrNull,
)

// endregion

// region station information

private const val JSON_NUM_BIKES_AVAILABLE = "num_bikes_available"
private const val JSON_NUM_EBIKES_AVAILABLE = "num_ebikes_available" // legacy, unofficial custom extension
private const val JSON_NUM_BIKES_AVAILABLE_TYPES = "num_bikes_available_types" // legacy, unofficial custom extension
private const val JSON_VEHICLE_TYPES_AVAILABLE = "vehicle_types_available" // official v2+
private const val JSON_NUM_DOCKS_AVAILABLE = "num_docks_available"
private const val JSON_IS_INSTALLED = "is_installed"
private const val JSON_IS_RENTING = "is_renting"
private const val JSON_IS_RETURNING = "is_returning"
private const val JSON_LAST_REPORTED = "last_reported"

internal fun String.toJStationStatusListOrDefault() = jsonRunCatching(LOG_TAG) {
    gbfsJson.parseToJsonElement(this).jsonObject.toJStationStatusList()
}.getOrDefault(emptyList())

private fun JsonObject.toJStationStatusList() =
    get(JSON_DATA)?.jsonObjectOrNull?.get(JSON_STATIONS)?.jsonArrayOrNull?.mapNotNull { jStation ->
        jStation.jsonObjectOrNull?.toJStationStatus()
    }.orEmpty()

private fun JsonObject.toJStationStatus() = GBFSProvider.JStationStatus.JData.JStation(
    this[JSON_STATION_ID]?.jsonPrimitiveOrNull?.contentOrNull,
    this[JSON_NUM_BIKES_AVAILABLE]?.jsonPrimitiveOrNull?.intOrNull,
    this[JSON_NUM_EBIKES_AVAILABLE]?.jsonPrimitiveOrNull?.intOrNull,
    this[JSON_NUM_BIKES_AVAILABLE_TYPES]?.jsonObjectOrNull?.toJNumBikesAvailableTypes(),
    this[JSON_VEHICLE_TYPES_AVAILABLE]?.jsonArrayOrNull?.toJVehicleTypesAvailable(),
    this[JSON_NUM_DOCKS_AVAILABLE]?.jsonPrimitiveOrNull?.intOrNull,
    this[JSON_IS_INSTALLED]?.jsonPrimitiveOrNull?.getIntOrBoolean(JSON_IS_INSTALLED),
    this[JSON_IS_RENTING]?.jsonPrimitiveOrNull?.getIntOrBoolean(JSON_IS_RENTING),
    this[JSON_IS_RETURNING]?.jsonPrimitiveOrNull?.getIntOrBoolean(JSON_IS_RETURNING),
    this[JSON_LAST_REPORTED]?.jsonPrimitiveOrNull?.longOrNull,
)

@VisibleForTesting
internal fun JsonPrimitive.getIntOrBoolean(key: String): Boolean? {
    booleanOrNull?.let { return it }
    intOrNull?.let { intValue ->
        if (intValue == 0) return false
        if (intValue == 1) return true
    }
    MTLogK.w(LOG_TAG, "Unexpected int/boolean value '$this' for key '$key'!")
    return null
}

// legacy, unofficial custom extension
private const val JSON_MECHANICAL = "mechanical"
private const val JSON_EBIKE = "ebike"
private fun JsonObject.toJNumBikesAvailableTypes() = GBFSProvider.JStationStatus.JData.JStation.JNumBikesAvailableTypes(
    get(JSON_MECHANICAL)?.jsonPrimitiveOrNull?.intOrNull,
    get(JSON_EBIKE)?.jsonPrimitiveOrNull?.intOrNull,
)

private const val JSON_VEHICLE_TYPE_ID = "vehicle_type_id"
private const val JSON_COUNT = "count"
private fun JsonArray.toJVehicleTypesAvailable() = mapNotNull {
    it.jsonObjectOrNull?.toJVehicleTypeAvailable()
}

private fun JsonObject.toJVehicleTypeAvailable() =
    GBFSProvider.JStationStatus.JData.JStation.JVehicleTypesAvailable(
        get(JSON_VEHICLE_TYPE_ID)?.jsonPrimitiveOrNull?.contentOrNull,
        get(JSON_COUNT)?.jsonPrimitiveOrNull?.intOrNull
    )

// endregion

// region URL

private const val GBFS_JSON_FILE = "gbfs.json"
internal const val STATION_INFORMATION_JSON_FILE = "station_information.json"
internal const val STATION_STATUS_JSON_FILE = "station_status.json"

private const val DEFAULT_LANG = "en"
private val LANG_CODE_REGEX = Regex(".*/[a-z]{2}/$")

@JvmOverloads
internal fun String.makeGBFSUrl(
    jsonFile: String,
    lang: String = DEFAULT_LANG,
): String {
    val cleanJsonFile = jsonFile.removePrefix("/")
    return if (endsWith(GBFS_JSON_FILE)) {
        val baseUrl = removeSuffix(GBFS_JSON_FILE).let {
            if (it.endsWith("/")) it else "$it/"
        }
        "$baseUrl$cleanJsonFile"
    } else {
        val baseUrl = if (endsWith("/")) this else "$this/"
        val langPrefix = if (lang.isNotBlank() && !LANG_CODE_REGEX.matches(baseUrl)) {
            "${lang.removeSurrounding("/")}/"
        } else {
            ""
        }
        "$baseUrl$langPrefix$cleanJsonFile"
    }
}

// endregion

private val EBIKE_TYPES = setOf(
    "electrical", // fr_toulouse_velo_bike
    "electric",
    "electric_bike",
    "ebike",
    "e-bike",
    "booster",
    "pedelec",
    "titibike", // fr_tarbes_lourdes_tlp_mobilites_bike
    "x2", // fr_tarbes_lourdes_tlp_mobilites_bike
)

fun GBFSProvider.JStationStatus.JData.JStation.getEBikesCount() =
    vehicleTypesAvailable.getVehicleTypeEBikesCount()
        ?: this.numEBikesAvailable // legacy, unofficial custom extension
        ?: this.numBikesAvailableTypes?.eBikes // legacy, unofficial custom extension

fun List<GBFSProvider.JStationStatus.JData.JStation.JVehicleTypesAvailable>?.getVehicleTypeEBikesCount(): Int? =
    this?.sumOf { if (it.vehicleTypeId in EBIKE_TYPES) it.count ?: 0 else 0 }

internal fun String?.toStationIdOrNull(): Int? {
    val trimmed = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return trimmed.toIntOrNull() ?: trimmed.hashCode()
}
