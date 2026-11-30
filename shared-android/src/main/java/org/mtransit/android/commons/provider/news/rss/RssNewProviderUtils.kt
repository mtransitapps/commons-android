package org.mtransit.android.commons.provider.news.rss

import org.mtransit.android.commons.MTLogK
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
