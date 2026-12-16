package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SqlUtils
import org.mtransit.android.commons.provider.common.MTSQLiteOpenHelper
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateDbHelper
import org.mtransit.android.commons.provider.status.StatusProvider.StatusDbHelper
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationDbHelper

/**
 * Stores statuses (trip updates), vehicle locations & service updates (alerts).
 */
class GTFSRealTimeDbHelper @JvmOverloads constructor(
    context: Context,
    private val storage: GtfsRealTimeStorage,
    dbNamePrefix: String? = null,
    private val dbName: String = dbNamePrefix?.let { "${it}_$DB_NAME" } ?: DB_NAME,
    dbVersion: Int = getGtfsRtDbVersion(context),
) : MTSQLiteOpenHelper(context, dbName, null, dbVersion) {

    companion object {
        private val LOG_TAG: String = GTFSRealTimeDbHelper::class.java.simpleName

        /**
         * Override if multiple [GTFSRealTimeDbHelper] implementations in same app.
         */
        private const val DB_NAME = "gtfsrealtime.db"

        const val T_GTFS_REAL_TIME_TRIP_UPDATES = StatusDbHelper.T_STATUS

        private val T_GTFS_REAL_TIME_TRIP_UPDATES_SQL_CREATE = StatusDbHelper.getSqlCreateBuilder(T_GTFS_REAL_TIME_TRIP_UPDATES).build()

        private val T_GTFS_REAL_TIME_TRIP_UPDATES_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_GTFS_REAL_TIME_TRIP_UPDATES)

        const val T_GTFS_REAL_TIME_VEHICLE_LOCATION = VehicleLocationDbHelper.T_VEHICLE_LOCATION

        private val T_GTFS_REAL_TIME_VEHICLE_LOCATION_SQL_CREATE = VehicleLocationDbHelper.getSqlCreateBuilder(T_GTFS_REAL_TIME_VEHICLE_LOCATION).build()

        private val T_GTFS_REAL_TIME_VEHICLE_LOCATION_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_GTFS_REAL_TIME_VEHICLE_LOCATION)

        const val T_GTFS_REAL_TIME_SERVICE_UPDATE = ServiceUpdateDbHelper.T_SERVICE_UPDATE

        private val T_GTFS_REAL_TIME_SERVICE_UPDATE_SQL_CREATE = ServiceUpdateDbHelper.getSqlCreateBuilder(T_GTFS_REAL_TIME_SERVICE_UPDATE).build()

        private val T_GTFS_REAL_TIME_SERVICE_UPDATE_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_GTFS_REAL_TIME_SERVICE_UPDATE)

        private var dbVersion = -1

        /**
         * Override if multiple [GTFSRealTimeDbHelper] in same app.
         */
        @JvmStatic
        fun getGtfsRtDbVersion(context: Context): Int {
            if (dbVersion < 0) {
                var newDbVersion = context.resources.getInteger(R.integer.gtfs_real_time_db_version)
                newDbVersion++ // add "status" table
                newDbVersion++ // add "vehicle_location" table
                newDbVersion = ServiceUpdateDbHelper.bumpDBVersion(newDbVersion)
                newDbVersion = VehicleLocationDbHelper.bumpDBVersion(newDbVersion)
                dbVersion = newDbVersion
            }
            return dbVersion
        }
    }

    override fun getLogTag() = LOG_TAG

    override fun onCreateMT(db: SQLiteDatabase) {
        initAllDbTables(db)
    }

    override fun onUpgradeMT(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL(T_GTFS_REAL_TIME_TRIP_UPDATES_SQL_DROP)
        db.execSQL(T_GTFS_REAL_TIME_VEHICLE_LOCATION_SQL_DROP)
        db.execSQL(T_GTFS_REAL_TIME_SERVICE_UPDATE_SQL_DROP)
        initAllDbTables(db)
    }

    fun isDbExist(context: Context) = SqlUtils.isDbExist(context, dbName)

    private fun initAllDbTables(db: SQLiteDatabase) {
        db.execSQL(T_GTFS_REAL_TIME_TRIP_UPDATES_SQL_CREATE)
        db.execSQL(T_GTFS_REAL_TIME_VEHICLE_LOCATION_SQL_CREATE)
        db.execSQL(T_GTFS_REAL_TIME_SERVICE_UPDATE_SQL_CREATE)
        storage.saveServiceUpdateLastUpdateMs(null)
        storage.saveTripUpdateLastUpdateMs(null)
        storage.saveVehicleLocationLastUpdateMs(null)
    }
}
