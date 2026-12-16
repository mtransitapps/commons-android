package org.mtransit.android.commons.provider.onebusaway

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.KeysIds
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SecureStringUtils
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson
import java.util.regex.Pattern

@Serializable
data class OneBusAwayConfig(
    @SerialName("prediction_url")
    val predictionUrl: String,
    @SerialName("time_zone")
    val timeZoneId: String,
    @SerialName("agency_stop_tag_is_stop_code")
    val agencyStopTagIsStopCode: Boolean = false,
    @SerialName("schedule_head_sign_clean_regex")
    val scheduleHeadSignCleanRegex: List<String> = emptyList(),
    @SerialName("schedule_head_sign_clean_replacement")
    val scheduleHeadSignCleanReplacement: List<String> = emptyList(),
    @SerialName("trip_head_sign_match_oba_regex")
    val tripHeadSignMatchOBARegex: List<String> = emptyList(),
    @SerialName("trip_head_sign_match_gtfs_regex")
    val tripHeadSignMatchGTFSRegex: List<String> = emptyList(),
) {

    val scheduleHeadSignCleanPatterns: List<Pattern> by lazy {
        scheduleHeadSignCleanRegex.map { Pattern.compile(it, Pattern.CASE_INSENSITIVE) }
    }

    val tripHeadSignMatchOBAPatterns: List<Pattern> by lazy {
        tripHeadSignMatchOBARegex.map { Pattern.compile(it, Pattern.CASE_INSENSITIVE) }
    }

    val tripHeadSignMatchGTFSPatterns: List<Pattern> by lazy {
        tripHeadSignMatchGTFSRegex.map { Pattern.compile(it, Pattern.CASE_INSENSITIVE) }
    }

    init {
        require(predictionUrl.isNotBlank()) { "Missing OneBusAway prediction URL" }
        require(timeZoneId.isNotBlank()) { "Missing OneBusAway time zone" }
        require(scheduleHeadSignCleanRegex.size == scheduleHeadSignCleanReplacement.size) { "OneBusAway head-sign regex/replacement count mismatch" }
    }

    companion object {

        @JvmStatic
        fun Context.fromResources() = OneBusAwayConfig(
            predictionUrl = resources.getString(R.string.one_bus_away_prediction_url_and_stop_tag_and_api_key),
            timeZoneId = AgencyUtils.getAgencyTimeZoneId(this),
            agencyStopTagIsStopCode = resources.getBoolean(R.bool.one_bus_away_stop_tag_is_stop_code),
            scheduleHeadSignCleanRegex = resources.getStringArray(R.array.one_bus_away_schedule_head_sign_clean_regex).toList(),
            scheduleHeadSignCleanReplacement = resources.getStringArray(R.array.one_bus_away_schedule_head_sign_clean_replacement).toList(),
            tripHeadSignMatchOBARegex = resources.getStringArray(R.array.one_bus_away_trip_head_sign_match_oba_regex).toList(),
            tripHeadSignMatchGTFSRegex = resources.getStringArray(R.array.one_bus_away_trip_head_sign_match_gtfs_regex).toList(),
        )

        @JvmOverloads
        @JvmStatic
        fun OneBusAwayConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
            apiKey: String,
            encoder: (clear: String) -> String? = SecureStringUtils::enc,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_ONE_BUS_AWAY,
            capabilities = setOf(ProviderConfig.CAPABILITY_STATUS),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
            secrets = mapOf(KeysIds.ONE_BUS_AWAY_API_KEY to apiKey),
            encoder = encoder,
        )

        @JvmStatic
        fun ProviderConfig.fromProviderConfig() = sharedJson.decodeFromJsonElement<OneBusAwayConfig>(params)

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_ONE_BUS_AWAY)
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) { "Missing OneBusAway status config target authority" }
        }

        @JvmStatic
        fun ProviderConfig.getApiKey() =
            encSecrets[KeysIds.ONE_BUS_AWAY_API_KEY]?.let { SecureStringUtils.dec(it) }.orEmpty()
    }
}
