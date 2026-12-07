package org.mtransit.android.commons.provider.ca.info.stm

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.mtransit.android.commons.PreferenceUtils
import org.mtransit.android.commons.millisToInstant
import org.mtransit.android.commons.toMillis
import kotlin.time.Instant

class StmInfoServiceUpdateStorage @JvmOverloads constructor(
    context: Context,
    private val prefix: String? = null,
) {

    companion object {
        private const val PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS = "pCaInfoStmServiceUpdatesLastUpdate"
        private const val PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_CODE = "pCaInfoStmServiceUpdateLastUpdateCode"
    }

    private val prefLcl: SharedPreferences by lazy { PreferenceUtils.getPrefLcl(context.applicationContext) }

    private fun prefKey(key: String) = prefix?.let { "$it:$key" } ?: key

    // region service update

    @WorkerThread
    fun getServiceUpdateLastUpdate(default: Instant) =
        prefLcl.getLong(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS), default.toMillis()).millisToInstant()

    @WorkerThread
    fun saveServiceUpdateLastUpdate(lastUpdate: Instant?) {
        prefLcl.edit {
            lastUpdate?.let { putLong(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS), it.toMillis()) }
                ?: remove(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS))
        }
    }

    @WorkerThread
    fun getServiceUpdateLastUpdateCode(default: Int) =
        prefLcl.getInt(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_CODE), default)

    @WorkerThread
    fun saveServiceUpdateLastUpdateCode(code: Int) {
        prefLcl.edit { putInt(prefKey(PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_CODE), code) }
    }

    // endregion
}
