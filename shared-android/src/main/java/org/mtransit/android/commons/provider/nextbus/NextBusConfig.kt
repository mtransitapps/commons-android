package org.mtransit.android.commons.provider.nextbus

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.R
import org.mtransit.android.commons.data.Area.Companion.toAreaValue
import org.mtransit.android.commons.provider.GTFSProvider
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

/**
 * Vehicle locations & service updates subset of the NextBus provider config (status still from module).
 */
@Serializable
data class NextBusConfig(
    @SerialName("agency_tag")
    val agencyTag: String,
    @SerialName("route_tag_append_head_sign_value")
    val appendHeadSignValueToRouteTag: Boolean,
    @SerialName("route_tag_head_sign_values_replace_from")
    val routeTagHeadSignValueReplaceFrom: List<String>,
    @SerialName("route_tag_head_sign_values_replace_to")
    val routeTagHeadSignValueReplaceTo: List<String>,
    @SerialName("area_min_lat")
    val areaMinLat: Double?,
    @SerialName("area_max_lat")
    val areaMaxLat: Double?,
    @SerialName("area_min_lng")
    val areaMinLng: Double?,
    @SerialName("area_max_lng")
    val areaMaxLng: Double?,
    @SerialName("use_stop_id_as_stop_tag")
    val useStopIdAsStopTag: Boolean = false,
    @SerialName("stop_tag_clean_regex")
    val stopTagCleanRegex: List<String> = emptyList(),
    @SerialName("stop_tag_clean_replacement")
    val stopTagCleanReplacement: List<String> = emptyList(),
    @SerialName("messages_text_language_code")
    val messagesTextLanguageCode: String = "",
    @SerialName("messages_text_secondary_language_code")
    val messagesTextSecondaryLanguageCode: String = "",
    @SerialName("messages_text_bold_words")
    val messagesTextBoldWords: String = "",
    @SerialName("messages_text_secondary_bold_words")
    val messagesTextSecondaryBoldWords: String = "",
    @SerialName("schedule_head_sign_clean_street_types")
    val scheduleHeadSignCleanStreetTypes: Boolean = false,
    @SerialName("schedule_head_sign_clean_street_types_fr_ca")
    val scheduleHeadSignCleanStreetTypesFrCa: Boolean = false,
    @SerialName("schedule_head_sign_clean_regex")
    val scheduleHeadSignCleanRegex: List<String> = emptyList(),
    @SerialName("schedule_head_sign_clean_replacement")
    val scheduleHeadSignCleanReplacement: List<String> = emptyList(),
    @SerialName("schedule_head_sign_use_direction_title")
    val scheduleHeadSignUseDirectionTitle: Int = -1,
    @SerialName("schedule_head_sign_direction_title_regex")
    val scheduleHeadSignDirectionTitleRegex: List<String> = emptyList(),
    @SerialName("schedule_head_sign_direction_title_replacement")
    val scheduleHeadSignDirectionTitleReplacement: List<String> = emptyList(),
    @SerialName("schedule_head_sign_use_predictions_dir_title_because_no_predictions")
    val scheduleHeadSignUsePredictionsDirTitleBecauseNoPredictions: Int = -1,
    @SerialName("schedule_head_sign_predictions_dir_title_because_no_predictions_regex")
    val scheduleHeadSignPredictionsDirTitleBecauseNoPredictionsRegex: List<String> = emptyList(),
    @SerialName("schedule_head_sign_predictions_dir_title_because_no_predictions_replacement")
    val scheduleHeadSignPredictionsDirTitleBecauseNoPredictionsReplacement: List<String> = emptyList(),
    @SerialName("schedule_head_sign_use_predictions_route_title")
    val scheduleHeadSignUsePredictionsRouteTitle: Int = -1,
    @SerialName("schedule_head_sign_predictions_route_title_regex")
    val scheduleHeadSignPredictionsRouteTitleRegex: List<String> = emptyList(),
    @SerialName("schedule_head_sign_predictions_route_title_replacement")
    val scheduleHeadSignPredictionsRouteTitleReplacement: List<String> = emptyList(),
) {

    companion object {

        /**
         * Area bounds NOT loaded: GTFS area can change at runtime in module (current/next schedule), see [withAreaFromResources].
         */
        @JvmStatic
        fun Context.fromResources() = NextBusConfig(
            agencyTag = resources.getString(R.string.next_bus_agency_tag),
            appendHeadSignValueToRouteTag = resources.getBoolean(R.bool.next_bus_route_tag_append_headsign_value),
            routeTagHeadSignValueReplaceFrom = resources.getStringArray(R.array.next_bus_route_tag_headsign_values_replace_from).toList(),
            routeTagHeadSignValueReplaceTo = resources.getStringArray(R.array.next_bus_route_tag_headsign_values_replace_to).toList(),
            areaMinLat = null,
            areaMaxLat = null,
            areaMinLng = null,
            areaMaxLng = null,
            useStopIdAsStopTag = resources.getBoolean(R.bool.next_bus_use_stop_id_as_stop_tag),
            stopTagCleanRegex = resources.getStringArray(R.array.next_bus_stop_tag_clean_regex).toList(),
            stopTagCleanReplacement = resources.getStringArray(R.array.next_bus_stop_tag_clean_replacement).toList(),
            messagesTextLanguageCode = resources.getString(R.string.next_bus_messages_text_language_code),
            messagesTextSecondaryLanguageCode = resources.getString(R.string.next_bus_messages_text_secondary_language_code),
            messagesTextBoldWords = resources.getString(R.string.next_bus_messages_text_bold_words),
            messagesTextSecondaryBoldWords = resources.getString(R.string.next_bus_messages_text_secondary_bold_words),
            scheduleHeadSignCleanStreetTypes = resources.getBoolean(R.bool.next_bus_schedule_head_sign_clean_street_types),
            scheduleHeadSignCleanStreetTypesFrCa = resources.getBoolean(R.bool.next_bus_schedule_head_sign_clean_street_types_fr_ca),
            scheduleHeadSignCleanRegex = resources.getStringArray(R.array.next_bus_schedule_head_sign_clean_regex).toList(),
            scheduleHeadSignCleanReplacement = resources.getStringArray(R.array.next_bus_schedule_head_sign_clean_replacement).toList(),
            scheduleHeadSignUseDirectionTitle = resources.getInteger(R.integer.next_bus_schedule_head_sign_use_direction_title),
            scheduleHeadSignDirectionTitleRegex = resources.getStringArray(R.array.next_bus_schedule_head_sign_direction_title_regex).toList(),
            scheduleHeadSignDirectionTitleReplacement = resources.getStringArray(R.array.next_bus_schedule_head_sign_direction_title_replacement).toList(),
            scheduleHeadSignUsePredictionsDirTitleBecauseNoPredictions =
            resources.getInteger(R.integer.next_bus_schedule_head_sign_use_predictions_dir_title_because_no_predictions),
            scheduleHeadSignPredictionsDirTitleBecauseNoPredictionsRegex =
            resources.getStringArray(R.array.next_bus_schedule_head_sign_predictions_dir_title_because_no_predictions_regex).toList(),
            scheduleHeadSignPredictionsDirTitleBecauseNoPredictionsReplacement =
            resources.getStringArray(R.array.next_bus_schedule_head_sign_predictions_dir_title_because_no_predictions_replacement).toList(),
            scheduleHeadSignUsePredictionsRouteTitle = resources.getInteger(R.integer.next_bus_schedule_head_sign_use_predictions_route_title),
            scheduleHeadSignPredictionsRouteTitleRegex = resources.getStringArray(R.array.next_bus_schedule_head_sign_predictions_route_title_regex).toList(),
            scheduleHeadSignPredictionsRouteTitleReplacement =
            resources.getStringArray(R.array.next_bus_schedule_head_sign_predictions_route_title_replacement).toList(),
        )

        /**
         * Snapshot of the current GTFS area bounds (exported config).
         */
        @JvmStatic
        fun NextBusConfig.withAreaFromResources(context: Context) = copy(
            areaMinLat = GTFSProvider.getAREA_MIN_LAT(context).toAreaValue(),
            areaMaxLat = GTFSProvider.getAREA_MAX_LAT(context).toAreaValue(),
            areaMinLng = GTFSProvider.getAREA_MIN_LNG(context).toAreaValue(),
            areaMaxLng = GTFSProvider.getAREA_MAX_LNG(context).toAreaValue(),
        )

        @JvmStatic
        fun NextBusConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_NEXT_BUS,
            capabilities = setOf(
                ProviderConfig.CAPABILITY_STATUS,
                ProviderConfig.CAPABILITY_SERVICE_UPDATE,
                ProviderConfig.CAPABILITY_VEHICLE_LOCATION,
            ),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
        )

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_NEXT_BUS)
            require(config.targetAuthority.trim().isNotEmpty()) { "Missing provider config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) { "Missing NextBus status config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_SERVICE_UPDATE)) { "Missing NextBus service update config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_VEHICLE_LOCATION)) { "Missing NextBus vehicle location config target authority" }
        }

        @JvmStatic
        fun ProviderConfig.fromProviderConfig(): NextBusConfig {
            require(type == ProviderConfig.TYPE_NEXT_BUS) { "Unsupported NextBus config type" }
            return sharedJson.decodeFromJsonElement(params)
        }
    }
}
