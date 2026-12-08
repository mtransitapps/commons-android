package org.mtransit.android.commons.provider.cleverdevices

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

@Serializable
data class CleverDevicesConfig(
    @SerialName("status_url")
    val statusUrl: String,
    @SerialName("time_zone")
    val timeZoneId: String,
    @SerialName("schedule_head_sign_clean_regex")
    val scheduleHeadSignCleanRegex: List<String> = emptyList(),
    @SerialName("schedule_head_sign_clean_replacement")
    val scheduleHeadSignCleanReplacement: List<String> = emptyList(),
    @SerialName("schedule_head_sign_to_lower_case")
    val scheduleHeadSignToLowerCase: Boolean = false,
) {

    init {
        require(statusUrl.isNotBlank()) { "Missing Clever Devices status URL" }
        require(timeZoneId.isNotBlank()) { "Missing Clever Devices time zone" }
        require(scheduleHeadSignCleanRegex.size == scheduleHeadSignCleanReplacement.size) { "Clever Devices head-sign regex/replacement count mismatch" }
    }

    companion object {

        @JvmStatic
        fun Context.fromResources() = CleverDevicesConfig(
            statusUrl = resources.getString(R.string.clever_devices_status_url_and_rsn_and_stop_code),
            timeZoneId = AgencyUtils.getAgencyTimeZoneId(this),
            scheduleHeadSignCleanRegex = resources.getStringArray(R.array.clever_devices_schedule_head_sign_clean_regex).toList(),
            scheduleHeadSignCleanReplacement = resources.getStringArray(R.array.clever_devices_schedule_head_sign_clean_replacement).toList(),
            scheduleHeadSignToLowerCase = resources.getBoolean(R.bool.clever_devices_schedule_head_sign_to_lower_case),
        )

        @JvmStatic
        fun CleverDevicesConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_CLEVER_DEVICES,
            capabilities = setOf(ProviderConfig.CAPABILITY_STATUS),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
        )

        @JvmStatic
        fun ProviderConfig.fromProviderConfig() = sharedJson.decodeFromJsonElement<CleverDevicesConfig>(params)

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_CLEVER_DEVICES)
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) {
                "Missing Clever Devices status config target authority"
            }
        }
    }
}
