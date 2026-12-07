package org.mtransit.android.commons.provider.rtcquebec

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
) {

    init {
        require(serviceUpdateUrl.isNotBlank()) { "Missing RTC Québec service update URL" }
    }

    companion object {

        const val DEFAULT_SERVICE_UPDATE_URL = "https://www.rtcquebec.ca/rtc/rss.aspx?type=avis&source=mobile"

        @JvmStatic
        fun fromResources() = RtcQuebecConfig()

        @JvmStatic
        fun RtcQuebecConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_RTC_QUEBEC,
            capabilities = setOf(ProviderConfig.CAPABILITY_SERVICE_UPDATE),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
        )

        @JvmStatic
        fun ProviderConfig.fromProviderConfig(): RtcQuebecConfig {
            require(type == ProviderConfig.TYPE_RTC_QUEBEC) { "Unsupported RTC Québec config type" }
            return sharedJson.decodeFromJsonElement(params)
        }
    }
}
