package org.mtransit.android.commons.provider.rtcquebec

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

/**
 * Service updates subset of the RTC Québec provider config (status still from module).
 */
@Serializable
data class RtcQuebecConfig(
    @SerialName("service_update_url")
    val serviceUpdateUrl: String = DEFAULT_SERVICE_UPDATE_URL,
    @Suppress("DEPRECATION")
    @SerialName("status_url")
    val statusUrl: String = DEFAULT_STATUS_URL,
) {

    init {
        require(serviceUpdateUrl.isNotBlank()) { "Missing RTC Québec service update URL" }
        require(statusUrl.isNotBlank()) { "Missing RTC Québec status URL" }
    }

    companion object {

        // TODO?
        // - https://www-api.rtcquebec.ca/api/notices #JSON #2019 #notUpdated
        // - https://www.rtcquebec.ca/cache/router-routes
        @Deprecated("not working anymore, disabled in AndroidManifest.xml")
        const val DEFAULT_STATUS_URL =
            "https://wssiteweb.rtcquebec.ca/api/v2/horaire/BorneVirtuelle_ArretParcours/?noParcours=%s&noArret=%s&codeDirection=%s&date=%s"

        const val DEFAULT_SERVICE_UPDATE_URL = "https://www.rtcquebec.ca/rtc/rss.aspx?type=avis&source=mobile"

        @Suppress("UnusedReceiverParameter")
        @JvmStatic
        fun Context.fromResources() = RtcQuebecConfig()

        @JvmStatic
        fun RtcQuebecConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
            statusTargetAuthority: String = targetAuthority,
            serviceUpdateTargetAuthority: String = targetAuthority,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_RTC_QUEBEC,
            capabilities = setOf(
                ProviderConfig.CAPABILITY_STATUS, // disabled (not working anymore)
                ProviderConfig.CAPABILITY_SERVICE_UPDATE
            ),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
            capabilityTargets = mapOf(
                ProviderConfig.CAPABILITY_STATUS to statusTargetAuthority,
                ProviderConfig.CAPABILITY_SERVICE_UPDATE to serviceUpdateTargetAuthority,
            ),
        )

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_RTC_QUEBEC)
            require(config.targetAuthority.trim().isNotEmpty()) { "Missing provider config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) { "Missing RTC Québec status config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_SERVICE_UPDATE)) { "Missing RTC Québec service update config target authority" }
        }

        @JvmStatic
        fun ProviderConfig.fromProviderConfig(): RtcQuebecConfig {
            require(type == ProviderConfig.TYPE_RTC_QUEBEC) { "Unsupported RTC Québec config type" }
            return sharedJson.decodeFromJsonElement(params)
        }
    }
}
