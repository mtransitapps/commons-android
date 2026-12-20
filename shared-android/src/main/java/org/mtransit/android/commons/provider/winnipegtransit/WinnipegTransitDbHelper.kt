package org.mtransit.android.commons.provider.winnipegtransit

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.mtransit.android.commons.R
import org.mtransit.android.commons.SqlUtils
import org.mtransit.android.commons.provider.common.MTSQLiteOpenHelper
import org.mtransit.android.commons.provider.news.NewsProvider.NewsDbHelper
import org.mtransit.android.commons.provider.status.StatusProvider.StatusDbHelper

class WinnipegTransitDbHelper @JvmOverloads constructor(
    context: Context,
    private val storage: WinnipegTransitStorage,
    dbNamePrefix: String? = null,
    private val dbName: String = dbNamePrefix?.let { "${it}_$DB_NAME" } ?: DB_NAME,
    dbVersion: Int = getWinnipegTransitDbVersion(context),
) : MTSQLiteOpenHelper(context, dbName, null, dbVersion) {

    companion object {
        private val LOG_TAG: String = WinnipegTransitDbHelper::class.java.simpleName

        /**
         * Override if multiple [WinnipegTransitDbHelper] implementations in same app.
         */
        private const val DB_NAME = "winnipegtransit.db"

        const val T_WEB_SERVICE_STATUS = StatusDbHelper.T_STATUS

        private val T_WEB_SERVICE_STATUS_SQL_CREATE = StatusDbHelper.getSqlCreateBuilder(T_WEB_SERVICE_STATUS).build()

        private val T_WEB_SERVICE_STATUS_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_WEB_SERVICE_STATUS)

        const val T_WEB_SERVICE_NEWS = NewsDbHelper.T_NEWS

        private val T_WEB_SERVICE_NEWS_SQL_CREATE = NewsDbHelper.getSqlCreateBuilder(T_WEB_SERVICE_NEWS).build()

        private val T_WEB_SERVICE_NEWS_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_WEB_SERVICE_NEWS)

        private var dbVersion = -1

        /**
         * Override if multiple [WinnipegTransitDbHelper] in same app.
         */
        @JvmStatic
        fun getWinnipegTransitDbVersion(context: Context): Int {
            if (dbVersion < 0) {
                dbVersion = context.resources.getInteger(R.integer.winnipeg_transit_db_version)
                dbVersion++ // add news articles images URLs do DB -> FORCE DB update
            }
            return dbVersion
        }
    }

    override fun getLogTag() = LOG_TAG

    override fun onCreateMT(db: SQLiteDatabase) {
        initAllDbTables(db)
    }

    override fun onUpgradeMT(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL(T_WEB_SERVICE_STATUS_SQL_DROP)
        db.execSQL(T_WEB_SERVICE_NEWS_SQL_DROP)
        initAllDbTables(db)
    }

    fun isDbExist(context: Context) = SqlUtils.isDbExist(context, dbName)

    private fun initAllDbTables(db: SQLiteDatabase) {
        db.execSQL(T_WEB_SERVICE_STATUS_SQL_CREATE)
        db.execSQL(T_WEB_SERVICE_NEWS_SQL_CREATE)
        storage.saveNewsLastUpdateMs(null)
    }
}
