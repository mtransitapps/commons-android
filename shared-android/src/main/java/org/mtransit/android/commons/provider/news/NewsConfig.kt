package org.mtransit.android.commons.provider.news

import org.mtransit.android.commons.ColorUtils
import org.mtransit.android.commons.LocaleUtils
import org.mtransit.android.commons.MTLogK

interface NewsConfig {
    val defaultColor: String?
    val defaultSeverity: Int
    val defaultNoteworthy: Long

    val feedsId: List<String>
    val feedsLang: List<String>
    val feedsColors: List<String>
    val feedsTarget: List<String>
    val feedsSeverity: List<Int>
    val feedsNoteworthy: List<Long>

    /**
     * @return null means invalid (skipped) feed, empty means all allowed (main app)
     */
    fun getTargetOrDefault(i: Int, getDefaultTarget: () -> String?) = feedsTarget.getOrNull(i)?.takeIf { it.isNotBlank() }
        ?: getDefaultTarget()

    fun getFeedsLangOrDefault(i: Int) = feedsLang.getOrNull(i)
        ?: LocaleUtils.UNKNOWN

    fun getFeedsColors(i: Int) = feedsColors.getOrNull(i)
        ?: defaultColor
        ?: ColorUtils.BLACK.also {
            MTLogK.w(this, "No color found for feed #$i! (used fallback)")
        }

    fun getFeedsSeverity(i: Int) = feedsSeverity.getOrNull(i)
        ?: defaultSeverity

    fun getFeedsNoteworthy(i: Int) = feedsNoteworthy.getOrNull(i)
        ?: defaultNoteworthy
}
