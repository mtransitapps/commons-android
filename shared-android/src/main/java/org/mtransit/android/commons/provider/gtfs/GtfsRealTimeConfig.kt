package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.KeysIds
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SecureStringUtils
import org.mtransit.android.commons.data.Area.Companion.toAreaValue
import org.mtransit.android.commons.provider.GTFSProvider
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

/**
 * Vehicle locations subset of the GTFS Real-Time provider config (status & service updates still from module).
 */
@Serializable
data class GtfsRealTimeConfig(
    @SerialName("agency_id")
    val agencyId: String,
    @SerialName("vehicle_positions_url")
    val vehiclePositionsUrl: String, // template with "%s" (token, hash), keys are secrets
    @SerialName("use_url_hash_secret_and_date")
    val useUrlHashSecretAndDate: Boolean,
    @SerialName("url_header_names")
    val urlHeaderNames: List<String>, // values are secrets
    @SerialName("ignore_direction")
    val ignoreDirection: Boolean,
    @SerialName("route_id_cleanup_regex")
    val routeIdCleanupRegex: String,
    @SerialName("trip_id_cleanup_regex")
    val tripIdCleanupRegex: String,
    @SerialName("area_min_lat")
    val areaMinLat: Double?,
    @SerialName("area_max_lat")
    val areaMaxLat: Double?,
    @SerialName("area_min_lng")
    val areaMinLng: Double?,
    @SerialName("area_max_lng")
    val areaMaxLng: Double?,
) {

    companion object {

        private const val SECRET_VEHICLE_POSITIONS_URL_CACHED = "gtfs_real_time_agency_vehicle_positions_url_cached"
        private const val SECRET_URL_HEADER_VALUE_PREFIX = "gtfs_real_time_agency_url_header_value_"

        private fun headerValueKey(index: Int) = "$SECRET_URL_HEADER_VALUE_PREFIX$index"

        /**
         * Area bounds NOT loaded: GTFS area can change at runtime in module (current/next schedule), see [withAreaFromResources].
         */
        @JvmStatic
        fun Context.fromResources() = GtfsRealTimeConfig(
            agencyId = resources.getString(R.string.gtfs_rts_agency_id), // do not change to avoid breaking compat w/ old modules
            vehiclePositionsUrl = resources.getString(R.string.gtfs_real_time_agency_vehicle_positions_url),
            useUrlHashSecretAndDate = resources.getBoolean(R.bool.gtfs_real_time_url_use_hash_secret_and_date),
            urlHeaderNames = resources.getStringArray(R.array.gtfs_real_time_agency_url_header_names).toList(),
            ignoreDirection = resources.getBoolean(R.bool.gtfs_real_time_agency_ignore_direction),
            routeIdCleanupRegex = resources.getString(R.string.gtfs_rts_route_id_cleanup_regex), // do not change to avoid breaking compat w/ old modules
            tripIdCleanupRegex = resources.getString(R.string.gtfs_rts_trip_id_cleanup_regex),
            areaMinLat = null,
            areaMaxLat = null,
            areaMinLng = null,
            areaMaxLng = null,
        )

        /**
         * Snapshot of the current GTFS area bounds (exported config).
         */
        @JvmStatic
        fun GtfsRealTimeConfig.withAreaFromResources(context: Context) = copy(
            areaMinLat = GTFSProvider.getAREA_MIN_LAT(context).toAreaValue(),
            areaMaxLat = GTFSProvider.getAREA_MAX_LAT(context).toAreaValue(),
            areaMinLng = GTFSProvider.getAREA_MIN_LNG(context).toAreaValue(),
            areaMaxLng = GTFSProvider.getAREA_MAX_LNG(context).toAreaValue(),
        )

        @JvmStatic
        @JvmOverloads
        fun GtfsRealTimeConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
            urlToken: String,
            urlSecret: String,
            urlHeaderValues: List<String>,
            vehiclePositionsUrlCached: String,
            encoder: (clear: String) -> String? = SecureStringUtils::enc,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_GTFS_REAL_TIME,
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
            secrets = buildMap {
                put(KeysIds.GTFS_REAL_TIME_URL_TOKEN, urlToken)
                put(KeysIds.GTFS_REAL_TIME_URL_SECRET, urlSecret)
                put(SECRET_VEHICLE_POSITIONS_URL_CACHED, vehiclePositionsUrlCached)
                urlHeaderValues.forEachIndexed { index, value -> put(headerValueKey(index), value) }
            },
            encoder = encoder,
        )

        @JvmStatic
        fun ProviderConfig.fromProviderConfig(): GtfsRealTimeConfig {
            require(type == ProviderConfig.TYPE_GTFS_REAL_TIME) { "Unsupported GTFS Real-Time config type" }
            return sharedJson.decodeFromJsonElement(params)
        }

        private fun ProviderConfig.decSecret(key: String) = encSecrets[key]?.let { SecureStringUtils.dec(it) }.orEmpty()

        @JvmStatic
        fun ProviderConfig.getUrlToken() = decSecret(KeysIds.GTFS_REAL_TIME_URL_TOKEN)

        @JvmStatic
        fun ProviderConfig.getUrlSecret() = decSecret(KeysIds.GTFS_REAL_TIME_URL_SECRET)

        @JvmStatic
        fun ProviderConfig.getVehiclePositionsUrlCached() = decSecret(SECRET_VEHICLE_POSITIONS_URL_CACHED)

        /**
         * Blank secrets are not exported: missing values are empty to keep names & values aligned.
         */
        @JvmStatic
        fun ProviderConfig.getUrlHeaderValues(size: Int) = List(size) { index -> decSecret(headerValueKey(index)) }
    }
}
