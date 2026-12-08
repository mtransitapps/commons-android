package org.mtransit.android.commons.provider.gbfs

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import org.mtransit.android.commons.data.Area
import org.mtransit.android.commons.provider.bike.BikeStationStorage

class GBFSStorage @JvmOverloads constructor(
    context: Context,
    prefix: String? = null,
) : BikeStationStorage(context, prefix) {

    companion object {

        private const val PREF_KEY_AREA_MIN_LAT = "pGBFSAreaMinLat"
        private const val PREF_KEY_AREA_MAX_LAT = "pGBFSAreaMaxLat"
        private const val PREF_KEY_AREA_MIN_LON = "pGBFSAreaMinLon"
        private const val PREF_KEY_AREA_MAX_LON = "pGBFSAreaMaxLon"
    }

    @WorkerThread
    fun getArea(): Area? {
        return Area(
            minLat = getAreaMinLat(null)?.toDoubleOrNull() ?: return null,
            maxLat = getAreaMaxLat(null)?.toDoubleOrNull() ?: return null,
            minLng = getAreaMinLon(null)?.toDoubleOrNull() ?: return null,
            maxLng = getAreaMaxLon(null)?.toDoubleOrNull() ?: return null,
        )
    }

    @WorkerThread
    fun saveArea(area: Area?) {
        saveAreaMinLat(area?.minLat?.toString())
        saveAreaMaxLat(area?.maxLat?.toString())
        saveAreaMinLon(area?.minLng?.toString())
        saveAreaMaxLon(area?.maxLng?.toString())
    }

    @WorkerThread
    fun getAreaMinLat(default: String?) =
        prefLcl.getString(prefKey(PREF_KEY_AREA_MIN_LAT), default)

    @WorkerThread
    fun saveAreaMinLat(minLat: String?) {
        prefLcl.edit { putString(prefKey(PREF_KEY_AREA_MIN_LAT), minLat) }
    }

    @WorkerThread
    fun getAreaMaxLat(default: String?) =
        prefLcl.getString(prefKey(PREF_KEY_AREA_MAX_LAT), default)

    @WorkerThread
    fun saveAreaMaxLat(maxLat: String?) {
        prefLcl.edit { putString(prefKey(PREF_KEY_AREA_MAX_LAT), maxLat) }
    }

    @WorkerThread
    fun getAreaMinLon(default: String?) =
        prefLcl.getString(prefKey(PREF_KEY_AREA_MIN_LON), default)

    @WorkerThread
    fun saveAreaMinLon(minLon: String?) {
        prefLcl.edit { putString(prefKey(PREF_KEY_AREA_MIN_LON), minLon) }
    }

    @WorkerThread
    fun getAreaMaxLon(default: String?) =
        prefLcl.getString(prefKey(PREF_KEY_AREA_MAX_LON), default)

    @WorkerThread
    fun saveAreaMaxLon(maxLon: String?) {
        prefLcl.edit { putString(prefKey(PREF_KEY_AREA_MAX_LON), maxLon) }
    }
}
