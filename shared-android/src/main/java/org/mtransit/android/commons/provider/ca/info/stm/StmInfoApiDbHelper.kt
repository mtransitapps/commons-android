package org.mtransit.android.commons.provider.ca.info.stm

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SqlUtils
import org.mtransit.android.commons.provider.common.MTSQLiteOpenHelper
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateDbHelper
import org.mtransit.android.commons.provider.status.StatusProvider.StatusDbHelper

/**
 * Stores service updates & statuses.
 */
class StmInfoApiDbHelper @JvmOverloads constructor(
    context: Context,
    private val storage: StmInfoServiceUpdateStorage,
    dbNamePrefix: String? = null,
    private val dbName: String = dbNamePrefix?.let { "${it}_$DB_NAME" } ?: DB_NAME,
    dbVersion: Int = getStmInfoApiVersion(context),
) : MTSQLiteOpenHelper(context, dbName, null, dbVersion) {

    companion object {
        private val LOG_TAG: String = StmInfoApiDbHelper::class.java.simpleName

        /**
         * Override if multiple [StmInfoApiDbHelper] implementations in same app.
         */
        private const val DB_NAME = "stm_info_api.db"

        const val T_STM_INFO_API_SERVICE_UPDATE = ServiceUpdateDbHelper.T_SERVICE_UPDATE

        private val T_STM_INFO_API_SERVICE_UPDATE_SQL_CREATE =
            ServiceUpdateDbHelper.getSqlCreateBuilder(T_STM_INFO_API_SERVICE_UPDATE).build()

        private val T_STM_INFO_API_SERVICE_UPDATE_SQL_DROP =
            SqlUtils.getSQLDropIfExistsQuery(T_STM_INFO_API_SERVICE_UPDATE)

        const val T_STM_INFO_API_STATUS = StatusDbHelper.T_STATUS

        private val T_STM_INFO_API_STATUS_SQL_CREATE = StatusDbHelper.getSqlCreateBuilder(T_STM_INFO_API_STATUS).build()

        private val T_STM_INFO_API_STATUS_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_STM_INFO_API_STATUS)

        private var dbVersion = -1

        /**
         * Override if multiple [StmInfoApiDbHelper] in same app.
         */
        @JvmStatic
        fun getStmInfoApiVersion(context: Context): Int {
            if (dbVersion < 0) {
                var newDbVersion = context.resources.getInteger(R.integer.stm_info_api_db_version)
                newDbVersion = ServiceUpdateDbHelper.bumpDBVersion(newDbVersion)
                newDbVersion++ // "service_update" > brand new stm.info API (GTFS-RT like)
                newDbVersion++ // "service_update" > source ID change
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
        db.execSQL(T_STM_INFO_API_SERVICE_UPDATE_SQL_DROP)
        db.execSQL(T_STM_INFO_API_STATUS_SQL_DROP)
        initAllDbTables(db)
    }

    fun isDbExist(context: Context) = SqlUtils.isDbExist(context, dbName)

    private fun initAllDbTables(db: SQLiteDatabase) {
        db.execSQL(T_STM_INFO_API_SERVICE_UPDATE_SQL_CREATE)
        db.execSQL(T_STM_INFO_API_STATUS_SQL_CREATE)
        storage.saveServiceUpdateLastUpdate(null)
    }
}
