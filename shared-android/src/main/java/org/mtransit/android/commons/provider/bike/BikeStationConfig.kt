package org.mtransit.android.commons.provider.bike

import android.content.Context
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson

/**
 * Status subset of a bike-station provider config (POI & agency still from module).
 */
@Serializable
data class BikeStationConfig(
    @SerialName("data_url")
    val dataUrl: String,
    @SerialName("value1_color")
    @ColorInt val value1Color: Int,
    @SerialName("value1_color_bg")
    @ColorInt val value1ColorBg: Int,
    @SerialName("value1_sub_value1_color")
    @ColorInt val value1SubValue1Color: Int,
    @SerialName("value1_sub_value1_color_bg")
    @ColorInt val value1SubValue1ColorBg: Int,
    @SerialName("value2_color")
    @ColorInt val value2Color: Int,
    @SerialName("value2_color_bg")
    @ColorInt val value2ColorBg: Int,
) {

    init {
        require(dataUrl.isNotBlank()) { "Missing bike station data URL" }
    }

    companion object {

        @JvmStatic
        fun Context.fromResources() = BikeStationConfig(
            dataUrl = resources.getString(R.string.bike_station_data_url),
            value1Color = ContextCompat.getColor(this, R.color.bike_station_value1_color),
            value1ColorBg = ContextCompat.getColor(this, R.color.bike_station_value1_color_bg),
            value1SubValue1Color = ContextCompat.getColor(this, R.color.bike_station_value1_sub_value1_color),
            value1SubValue1ColorBg = ContextCompat.getColor(this, R.color.bike_station_value1_sub_value1_color_bg),
            value2Color = ContextCompat.getColor(this, R.color.bike_station_value2_color),
            value2ColorBg = ContextCompat.getColor(this, R.color.bike_station_value2_color_bg),
        )

        @JvmStatic
        fun BikeStationConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_GBFS,
            capabilities = setOf(ProviderConfig.CAPABILITY_STATUS),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
        )

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_GBFS)
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) { "Missing bike station status config target authority" }
        }

        @JvmStatic
        fun ProviderConfig.fromProviderConfig() = sharedJson.decodeFromJsonElement<BikeStationConfig>(params)
    }
}
