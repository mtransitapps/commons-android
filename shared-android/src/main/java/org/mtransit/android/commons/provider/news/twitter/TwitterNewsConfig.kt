package org.mtransit.android.commons.provider.news.twitter

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.mtransit.android.commons.provider.news.NewsConfig

@Serializable
data class TwitterNewsConfig(
    @SerialName("color")
    override val color: String?,
    @SerialName("screen_names")
    val screenNames: List<String>,
    @SerialName("screen_names_id")
    val screenNamesId: List<String>,
    @SerialName("screen_names_lang")
    val screenNamesLang: List<String>,
    @SerialName("screen_names_colors")
    val screenNamesColors: List<String>,
    @SerialName("screen_names_target")
    val screenNamesTarget: List<String>,
    @SerialName("screen_names_severity")
    val screenNamesSeverity: List<Int>,
    @SerialName("screen_names_noteworthy")
    val screenNamesNoteworthy: List<Long>,
    @SerialName("default_severity")
    override val defaultSeverity: Int,
    @SerialName("default_noteworthy")
    override val defaultNoteworthy: Long,
) : NewsConfig {
    override val feedsId = screenNames
    override val feedsLang = screenNamesLang
    override val feedsColors = screenNamesColors
    override val feedsTarget = screenNamesTarget
    override val feedsSeverity = screenNamesSeverity
    override val feedsNoteworthy = screenNamesNoteworthy
}
