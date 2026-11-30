package org.mtransit.android.commons.provider.news.instagram

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.mtransit.android.commons.ColorUtils
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.news.NewsConfig

@Serializable
data class InstagramNewsConfig(
    @SerialName("color")
    override val defaultColor: String?,
    @SerialName("user_names")
    val userNames: List<String>,
    @SerialName("user_names_lang")
    val userNamesLang: List<String>,
    @SerialName("user_names_colors")
    val userNamesColors: List<String>,
    @SerialName("user_names_target")
    val userNamesTarget: List<String>,
    @SerialName("user_names_severity")
    val userNamesSeverity: List<Int>,
    @SerialName("user_names_noteworthy")
    val userNamesNoteworthy: List<Long>,
    @SerialName("default_severity")
    override val defaultSeverity: Int,
    @SerialName("default_noteworthy")
    override val defaultNoteworthy: Long,
) : NewsConfig {
    companion object {
        @JvmStatic
        fun Context.fromResources() = InstagramNewsConfig(
            defaultColor = resources.getString(R.string.instagram_color).takeIf { it.isNotBlank() }
                ?: AgencyUtils.getAgencyColor(this)
                ?: ColorUtils.BLACK
                    .also {
                        MTLogK.w(this@Companion, "No color found for '$it'! (used fallback)")
                    },
            userNames = resources.getStringArray(R.array.instagram_user_names).toList(),
            userNamesLang = resources.getStringArray(R.array.instagram_user_names_lang).toList(),
            userNamesColors = resources.getStringArray(R.array.instagram_user_names_colors).toList(),
            userNamesTarget = resources.getStringArray(R.array.instagram_user_names_target).toList(),
            userNamesSeverity = resources.getIntArray(R.array.instagram_user_names_severity).toList(),
            userNamesNoteworthy = resources.getStringArray(R.array.instagram_user_names_noteworthy).map { it.toLong() },
            defaultSeverity = resources.getInteger(R.integer.news_provider_severity_info_agency),
            defaultNoteworthy = resources.getString(R.string.news_provider_noteworthy_info).toLong(),
        )
    }

    override val feedsId = userNames
    override val feedsLang = userNamesLang
    override val feedsColors = userNamesColors
    override val feedsTarget = userNamesTarget
    override val feedsSeverity = userNamesSeverity
    override val feedsNoteworthy = userNamesNoteworthy
}
