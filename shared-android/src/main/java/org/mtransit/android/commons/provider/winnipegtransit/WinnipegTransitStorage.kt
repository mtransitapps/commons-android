package org.mtransit.android.commons.provider.winnipegtransit

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.mtransit.android.commons.PreferenceUtils

class WinnipegTransitStorage @JvmOverloads constructor(
    context: Context,
    private val prefix: String? = null,
) {

    companion object {
        private const val PREF_KEY_AGENCY_NEWS_LAST_UPDATE_MS = "pWinnipegTransitNewsLastUpdate"
    }

    private val prefLcl: SharedPreferences by lazy { PreferenceUtils.getPrefLcl(context.applicationContext) }

    private fun prefKey(key: String) = prefix?.let { "$it:$key" } ?: key

    @WorkerThread
    fun getNewsLastUpdateMs(default: Long) =
        prefLcl.getLong(prefKey(PREF_KEY_AGENCY_NEWS_LAST_UPDATE_MS), default)

    @WorkerThread
    fun saveNewsLastUpdateMs(lastUpdateInMs: Long?) {
        prefLcl.edit {
            lastUpdateInMs?.let { putLong(prefKey(PREF_KEY_AGENCY_NEWS_LAST_UPDATE_MS), it) }
                ?: remove(prefKey(PREF_KEY_AGENCY_NEWS_LAST_UPDATE_MS))
        }
    }
}
