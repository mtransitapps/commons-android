package org.mtransit.android.commons.provider.news.instagram

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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
    override val feedsId = userNames
    override val feedsLang = userNamesLang
    override val feedsColors = userNamesColors
    override val feedsTarget = userNamesTarget
    override val feedsSeverity = userNamesSeverity
    override val feedsNoteworthy = userNamesNoteworthy
}
