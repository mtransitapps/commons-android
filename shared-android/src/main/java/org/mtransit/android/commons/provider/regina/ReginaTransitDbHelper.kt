package org.mtransit.android.commons.provider.regina

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SqlUtils
import org.mtransit.android.commons.provider.common.MTSQLiteOpenHelper
import org.mtransit.android.commons.provider.status.StatusProvider.StatusDbHelper

class ReginaTransitDbHelper @JvmOverloads constructor(
    context: Context,
    dbNamePrefix: String? = null,
    private val dbName: String = dbNamePrefix?.let { "${it}_$DB_NAME" } ?: DB_NAME,
    dbVersion: Int = getReginaDbVersion(context),
) : MTSQLiteOpenHelper(context, dbName, null, dbVersion) {

    companion object {
        private val LOG_TAG: String = ReginaTransitDbHelper::class.java.simpleName

        private const val DB_NAME = "reginatransit.db"

        const val T_TRANSIT_LIVE_STATUS = StatusDbHelper.T_STATUS

        private val T_TRANSIT_LIVE_STATUS_SQL_CREATE = StatusDbHelper.getSqlCreateBuilder(T_TRANSIT_LIVE_STATUS).build()

        private val T_TRANSIT_LIVE_STATUS_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_TRANSIT_LIVE_STATUS)

        private var dbVersion = -1

        @JvmStatic
        fun getReginaDbVersion(context: Context): Int {
            if (dbVersion < 0) {
                dbVersion = context.resources.getInteger(R.integer.regina_transit_db_version)
            }
            return dbVersion
        }
    }

    override fun getLogTag() = LOG_TAG

    override fun onCreateMT(db: SQLiteDatabase) {
        db.execSQL(T_TRANSIT_LIVE_STATUS_SQL_CREATE)
    }

    override fun onUpgradeMT(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL(T_TRANSIT_LIVE_STATUS_SQL_DROP)
        db.execSQL(T_TRANSIT_LIVE_STATUS_SQL_CREATE)
    }

    fun isDbExist(context: Context) = SqlUtils.isDbExist(context, dbName)
}
