package org.mtransit.android.commons.provider.news.rss

import android.content.Context
import android.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.mtransit.android.commons.ColorUtils
import org.mtransit.android.commons.Constants
import org.mtransit.android.commons.LocaleUtils
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.R
import org.mtransit.android.commons.StringUtils.EMPTY
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.android.commons.provider.news.NewsConfig
import java.io.ByteArrayInputStream

@Serializable
data class RssNewsConfig(
    @SerialName("color")
    override val color: String?,
    @SerialName("feeds")
    val feeds: List<String>,
    @SerialName("feeds_author_icon")
    val feedsAuthorIcon: List<String>,
    @SerialName("feeds_author_name")
    val feedsAuthorName: List<String>,
    @SerialName("feeds_author_url")
    val feedsAuthorUrl: List<String>,
    @SerialName("feeds_label")
    val feedsLabel: List<String>, // TODO remove rss_feeds_label after MTfull-description.txt.MT.sh migrated
    @SerialName("feeds_lang")
    override val feedsLang: List<String>,
    @SerialName("feeds_colors")
    override val feedsColors: List<String>,
    @SerialName("feeds_target")
    override val feedsTarget: List<String>,
    @SerialName("feeds_severity")
    override val feedsSeverity: List<Int>,
    @SerialName("feeds_noteworthy")
    override val feedsNoteworthy: List<Long>,
    @SerialName("feeds_ignore_guid")
    val feedsIgnoreGuid: List<Boolean>,
    @SerialName("feeds_ignore_link")
    val feedsIgnoreLink: List<Boolean>,
    @SerialName("feeds_date_link_fallback_regex")
    val feedsDateLinkFallbackRegex: List<String>,
    @SerialName("feeds_date_link_fallback_format")
    val feedsDateLinkFallbackFormat: List<String>,
    @SerialName("default_author_name")
    val defaultAuthorName: String?,
    @SerialName("target_for_poi_authority")
    val defaultTarget: String?, // null means invalid (skipped) feed, empty means all allowed (main app)
    @SerialName("default_severity")
    override val defaultSeverity: Int,
    @SerialName("default_noteworthy")
    override val defaultNoteworthy: Long,
    @SerialName("time_zone")
    val timeZone: String,
    @SerialName("copy_to_file_instead_of_streaming")
    val copyToFileInsteadOfStreaming: Boolean,
    @SerialName("encoding")
    val encoding: String,
    @SerialName("file_cleaning_regex")
    val fileCleaningRegex: List<String>,
    @SerialName("file_cleaning_replacement")
    val fileCleaningReplacement: List<String>,
    @SerialName("use_custom_ssl_certificate")
    val useCustomSslCertificate: Boolean,
    @SerialName("custom_ssl_certificate")
    val customSslCertificate: String?,
) : NewsConfig {

    companion object {

        @JvmStatic
        fun fromProviderConfig(config: ProviderConfig): RssNewsConfig {
            require(config.type == ProviderConfig.TYPE_NEWS_RSS) { "Unsupported RSS config type" }
            return sharedJson.decodeFromJsonElement(config.params)
        }

        private const val ENCODING_DEFAULT = "UTF-8"

        @JvmStatic
        fun fromResources(context: Context): RssNewsConfig {
            val resources = context.resources
            val useCustomSslCertificate = resources.getBoolean(R.bool.rss_use_custom_ssl_certificate)
            return RssNewsConfig(
                color = resources.getString(R.string.rss_color).takeIf { it.isNotBlank() }
                    ?: AgencyUtils.getAgencyColor(context)
                    ?: ColorUtils.BLACK
                        .also {
                            MTLogK.w(this, "No color found for '$it'! (used fallback)")
                        },
                defaultTarget = resources.getString(R.string.rss_target_for_poi_authority).takeIf { it.isNotBlank() }
                    ?: AgencyUtils.getAgencyAuthority(context)
                    ?: EMPTY.takeIf { context.packageName == Constants.MAIN_APP_PACKAGE_NAME }, // target all allowed for main app
                feeds = resources.getStringArray(R.array.rss_feeds).toList(),
                feedsAuthorIcon = resources.getStringArray(R.array.rss_feeds_author_icon).toList(),
                feedsAuthorName = resources.getStringArray(R.array.rss_feeds_author_name).toList(),
                feedsAuthorUrl = resources.getStringArray(R.array.rss_feeds_author_url).toList(),
                feedsLabel = resources.getStringArray(R.array.rss_feeds_label).toList(),
                feedsLang = resources.getStringArray(R.array.rss_feeds_lang).toList(),
                feedsColors = resources.getStringArray(R.array.rss_feeds_colors).toList(),
                feedsTarget = resources.getStringArray(R.array.rss_feeds_target).toList(),
                feedsSeverity = resources.getIntArray(R.array.rss_feeds_severity).toList(),
                feedsNoteworthy = resources.getStringArray(R.array.rss_feeds_noteworthy).map { it.toLong() },
                feedsIgnoreGuid = resources.getStringArray(R.array.rss_feeds_ignore_guid).map { it.toBoolean() },
                feedsIgnoreLink = resources.getStringArray(R.array.rss_feeds_ignore_link).map { it.toBoolean() },
                feedsDateLinkFallbackRegex = resources.getStringArray(R.array.rss_feeds_date_link_fallback_regex).toList(),
                feedsDateLinkFallbackFormat = resources.getStringArray(R.array.rss_feeds_date_link_fallback_format).toList(),
                defaultAuthorName = AgencyUtils.getAgencyShortName(context),
                defaultSeverity = resources.getInteger(R.integer.news_provider_severity_info_agency),
                defaultNoteworthy = resources.getString(R.string.news_provider_noteworthy_long_term).toLong(),
                timeZone = AgencyUtils.getAgencyTimeZoneId(context),
                copyToFileInsteadOfStreaming = resources.getBoolean(R.bool.rss_copy_to_file_instead_of_streaming),
                encoding = resources.getString(R.string.rss_encoding).takeIf { it.isNotBlank() }
                    ?: ENCODING_DEFAULT,
                fileCleaningRegex = resources.getStringArray(R.array.rss_file_cleaning_regex).toList(),
                fileCleaningReplacement = resources.getStringArray(R.array.rss_file_cleaning_replacement).toList(),
                useCustomSslCertificate = useCustomSslCertificate,
                customSslCertificate = if (useCustomSslCertificate) {
                    resources.openRawResource(R.raw.rss_custom_ssl_certificate).use {
                        Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)
                    }
                } else {
                    null
                },
            )
        }
    }

    init {
        require(!useCustomSslCertificate || !customSslCertificate.isNullOrBlank()) { "Missing RSS SSL certificate" }
    }

    override val feedsId = feeds

    /**
     * @return null means invalid (skipped) feed, empty means all allowed (main app)
     */
    fun getTargetOrNull(i: Int) = feedsTarget.getOrNull(i)?.takeIf { it.isNotBlank() }
        ?: defaultTarget

    fun getFeedsColors(i: Int) = feedsColors.getOrNull(i)
        ?: color
        ?: ColorUtils.BLACK.also {
            MTLogK.w(this, "No color found for feed #$i! (used fallback)")
        }

    fun getFeedsSeverity(i: Int) = feedsSeverity.getOrNull(i)
        ?: defaultSeverity

    fun getFeedsNoteworthy(i: Int) = feedsNoteworthy.getOrNull(i)
        ?: defaultNoteworthy

    fun getFeedsAuthorIconOrNull(i: Int) = feedsAuthorIcon.getOrNull(i)

    fun getFeedsAuthorName(i: Int) = feedsAuthorName.getOrNull(i)
        ?: defaultAuthorName

    fun getFeedsLangOrDefault(i: Int) = feedsLang.getOrNull(i)
        ?: LocaleUtils.UNKNOWN

    fun getFeedsIgnoreGuidOrDefault(i: Int) = feedsIgnoreGuid.getOrNull(i)
        ?: false

    fun getFeedsIgnoreLinkOrDefault(i: Int) = feedsIgnoreLink.getOrNull(i)
        ?: false

    fun getDateLinkFallback(i: Int): Pair<String, String>? {
        val regex = feedsDateLinkFallbackRegex.getOrNull(i)
        val format = feedsDateLinkFallbackFormat.getOrNull(i)
        if (regex.isNullOrBlank() || format.isNullOrBlank()) {
            return null
        }
        return regex to format
    }

    fun toProviderConfig(authority: String, targetAuthority: String) = ProviderConfig.create(
        type = ProviderConfig.TYPE_NEWS_RSS,
        authority = authority,
        targetAuthority = targetAuthority,
        params = sharedJson.encodeToJsonElement(this).jsonObject,
        secrets = emptyMap(),
    )

    fun openCustomSslCertificate() = ByteArrayInputStream(
        Base64.decode(requireNotNull(customSslCertificate) { "Missing RSS SSL certificate" }, Base64.DEFAULT)
    )
}
