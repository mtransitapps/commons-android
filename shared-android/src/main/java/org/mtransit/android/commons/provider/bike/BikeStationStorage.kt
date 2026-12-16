package org.mtransit.android.commons.provider.bike

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.mtransit.android.commons.PreferenceUtils

open class BikeStationStorage @JvmOverloads constructor(
    context: Context,
    private val prefix: String? = null,
) {

    companion object {
        const val PREF_KEY_LAST_UPDATE_MS = "pBikeStationLastUpdate"
        const val PREF_KEY_STATUS_LAST_UPDATE_MS = "pBikeStationStatusLastUpdate"
    }

    protected val prefLcl: SharedPreferences by lazy { PreferenceUtils.getPrefLcl(context.applicationContext) }

    protected fun prefKey(key: String) = prefix?.let { "$it:$key" } ?: key

    @WorkerThread
    fun getLastUpdateInMs() =
        prefLcl.getLong(prefKey(PREF_KEY_LAST_UPDATE_MS), 0L)

    @WorkerThread
    fun setLastUpdateInMs(lastUpdateInMs: Long) {
        prefLcl.edit { putLong(prefKey(PREF_KEY_LAST_UPDATE_MS), lastUpdateInMs) }
    }

    @WorkerThread
    fun getLastUpdateStatusInMs() =
        prefLcl.getLong(prefKey(PREF_KEY_STATUS_LAST_UPDATE_MS), 0L)

    @WorkerThread
    fun setLastUpdateStatusInMs(lastUpdateStatusInMs: Long) {
        prefLcl.edit { putLong(prefKey(PREF_KEY_STATUS_LAST_UPDATE_MS), lastUpdateStatusInMs) }
    }

    @WorkerThread
    fun clearLastUpdates() {
        prefLcl.edit {
            remove(prefKey(PREF_KEY_LAST_UPDATE_MS))
            remove(prefKey(PREF_KEY_STATUS_LAST_UPDATE_MS))
        }
    }
}
