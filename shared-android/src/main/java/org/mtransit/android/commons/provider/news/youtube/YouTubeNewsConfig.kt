package org.mtransit.android.commons.provider.news.youtube

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.mtransit.android.commons.ColorUtils
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.news.NewsConfig

@Serializable
data class YouTubeNewsConfig(
    @SerialName("color")
    override val defaultColor: String?,
    @SerialName("channels_username")
    val userNames: List<String>,
    @SerialName("channels_id")
    val userNamesChannelsId: List<String>,
    @SerialName("channels_handle")
    val userNamesHandles: List<String>,
    @SerialName("channels_author_url")
    val authorUrls: List<String>,
    @SerialName("channels_lang")
    val userNamesLang: List<String>,
    @SerialName("channels_colors")
    val userNamesColors: List<String>,
    @SerialName("channels_target")
    val userNamesTarget: List<String>,
    @SerialName("channels_severity")
    val userNamesSeverity: List<Int>,
    @SerialName("channels_noteworthy")
    val userNamesNoteworthy: List<Long>,
    @SerialName("default_severity")
    override val defaultSeverity: Int,
    @SerialName("default_noteworthy")
    override val defaultNoteworthy: Long,
) : NewsConfig {

    companion object {
        @JvmStatic
        fun Context.fromResources() = YouTubeNewsConfig(
            defaultColor = resources.getString(R.string.youtube_color).takeIf { it.isNotBlank() }
                ?: AgencyUtils.getAgencyColor(this)
                ?: ColorUtils.BLACK
                    .also {
                        MTLogK.w(this@Companion, "No color found for '$it'! (used fallback)")
                    },
            userNames = resources.getStringArray(R.array.youtube_channels_username).toList(),
            userNamesChannelsId = resources.getStringArray(R.array.youtube_channels_id).toList(),
            userNamesHandles = resources.getStringArray(R.array.youtube_channels_handle).toList(),
            authorUrls = resources.getStringArray(R.array.youtube_channels_author_url).toList(),
            userNamesLang = resources.getStringArray(R.array.youtube_channels_lang).toList(),
            userNamesColors = resources.getStringArray(R.array.youtube_channels_colors).toList(),
            userNamesTarget = resources.getStringArray(R.array.youtube_channels_target).toList(),
            userNamesSeverity = resources.getIntArray(R.array.youtube_channels_severity).toList(),
            userNamesNoteworthy = resources.getStringArray(R.array.youtube_channels_noteworthy).map { it.toLong() },
            defaultSeverity = resources.getInteger(R.integer.news_provider_severity_info_agency),
            defaultNoteworthy = resources.getString(R.string.news_provider_noteworthy_long_term).toLong(),
        )
    }

    override val feedsId = authorUrls
    override val feedsLang = userNamesLang
    override val feedsColors = userNamesColors
    override val feedsTarget = userNamesTarget
    override val feedsSeverity = userNamesSeverity
    override val feedsNoteworthy = userNamesNoteworthy
}
