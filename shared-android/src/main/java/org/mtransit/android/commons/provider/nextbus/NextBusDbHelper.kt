package org.mtransit.android.commons.provider.nextbus

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SqlUtils
import org.mtransit.android.commons.provider.common.MTSQLiteOpenHelper
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateDbHelper
import org.mtransit.android.commons.provider.status.StatusProvider.StatusDbHelper
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationDbHelper

/**
 * Stores statuses, vehicle locations & service updates (messages).
 */
class NextBusDbHelper @JvmOverloads constructor(
    context: Context,
    private val storage: NextBusStorage,
    dbNamePrefix: String? = null,
    private val dbName: String = dbNamePrefix?.let { "${it}_$DB_NAME" } ?: DB_NAME,
    dbVersion: Int = getNextBusDbVersion(context),
) : MTSQLiteOpenHelper(context, dbName, null, dbVersion) {

    companion object {
        private val LOG_TAG: String = NextBusDbHelper::class.java.simpleName

        /**
         * Override if multiple [NextBusDbHelper] implementations in same app.
         */
        private const val DB_NAME = "nextbus.db"

        const val T_NEXT_BUS_VEHICLE_LOCATION = VehicleLocationDbHelper.T_VEHICLE_LOCATION

        private val T_NEXT_BUS_VEHICLE_LOCATION_SQL_CREATE = VehicleLocationDbHelper.getSqlCreateBuilder(T_NEXT_BUS_VEHICLE_LOCATION).build()

        private val T_NEXT_BUS_VEHICLE_LOCATION_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_NEXT_BUS_VEHICLE_LOCATION)

        const val T_NEXT_BUS_SERVICE_UPDATE = ServiceUpdateDbHelper.T_SERVICE_UPDATE

        private val T_NEXT_BUS_SERVICE_UPDATE_SQL_CREATE = ServiceUpdateDbHelper.getSqlCreateBuilder(T_NEXT_BUS_SERVICE_UPDATE).build()

        private val T_NEXT_BUS_SERVICE_UPDATE_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_NEXT_BUS_SERVICE_UPDATE)

        const val T_NEXT_BUS_STATUS = StatusDbHelper.T_STATUS

        private val T_NEXT_BUS_STATUS_SQL_CREATE = StatusDbHelper.getSqlCreateBuilder(T_NEXT_BUS_STATUS).build()

        private val T_NEXT_BUS_STATUS_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_NEXT_BUS_STATUS)

        private var dbVersion = -1

        /**
         * Override if multiple [NextBusDbHelper] in same app.
         */
        @JvmStatic
        fun getNextBusDbVersion(context: Context): Int {
            if (dbVersion < 0) {
                var newDbVersion = context.resources.getInteger(R.integer.next_bus_db_version)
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
        db.execSQL(T_NEXT_BUS_SERVICE_UPDATE_SQL_DROP)
        db.execSQL(T_NEXT_BUS_STATUS_SQL_DROP)
        db.execSQL(T_NEXT_BUS_VEHICLE_LOCATION_SQL_DROP)
        initAllDbTables(db)
    }

    fun isDbExist(context: Context) = SqlUtils.isDbExist(context, dbName)

    private fun initAllDbTables(db: SQLiteDatabase) {
        db.execSQL(T_NEXT_BUS_SERVICE_UPDATE_SQL_CREATE)
        db.execSQL(T_NEXT_BUS_STATUS_SQL_CREATE)
        db.execSQL(T_NEXT_BUS_VEHICLE_LOCATION_SQL_CREATE)
        storage.saveServiceUpdateLastUpdateMs(null)
    }
}
