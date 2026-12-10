package org.mtransit.android.commons.provider.nextbus

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.mtransit.android.commons.PreferenceUtils

class NextBusStorage @JvmOverloads constructor(
    context: Context,
    private val prefix: String? = null,
) {

    companion object {
        private const val PREF_KEY_VEHICLE_LOCATION_LAST_UPDATE_MS = "pNextBusVehicleLocationsLastUpdate"
        private const val PREF_KEY_VEHICLE_LOCATION_LAST_UPDATE_CODE = "pNextBusVehicleLocationLastUpdateCode"

        private const val PREF_KEY_SERVICE_UPDATE_LAST_UPDATE_MS = "pNextBusMessagesLastUpdate"
    }

    private val prefLcl: SharedPreferences by lazy { PreferenceUtils.getPrefLcl(context.applicationContext) }

    private fun prefKey(key: String) = prefix?.let { "$it:$key" } ?: key

    // region Vehicle location

    @WorkerThread
    fun getVehicleLocationLastUpdateMs(default: Long) =
        prefLcl.getLong(prefKey(PREF_KEY_VEHICLE_LOCATION_LAST_UPDATE_MS), default)

    @WorkerThread
    fun saveVehicleLocationLastUpdateMs(lastUpdateInMs: Long) {
        prefLcl.edit { putLong(prefKey(PREF_KEY_VEHICLE_LOCATION_LAST_UPDATE_MS), lastUpdateInMs) }
    }

    @WorkerThread
    fun getVehicleLocationLastUpdateCode(default: Int) =
        prefLcl.getInt(prefKey(PREF_KEY_VEHICLE_LOCATION_LAST_UPDATE_CODE), default)

    @WorkerThread
    fun saveVehicleLocationLastUpdateCode(code: Int) {
        prefLcl.edit { putInt(prefKey(PREF_KEY_VEHICLE_LOCATION_LAST_UPDATE_CODE), code) }
    }

    // endregion

    // region Service update (messages)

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

    // endregion
}
