package org.mtransit.android.commons.provider.ca.info.stm

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SecureStringUtils
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

/**
 * Service updates subset of the STM Info API provider config (status still from module).
 */
@Serializable
data class StmInfoApiConfig @JvmOverloads constructor(
    @SerialName("url_header_names")
    val urlHeaderNames: List<String> = emptyList(), // values are secrets
    @SerialName("service_update_description_severity_none")
    val srvUpdDescSevNoneRgx: List<String> = emptyList(),
    @SerialName("service_update_description_severity_info")
    val srvUpdDescSevInfoRgx: List<String> = emptyList(),
    @SerialName("service_update_description_severity_warning")
    val srvUpdDescSevWarningRgx: List<String> = emptyList(),
    @SerialName("status_agency_id")
    val agencyId: String,
    @SerialName("status_url")
    val statusUrl: String = DEFAULT_STATUS_URL,
) {

    val srvUpdDescSevNoneRegex by lazy { srvUpdDescSevNoneRgx.takeIf { it.isNotEmpty() }?.map { it.toRegex(RegexOption.IGNORE_CASE) } }
    val srvUpdDescSevInfoRegex by lazy { srvUpdDescSevInfoRgx.takeIf { it.isNotEmpty() }?.map { it.toRegex(RegexOption.IGNORE_CASE) } }
    val srvUpdDescSevWarningRegex by lazy { srvUpdDescSevWarningRgx.takeIf { it.isNotEmpty() }?.map { it.toRegex(RegexOption.IGNORE_CASE) } }

    companion object {

        const val DEFAULT_STATUS_URL =
            "https://api.stm.info/pub/i3/v1c/api/%s/lines/%s/stops/%s/arrivals?direction=%s&wheelchair=0&web_mips=1&limit=20"

        private const val SECRET_SERVICE_ALERTS_URL_CACHED = "stm_info_api_service_alerts_url_cached"
        private const val SECRET_URL_HEADER_VALUE_PREFIX = "stm_info_api_agency_url_header_value_"

        private fun headerValueKey(index: Int) = "$SECRET_URL_HEADER_VALUE_PREFIX$index"

        @JvmStatic
        fun Context.fromResources() = StmInfoApiConfig(
            urlHeaderNames = resources.getStringArray(R.array.stm_info_api_url_header_names).toList(),
            srvUpdDescSevNoneRgx = resources.getStringArray(R.array.stm_info_api_service_update_description_severity_none).toList(),
            srvUpdDescSevInfoRgx = resources.getStringArray(R.array.stm_info_api_service_update_description_severity_info).toList(),
            srvUpdDescSevWarningRgx = resources.getStringArray(R.array.stm_info_api_service_update_description_severity_warning).toList(),
            agencyId = resources.getString(R.string.gtfs_rts_agency_id),
        )

        @JvmStatic
        @JvmOverloads
        fun StmInfoApiConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
            statusEnabled: Boolean,
            statusTargetAuthority: String = targetAuthority,
            serviceUpdatesEnabled: Boolean,
            serviceUpdatesTargetAuthority: String = targetAuthority,
            urlHeaderValues: List<String>,
            serviceAlertsUrlCached: String,
            encoder: (clear: String) -> String? = SecureStringUtils::enc,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_STM_INFO_API,
            capabilities = buildSet {
                if (statusEnabled) add(ProviderConfig.CAPABILITY_STATUS)
                if (serviceUpdatesEnabled) add(ProviderConfig.CAPABILITY_SERVICE_UPDATE)
            },
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
            secrets = buildMap {
                put(SECRET_SERVICE_ALERTS_URL_CACHED, serviceAlertsUrlCached)
                urlHeaderValues.forEachIndexed { index, value -> put(headerValueKey(index), value) }
            },
            encoder = encoder,
            capabilityTargets = buildMap {
                if (statusEnabled) put(ProviderConfig.CAPABILITY_STATUS, statusTargetAuthority)
                if (serviceUpdatesEnabled) put(ProviderConfig.CAPABILITY_SERVICE_UPDATE, serviceUpdatesTargetAuthority)
            },
        )

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_STM_INFO_API)
            require(config.targetAuthority.trim().isNotEmpty()) { "Missing provider config target authority" }
            require(config.capabilities.isNotEmpty()) { "Missing STM Info API config capabilities" }
        }

        @JvmStatic
        fun ProviderConfig.fromProviderConfig(): StmInfoApiConfig {
            require(type == ProviderConfig.TYPE_STM_INFO_API) { "Unsupported STM Info API config type" }
            return sharedJson.decodeFromJsonElement(params)
        }

        private fun ProviderConfig.decSecret(key: String) = encSecrets[key]?.let { SecureStringUtils.dec(it) }.orEmpty()

        @JvmStatic
        fun ProviderConfig.getServiceAlertsUrlCached() = decSecret(SECRET_SERVICE_ALERTS_URL_CACHED)

        /**
         * Blank secrets are not exported: missing values are empty to keep names & values aligned.
         */
        @JvmStatic
        fun ProviderConfig.getUrlHeaderValues(size: Int) = List(size) { index -> decSecret(headerValueKey(index)) }
    }
}
