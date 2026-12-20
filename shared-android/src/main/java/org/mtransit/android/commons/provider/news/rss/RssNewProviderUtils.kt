package org.mtransit.android.commons.provider.news.rss

import android.content.Context
import org.mtransit.android.commons.Constants
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.R
import org.mtransit.android.commons.provider.agency.AgencyUtils
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.commons.dropWhile
import java.net.URL

object RssNewProviderUtils : MTLogK.Loggable {

    private val LOG_TAG: String = RssNewProviderUtils::class.java.simpleName

    override fun getLogTag() = LOG_TAG

    @Suppress("SpellCheckingInspection")
    private val LABEL_BLACK_LIST = listOf(
        "api",
        "assets",
        "azurefd",
        "azure-api",
        "data",
        "opendata",
        "www",
    )

    private var targetAuthority: String? = null

    private fun getTargetAuthority(context: Context) =
        targetAuthority ?: context.resources.getString(R.string.rss_target_for_poi_authority).also { targetAuthority = it }

    @JvmStatic
    fun getDefaultTargetAuthority(context: Context, importedProviderConfig: ProviderConfig? = null) =
        (
            importedProviderConfig?.targetAuthorityFor(ProviderConfig.CAPABILITY_NEWS)
                ?: getTargetAuthority(context)
            ).takeIf { it.isNotBlank() }
            ?: AgencyUtils.getAgencyAuthority(context)
            ?: "".takeIf { context.packageName == Constants.MAIN_APP_PACKAGE_NAME } // target all allowed for main app

    @JvmStatic
    fun pickLabel(urlString: String): String {
        try {
            val url = URL(urlString)
            return pickLabel(url)
        } catch (e: Exception) {
            MTLogK.w(this, "Error while parsing rss label from URL '$urlString'!", e)
            return ""
        }
    }

    @JvmStatic
    fun pickLabel(url: URL) = runCatching {
        url.host
            ?.split('.')?.takeLast(3)
            ?.dropWhile(minSize = 2) { LABEL_BLACK_LIST.contains(it) } // drop 1st elements if in black list
            ?.joinToString(separator = ".")
            .orEmpty()
    }.onFailure { e ->
        MTLogK.w(this, "Error while parsing rss label from URL $url!", e)
    }.getOrDefault("")
}
