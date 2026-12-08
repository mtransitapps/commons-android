package org.mtransit.android.commons.provider.regina

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

@Serializable
data class ReginaTransitConfig(
    @SerialName("status_url")
    val statusUrl: String = DEFAULT_STATUS_URL,
    @SerialName("time_zone")
    val timeZoneId: String = DEFAULT_TIME_ZONE_ID,
) {

    init {
        require(statusUrl.isNotBlank()) { "Missing Regina Transit status URL" }
        require(timeZoneId.isNotBlank()) { "Missing Regina Transit time zone" }
    }

    companion object {
        const val DEFAULT_STATUS_URL =
            "https://transitlive.com/ajax/livemap.php?action=stop_times&stop=%s&routes=%s&lim=21"
        const val DEFAULT_TIME_ZONE_ID = "America/Regina"

        @Suppress("UnusedReceiverParameter")
        @JvmStatic
        fun Context.fromResources() = ReginaTransitConfig()

        @JvmStatic
        fun ReginaTransitConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_REGINA_TRANSIT,
            capabilities = setOf(ProviderConfig.CAPABILITY_STATUS),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
        )

        @JvmStatic
        fun ProviderConfig.fromProviderConfig() = sharedJson.decodeFromJsonElement<ReginaTransitConfig>(params)

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_REGINA_TRANSIT)
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) { "Missing Regina Transit status config target authority" }
        }
    }
}
