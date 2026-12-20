package org.mtransit.android.commons.provider.bike;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mtransit.android.commons.R;
import org.mtransit.android.commons.SqlUtils;
import org.mtransit.android.commons.provider.common.MTSQLiteOpenHelper;
import org.mtransit.android.commons.provider.poi.POIProvider;
import org.mtransit.android.commons.provider.status.StatusProvider;

public class BikeStationDbHelper extends MTSQLiteOpenHelper {

	private static final String LOG_TAG = BikeStationDbHelper.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	/**
	 * Override if multiple {@link BikeStationDbHelper} implementations in same app.
	 */
	protected static final String DB_NAME = "bikestation.db";

	static final String T_BIKE_STATION = POIProvider.POIDbHelper.T_POI;
	private static final String T_BIKE_STATION_SQL_CREATE = POIProvider.POIDbHelper.getSqlCreateBuilder(T_BIKE_STATION).build();
	private static final String T_BIKE_STATION_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_BIKE_STATION);

	static final String T_BIKE_STATION_STATUS = StatusProvider.StatusDbHelper.T_STATUS;
	private static final String T_BIKE_STATION_STATUS_SQL_CREATE = StatusProvider.StatusDbHelper.getSqlCreateBuilder(T_BIKE_STATION_STATUS).build();
	private static final String T_BIKE_STATION_STATUS_SQL_DROP = SqlUtils.getSQLDropIfExistsQuery(T_BIKE_STATION_STATUS);

	private static int dbVersion = -1;

	/**
	 * Override if multiple {@link BikeStationDbHelper} in same app.
	 */
	static int getBikeStationDbVersion(@NonNull Context context) {
		if (dbVersion < 0) {
			dbVersion = context.getResources().getInteger(R.integer.bike_station_db_version);
		}
		return dbVersion;
	}

	@NonNull
	private final String dbName;

	@NonNull
	private final BikeStationStorage storage;

	BikeStationDbHelper(@NonNull Context context, @NonNull BikeStationStorage storage, @Nullable String prefix) {
		super(context, getDbName(prefix), null, getBikeStationDbVersion(context));
		this.storage = storage;
		this.dbName = getDbName(prefix);
	}

	@NonNull
	public static String getDbName(@Nullable String prefix) {
		return prefix == null ? DB_NAME : prefix + "_" + DB_NAME;
	}

	@Override
	public void onCreateMT(@NonNull SQLiteDatabase db) {
		initAllDbTables(db);
	}

	@Override
	public void onUpgradeMT(@NonNull SQLiteDatabase db, int oldVersion, int newVersion) {
		db.execSQL(T_BIKE_STATION_SQL_DROP);
		db.execSQL(T_BIKE_STATION_STATUS_SQL_DROP);
		initAllDbTables(db);
	}

	public boolean isDbExist(@NonNull Context context) {
		return SqlUtils.isDbExist(context, this.dbName);
	}

	private void initAllDbTables(@NonNull SQLiteDatabase db) {
		db.execSQL(T_BIKE_STATION_SQL_CREATE);
		db.execSQL(T_BIKE_STATION_STATUS_SQL_CREATE);
		this.storage.clearLastUpdates();
	}
}
