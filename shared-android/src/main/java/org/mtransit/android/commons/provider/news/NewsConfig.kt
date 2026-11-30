package org.mtransit.android.commons.provider.news

interface NewsConfig {
    val color: String?
    val defaultSeverity: Int
    val defaultNoteworthy: Long

    val feedsId: List<String>
    val feedsLang: List<String>
    val feedsColors: List<String>
    val feedsTarget: List<String>
    val feedsSeverity: List<Int>
    val feedsNoteworthy: List<Long>
}
