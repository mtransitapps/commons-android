package org.mtransit.android.commons.provider.rtcquebec

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.mtransit.android.commons.PreferenceUtils

class RtcQuebecStorage @JvmOverloads constructor(
    context: Context,
    private val prefix: String? = null,
) {

    companion object {
        private const val PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS = "pRTCQuebecServiceUpdatesLastUpdate"
    }

    private val prefLcl: SharedPreferences by lazy { PreferenceUtils.getPrefLcl(context.applicationContext) }

    private fun prefKey(key: String) = prefix?.let { "$it:$key" } ?: key

    @WorkerThread
    fun getServiceUpdateLastUpdateMs(default: Long) =
        prefLcl.getLong(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS), default)

    @WorkerThread
    fun saveServiceUpdateLastUpdateMs(lastUpdateInMs: Long?) {
        prefLcl.edit {
            lastUpdateInMs?.let { putLong(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS), it) }
                ?: remove(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS))
        }
    }
}
