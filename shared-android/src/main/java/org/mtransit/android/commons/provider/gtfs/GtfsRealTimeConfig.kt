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
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

/**
 * Exported GTFS Real-Time settings used by the local vehicle-location and service-update providers.
 */
@Serializable
data class GtfsRealTimeConfig(
    @SerialName("agency_id")
    val agencyId: String,
    @SerialName("trip_updates_url")
    val tripUpdatesUrl: String = "", // template with "%s" (token, hash), keys are secrets
    @SerialName("service_alerts_url")
    val serviceAlertsUrl: String = "", // template with "%s" (token, hash), keys are secrets
    @SerialName("vehicle_positions_url")
    val vehiclePositionsUrl: String = "", // template with "%s" (token, hash), keys are secrets
    @SerialName("use_url_hash_secret_and_date")
    val useUrlHashSecretAndDate: Boolean = false,
    @SerialName("url_header_names")
    val urlHeaderNames: List<String> = emptyList(), // values are secrets
    @SerialName("ignore_direction")
    val ignoreDirection: Boolean = false,
    @SerialName("route_id_cleanup_regex")
    val routeIdCleanupRegex: String = "",
    @SerialName("trip_id_cleanup_regex")
    val tripIdCleanupRegex: String = "",
    @SerialName("area_min_lat")
    val areaMinLat: Double? = null,
    @SerialName("area_max_lat")
    val areaMaxLat: Double? = null,
    @SerialName("area_min_lng")
    val areaMinLng: Double? = null,
    @SerialName("area_max_lng")
    val areaMaxLng: Double? = null,
    @SerialName("agency_id_cleanup_regex")
    val agencyIdCleanupRegex: String = "",
    @SerialName("stop_id_cleanup_regex")
    val stopIdCleanupRegex: String = "",
    @SerialName("agency_bold_words")
    val agencyBoldWords: String = "",
    @SerialName("agency_extra_languages")
    val agencyExtraLanguages: List<String> = emptyList(),
    @SerialName("agency_extra_bold_words")
    val agencyExtraBoldWords: List<String> = emptyList(),
    @SerialName("agency_time_regex")
    val agencyTimeRegex: String = "",
    @SerialName("agency_time_hour_format")
    val agencyTimeHourFormat: String = "",
    @SerialName("agency_time_minute_format")
    val agencyTimeMinuteFormat: String = "",
    @SerialName("agency_time_ampm_format")
    val agencyTimeAmPmFormat: String = "",
    @SerialName("agency_time_zone")
    val agencyTimeZone: String = "",
) {

    val supportsStatus get() = tripUpdatesUrl.isNotBlank()
    val supportsServiceUpdates get() = serviceAlertsUrl.isNotBlank()
    val supportsVehicleLocations get() = vehiclePositionsUrl.isNotBlank()

    companion object {

        private const val SECRET_TRIP_UPDATES_URL_CACHED = "gtfs_real_time_agency_trip_updates_url_cached"
        private const val SECRET_SERVICE_ALERTS_URL_CACHED = "gtfs_real_time_agency_service_alerts_url_cached"
        private const val SECRET_VEHICLE_POSITIONS_URL_CACHED = "gtfs_real_time_agency_vehicle_positions_url_cached"
        private const val SECRET_URL_HEADER_VALUE_PREFIX = "gtfs_real_time_agency_url_header_value_"

        private fun headerValueKey(index: Int) = "$SECRET_URL_HEADER_VALUE_PREFIX$index"

        /**
         * Area bounds NOT loaded: GTFS area can change at runtime in module (current/next schedule), see [withAreaFromResources].
         */
        @JvmStatic
        fun Context.fromResources() = GtfsRealTimeConfig(
            // do not change to avoid breaking compat w/ old modules
            agencyId = resources.getString(R.string.gtfs_rts_agency_id),
            tripUpdatesUrl = resources.getString(R.string.gtfs_real_time_agency_trip_updates_url),
            serviceAlertsUrl = resources.getString(R.string.gtfs_real_time_agency_service_alerts_url),
            vehiclePositionsUrl = resources.getString(R.string.gtfs_real_time_agency_vehicle_positions_url),
            useUrlHashSecretAndDate = resources.getBoolean(R.bool.gtfs_real_time_url_use_hash_secret_and_date),
            urlHeaderNames = resources.getStringArray(R.array.gtfs_real_time_agency_url_header_names).toList(),
            ignoreDirection = resources.getBoolean(R.bool.gtfs_real_time_agency_ignore_direction),
            routeIdCleanupRegex = resources.getString(R.string.gtfs_rts_route_id_cleanup_regex),
            tripIdCleanupRegex = resources.getString(R.string.gtfs_rts_trip_id_cleanup_regex),
            agencyIdCleanupRegex = resources.getString(R.string.gtfs_rts_agency_id_cleanup_regex),
            stopIdCleanupRegex = resources.getString(R.string.gtfs_rts_stop_id_cleanup_regex),
            agencyBoldWords = resources.getString(R.string.gtfs_real_time_agency_bold_words),
            agencyExtraLanguages = resources.getStringArray(R.array.gtfs_real_time_agency_extra_languages).toList(),
            agencyExtraBoldWords = resources.getStringArray(R.array.gtfs_real_time_agency_extra_bold_words).toList(),
            agencyTimeRegex = resources.getString(R.string.gtfs_real_time_agency_time_regex),
            agencyTimeHourFormat = resources.getString(R.string.gtfs_real_time_agency_time_hour_format),
            agencyTimeMinuteFormat = resources.getString(R.string.gtfs_real_time_agency_time_minute_format),
            agencyTimeAmPmFormat = resources.getString(R.string.gtfs_real_time_agency_time_ampm_format),
            agencyTimeZone = AgencyUtils.getAgencyTimeZoneId(this),
        )

        /**
         * Snapshot of the current GTFS area bounds (exported config).
         */
        @JvmStatic
        fun GtfsRealTimeConfig.withAreaFromResources(context: Context): GtfsRealTimeConfig {
            if (!supportsVehicleLocations) return this
            return copy(
                areaMinLat = GTFSProvider.getAREA_MIN_LAT(context).toAreaValue(),
                areaMaxLat = GTFSProvider.getAREA_MAX_LAT(context).toAreaValue(),
                areaMinLng = GTFSProvider.getAREA_MIN_LNG(context).toAreaValue(),
                areaMaxLng = GTFSProvider.getAREA_MAX_LNG(context).toAreaValue(),
            )
        }

        @JvmStatic
        @JvmOverloads
        fun GtfsRealTimeConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
            urlToken: String = "",
            urlSecret: String = "",
            urlHeaderValues: List<String> = emptyList(),
            tripUpdatesUrlCached: String,
            serviceAlertsUrlCached: String,
            vehiclePositionsUrlCached: String,
            encoder: (clear: String) -> String? = SecureStringUtils::enc,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_GTFS_REAL_TIME,
            capabilities = buildSet {
                if (supportsStatus) add(ProviderConfig.CAPABILITY_STATUS)
                if (supportsServiceUpdates) add(ProviderConfig.CAPABILITY_SERVICE_UPDATE)
                if (supportsVehicleLocations) add(ProviderConfig.CAPABILITY_VEHICLE_LOCATION)
            },
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
            secrets = buildMap {
                put(KeysIds.GTFS_REAL_TIME_URL_TOKEN, urlToken)
                put(KeysIds.GTFS_REAL_TIME_URL_SECRET, urlSecret)
                put(SECRET_TRIP_UPDATES_URL_CACHED, tripUpdatesUrlCached)
                put(SECRET_SERVICE_ALERTS_URL_CACHED, serviceAlertsUrlCached)
                put(SECRET_VEHICLE_POSITIONS_URL_CACHED, vehiclePositionsUrlCached)
                urlHeaderValues.forEachIndexed { index, value -> put(headerValueKey(index), value) }
            },
            encoder = encoder,
        )

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_GTFS_REAL_TIME)
            require(config.targetAuthority.trim().isNotEmpty()) { "Missing provider config target authority" }
            require(config.capabilities.isNotEmpty()) { "Missing GTFS Real-Time config capabilities" }
        }

        @JvmStatic
        fun ProviderConfig.fromProviderConfig() = sharedJson.decodeFromJsonElement<GtfsRealTimeConfig>(params)

        private fun ProviderConfig.decSecret(key: String) = encSecrets[key]?.let { SecureStringUtils.dec(it) }.orEmpty()

        @JvmStatic
        fun ProviderConfig.getUrlToken() = decSecret(KeysIds.GTFS_REAL_TIME_URL_TOKEN)

        @JvmStatic
        fun ProviderConfig.getUrlSecret() = decSecret(KeysIds.GTFS_REAL_TIME_URL_SECRET)

        @JvmStatic
        fun ProviderConfig.getVehiclePositionsUrlCached() = decSecret(SECRET_VEHICLE_POSITIONS_URL_CACHED)

        @JvmStatic
        fun ProviderConfig.getTripUpdatesUrlCached() = decSecret(SECRET_TRIP_UPDATES_URL_CACHED)

        @JvmStatic
        fun ProviderConfig.getServiceAlertsUrlCached() = decSecret(SECRET_SERVICE_ALERTS_URL_CACHED)

        /**
         * Blank secrets are not exported: missing values are empty to keep names & values aligned.
         */
        @JvmStatic
        fun ProviderConfig.getUrlHeaderValues(size: Int) = List(size) { index -> decSecret(headerValueKey(index)) }
    }
}
