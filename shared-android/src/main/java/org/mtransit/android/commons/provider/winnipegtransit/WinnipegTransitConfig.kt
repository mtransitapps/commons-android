package org.mtransit.android.commons.provider.winnipegtransit

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.KeysIds
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.android.commons.provider.news.NewsConfig
import java.util.Locale

@Serializable
data class WinnipegTransitConfig(
    @SerialName("news_author_name")
    val newsAuthorName: String,
    @SerialName("news_color")
    val newsColor: String,
    @SerialName("news_default_severity")
    val newsDefaultSeverity: Int,
    @SerialName("news_default_noteworthy")
    val newsDefaultNoteworthy: Long,
) : NewsConfig {

    override val defaultColor = newsColor
    override val defaultSeverity = newsDefaultSeverity
    override val defaultNoteworthy = newsDefaultNoteworthy
    override val feedsId = listOf("api.winnipegtransit.com")
    override val feedsLang = listOf(Locale.ENGLISH.language)
    override val feedsColors = listOf(defaultColor)
    override val feedsTarget = emptyList<String>()
    override val feedsSeverity = listOf(defaultSeverity)
    override val feedsNoteworthy = listOf(defaultNoteworthy)

    companion object {

        @JvmStatic
        fun Context.fromResources() = WinnipegTransitConfig(
            newsAuthorName = resources.getString(R.string.winnipeg_transit_news_author_name),
            newsColor = resources.getString(R.string.winnipeg_transit_news_color),
            newsDefaultSeverity = resources.getInteger(R.integer.news_provider_severity_info_agency),
            newsDefaultNoteworthy = resources.getString(R.string.news_provider_noteworthy_long_term).toLong(),
        )

        /**
         * @param targetAuthority news target authority (status target is in params)
         */
        @JvmStatic
        fun WinnipegTransitConfig.toProviderConfig(
            authority: String,
            targetAuthority: String,
            statusTargetAuthority: String = targetAuthority,
            newsTargetAuthority: String = targetAuthority,
            apiKey: String
        ) = ProviderConfig.create(
            type = ProviderConfig.TYPE_WINNIPEG_TRANSIT,
            capabilities = setOf(
                ProviderConfig.CAPABILITY_STATUS,
                ProviderConfig.CAPABILITY_NEWS,
            ),
            authority = authority,
            targetAuthority = targetAuthority,
            params = sharedJson.encodeToJsonElement(this).jsonObject,
            secrets = mapOf(KeysIds.CA_WINNIPEG_TRANSIT_API_KEY to apiKey),
            capabilityTargets = mapOf(
                ProviderConfig.CAPABILITY_STATUS to statusTargetAuthority,
                ProviderConfig.CAPABILITY_NEWS to newsTargetAuthority,
            ),
        )

        @JvmStatic
        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig) {
            ProviderConfig.validateProviderConfig(imported, config, ProviderConfig.TYPE_WINNIPEG_TRANSIT)
            require(config.targetAuthority.trim().isNotEmpty()) { "Missing provider config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_STATUS)) { "Missing Winnipeg Transit status config target authority" }
            require(config.capabilities.contains(ProviderConfig.CAPABILITY_NEWS)) { "Missing Winnipeg Transit news config target authority" }
        }

        @JvmStatic
        fun ProviderConfig.fromProviderConfig(): WinnipegTransitConfig {
            require(type == ProviderConfig.TYPE_WINNIPEG_TRANSIT) { "Unsupported Winnipeg Transit config type" }
            return sharedJson.decodeFromJsonElement(params)
        }
    }
}
