package org.mtransit.android.commons.provider;

import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.annotation.VisibleForTesting;
import androidx.collection.ArrayMap;

import org.mtransit.android.commons.AppUpdateUtils;
import org.mtransit.android.commons.FileUtils;
import org.mtransit.android.commons.LocationUtils;
import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.SqlUtils;
import org.mtransit.android.commons.StringUtils;
import org.mtransit.android.commons.UriUtils;
import org.mtransit.android.commons.data.Area;
import org.mtransit.android.commons.data.DataSourceTypeId;
import org.mtransit.android.commons.data.POIStatus;
import org.mtransit.android.commons.data.ScheduleTimestamps;
import org.mtransit.android.commons.provider.agency.AgencyProvider;
import org.mtransit.android.commons.provider.bike.BikeStationProvider;
import org.mtransit.android.commons.provider.gtfs.GTFSCurrentNextProvider;
import org.mtransit.android.commons.provider.gtfs.GTFSPOIProvider;
import org.mtransit.android.commons.provider.gtfs.GTFSProviderDbHelper;
import org.mtransit.android.commons.provider.gtfs.GTFSRDSProvider;
import org.mtransit.android.commons.provider.gtfs.GTFSStaticDb;
import org.mtransit.android.commons.provider.gtfs.GTFSScheduleTimestampsProvider;
import org.mtransit.android.commons.provider.gtfs.GTFSStatusProvider;
import org.mtransit.android.commons.provider.poi.POIProviderContract;
import org.mtransit.android.commons.provider.scheduletimestamp.ScheduleTimestampsProviderContract;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.commons.GTFSCommons;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;

@SuppressWarnings("WeakerAccess")
// DO NOT MOVE: referenced in modules AndroidManifest.xml
@SuppressLint("Registered")
public class GTFSProvider extends AgencyProvider implements
		POIProviderContract,
		StatusProviderContract,
		ScheduleTimestampsProviderContract,
		GTFSProviderContract {

	private static final String LOG_TAG = GTFSProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	protected static final int ROUTE_LOGO = 10;

	@NonNull
	private static final Object DB_HELPER_LOCK = new Object();

	@NonNull
	private static final Object DB_RESET_LOCK = new Object();

	private static final int MAX_RETIRED_HELPER_RETRIES = 3;

	@Nullable
	private static GTFSProviderDbHelper dbHelper;

	private static int activeResetCount = 0;

	private static volatile int currentDbVersion = -1;

	@Nullable
	private static UriMatcher uriMatcher = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	private static UriMatcher getURIMATCHER(@NonNull Context context) {
		if (uriMatcher == null) {
			uriMatcher = getNewUriMatcher(getAUTHORITY(context));
		}
		return uriMatcher;
	}

	@NonNull
	@Override
	public UriMatcher getURI_MATCHER() {
		return getURIMATCHER(requireContextCompat());
	}

	@NonNull
	public static UriMatcher getNewUriMatcher(@NonNull String authority) {
		UriMatcher URI_MATCHER = AgencyProvider.getNewUriMatcher(authority);
		GTFSStatusProvider.append(URI_MATCHER, authority);
		GTFSPOIProvider.append(URI_MATCHER, authority);
		GTFSScheduleTimestampsProvider.append(URI_MATCHER, authority);
		GTFSRDSProvider.append(URI_MATCHER, authority);
		//
		URI_MATCHER.addURI(authority, GTFSProviderContract.ROUTE_LOGO_PATH, ROUTE_LOGO);
		return URI_MATCHER;
	}

	@Nullable
	private static String sourceLabel = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public static String getSOURCE_LABEL(@NonNull Context context) {
		if (sourceLabel == null) {
			sourceLabel = context.getResources().getString(R.string.gtfs_rts_source_label); // do not change to avoid breaking compat w/ old modules
		}
		return sourceLabel;
	}

	@Nullable
	private static String authority = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public static String getAUTHORITY(@NonNull Context context) {
		if (authority == null) {
			authority = context.getResources().getString(R.string.gtfs_rts_authority); // do not change to avoid breaking compat w/ old modules
		}
		return authority;
	}

	@Nullable
	private static Uri authorityUri = null;

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	private static Uri getAUTHORITYURI(@NonNull Context context) {
		if (authorityUri == null) {
			authorityUri = UriUtils.newContentUri(getAUTHORITY(context));
		}
		return authorityUri;
	}

	@Nullable
	private static String areaMinLat = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public static String getAREA_MIN_LAT(@NonNull Context context) {
		GTFSCurrentNextProvider.checkForNextData(context);
		if (areaMinLat == null) {
			if (GTFSCurrentNextProvider.hasCurrentData(context)) {
				if (GTFSCurrentNextProvider.isNextData(context)) {
					areaMinLat = context.getResources().getString(R.string.next_gtfs_rts_area_min_lat); // do not change to avoid breaking compat w/ old modules
				} else { // CURRENT = default
					areaMinLat = context.getResources().getString(R.string.current_gtfs_rts_area_min_lat); // do not change to avoid breaking compat w/ old modules
				}
			} else {
				areaMinLat = context.getResources().getString(R.string.gtfs_rts_area_min_lat); // do not change to avoid breaking compat w/ old modules
			}
		}
		return areaMinLat;
	}

	@Nullable
	private static String areaMaxLat = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public static String getAREA_MAX_LAT(@NonNull Context context) {
		GTFSCurrentNextProvider.checkForNextData(context);
		if (areaMaxLat == null) {
			if (GTFSCurrentNextProvider.hasCurrentData(context)) {
				if (GTFSCurrentNextProvider.isNextData(context)) {
					areaMaxLat = context.getResources().getString(R.string.next_gtfs_rts_area_max_lat); // do not change to avoid breaking compat w/ old modules
				} else { // CURRENT = default
					areaMaxLat = context.getResources().getString(R.string.current_gtfs_rts_area_max_lat); // do not change to avoid breaking compat w/ old modules
				}
			} else {
				areaMaxLat = context.getResources().getString(R.string.gtfs_rts_area_max_lat); // do not change to avoid breaking compat w/ old modules
			}
		}
		return areaMaxLat;
	}

	@Nullable
	private static String areaMinLng = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public static String getAREA_MIN_LNG(@NonNull Context context) {
		GTFSCurrentNextProvider.checkForNextData(context);
		if (areaMinLng == null) {
			if (GTFSCurrentNextProvider.hasCurrentData(context)) {
				if (GTFSCurrentNextProvider.isNextData(context)) {
					areaMinLng = context.getResources().getString(R.string.next_gtfs_rts_area_min_lng); // do not change to avoid breaking compat w/ old modules
				} else { // CURRENT = default
					areaMinLng = context.getResources().getString(R.string.current_gtfs_rts_area_min_lng); // do not change to avoid breaking compat w/ old modules
				}
			} else {
				areaMinLng = context.getResources().getString(R.string.gtfs_rts_area_min_lng); // do not change to avoid breaking compat w/ old modules
			}
		}
		return areaMinLng;
	}

	@Nullable
	private static String areaMaxLng = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public static String getAREA_MAX_LNG(@NonNull Context context) {
		GTFSCurrentNextProvider.checkForNextData(context);
		if (areaMaxLng == null) {
			if (GTFSCurrentNextProvider.hasCurrentData(context)) {
				if (GTFSCurrentNextProvider.isNextData(context)) {
					areaMaxLng = context.getResources().getString(R.string.next_gtfs_rts_area_max_lng); // do not change to avoid breaking compat w/ old modules
				} else { // CURRENT = default
					areaMaxLng = context.getResources().getString(R.string.current_gtfs_rts_area_max_lng); // do not change to avoid breaking compat w/ old modules
				}
			} else {
				areaMaxLng = context.getResources().getString(R.string.gtfs_rts_area_max_lng); // do not change to avoid breaking compat w/ old modules
			}
		}
		return areaMaxLng;
	}

	public static void onCurrentNextDataChange(@NonNull Context context) {
		areaMinLat = null;
		areaMaxLat = null;
		areaMinLng = null;
		areaMaxLng = null;
		synchronized (DB_HELPER_LOCK) {
			activeResetCount++;
		}
		try {
			synchronized (DB_RESET_LOCK) {
				final GTFSProviderDbHelper helperToClose;
				synchronized (DB_HELPER_LOCK) {
					helperToClose = dbHelper;
					dbHelper = null;
				}
				GTFSStaticDb.invalidateForReset(helperToClose, true);
				if (helperToClose != null) {
					helperToClose.close();
				}
				GTFSStaticDb.deleteDbForReset(context, GTFSProviderDbHelper.DB_NAME);
			}
		} finally {
			synchronized (DB_HELPER_LOCK) {
				activeResetCount--;
				if (activeResetCount == 0) {
					DB_HELPER_LOCK.notifyAll();
				}
			}
		}
	}

	private static void awaitResetLocked() {
		boolean interrupted = false;
		while (activeResetCount > 0) {
			try {
				DB_HELPER_LOCK.wait();
			} catch (InterruptedException e) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public void deploySync() {
		try {
			getReadDB(); // trigger create/update DB if necessary
		} catch (Exception e) {
			MTLog.w(this, e, "Error while deploying DB!");
		}
	}

	@VisibleForTesting
	@NonNull
	GTFSProviderDbHelper getDBHelper(@NonNull Context context) {
		GTFSProviderDbHelper helperToClose = null;
		final GTFSProviderDbHelper helper;
		synchronized (DB_HELPER_LOCK) {
			awaitResetLocked();
			if (dbHelper == null) { // initialize
				dbHelper = getNewDbHelper(context);
				currentDbVersion = getCurrentDbVersion(context);
			} else { // reset
				try {
					final int newDbVersion = getCurrentDbVersion(context);
					if (currentDbVersion != newDbVersion) {
						helperToClose = dbHelper;
						dbHelper = getNewDbHelper(context);
						currentDbVersion = newDbVersion;
					}
				} catch (Exception e) { // fail if locked, will try again later
					MTLog.w(this, e, "Can't check DB version!");
				}
			}
			helper = dbHelper;
		}
		if (helperToClose != null) {
			GTFSStaticDb.invalidateForReset(helperToClose, false);
			try {
				helperToClose.close();
			} catch (Exception e) { // fail if locked, will try again later
				MTLog.w(this, e, "Can't close old DB helper!");
			}
		}
		return helper;
	}

	@NonNull
	private GTFSProviderDbHelper getDBHelper() {
		return getDBHelper(requireContextCompat());
	}

	@NonNull
	@Override
	public SQLiteDatabase getReadDB() {
		for (int attempt = 0; ; attempt++) {
			try {
				return getDBHelper().getReadableDatabase();
			} catch (GTFSProviderDbHelper.RetiredDbHelperException e) {
				if (attempt + 1 >= MAX_RETIRED_HELPER_RETRIES) {
					throw e;
				}
			}
		}
	}

	@NonNull
	@Override
	public SQLiteDatabase getWriteDB() {
		for (int attempt = 0; ; attempt++) {
			try {
				return getDBHelper().getWritableDatabase();
			} catch (GTFSProviderDbHelper.RetiredDbHelperException e) {
				if (attempt + 1 >= MAX_RETIRED_HELPER_RETRIES) {
					throw e;
				}
			}
		}
	}

	@Override
	public long getStatusValidityInMs(boolean inFocus) {
		return GTFSStatusProvider.getStatusValidityInMs(inFocus);
	}

	@Override
	public long getStatusMaxValidityInMs() {
		return GTFSStatusProvider.getStatusMaxValidityInMs();
	}

	@Override
	public long getMinDurationBetweenStatusRefreshInMs(boolean inFocus) {
		return GTFSStatusProvider.getMinDurationBetweenRefreshInMs(inFocus);
	}

	@Nullable
	@Override
	public POIStatus getNewStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		return GTFSStatusProvider.getNewStatus(this, statusFilter);
	}

	@NonNull
	@Override
	public ScheduleTimestamps getScheduleTimestamps(@NonNull ScheduleTimestampsProviderContract.Filter filter) {
		return GTFSScheduleTimestampsProvider.getScheduleTimestamps(this, filter);
	}

	@Override
	public void cacheStatus(@NonNull POIStatus newStatusToCache) {
		GTFSStatusProvider.cacheStatusS(this, newStatusToCache);
	}

	@Nullable
	@Override
	public POIStatus getCachedStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		return GTFSStatusProvider.getCachedStatus(this, statusFilter);
	}

	@Override
	public boolean purgeUselessCachedStatuses() {
		return GTFSStatusProvider.purgeUselessCachedStatuses(this);
	}

	@Override
	public boolean deleteCachedStatus(int cachedStatusId) {
		return GTFSStatusProvider.deleteCachedStatus(this, cachedStatusId);
	}

	@NonNull
	@Override
	public String getStatusDbTableName() {
		return GTFSStatusProvider.getStatusDbTableName(this);
	}

	@NonNull
	@Override
	public Uri getAuthorityUri() {
		return getAUTHORITYURI(requireContextCompat());
	}

	@Nullable
	@Override
	public Cursor queryMT(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String sortOrder) {
		Cursor cursor = super.queryMT(uri, projection, selection, selectionArgs, sortOrder);
		if (cursor != null) {
			return cursor;
		}
		cursor = GTFSPOIProvider.queryS(this, uri, selection);
		if (cursor != null) {
			return cursor;
		}
		cursor = GTFSStatusProvider.queryS(this, uri, selection);
		if (cursor != null) {
			return cursor;
		}
		cursor = GTFSScheduleTimestampsProvider.queryS(this, uri, selection);
		if (cursor != null) {
			return cursor;
		}
		cursor = GTFSRDSProvider.queryS(this, uri, projection, selection, selectionArgs, sortOrder);
		if (cursor != null) {
			return cursor;
		}
		switch (getURIMATCHER(requireContextCompat()).match(uri)) {
		case ROUTE_LOGO:
			MTLog.v(this, "query>ROUTE_LOGO");
			return getRouteLogo(requireContextCompat());
		default:
			throw new IllegalArgumentException(String.format("Unknown URI (query): '%s'", uri));
		}
	}

	@Nullable
	@Override
	public Cursor getSearchSuggest(@Nullable String query) {
		return GTFSPOIProvider.getSearchSuggest(this, query);
	}

	@Nullable
	@Override
	public String getSearchSuggestTable() {
		return GTFSPOIProvider.getSearchSuggestTable(this);
	}

	@Nullable
	@Override
	public ArrayMap<String, String> getSearchSuggestProjectionMap() {
		return GTFSPOIProvider.getSearchSuggestProjectionMap(this);
	}

	@Override
	public long getPoiValidityInMs() {
		return GTFSPOIProvider.getPOIValidityInMs(this);
	}

	@Nullable
	private InputStream openStaticPayload(@NonNull String table, long id) {
		for (int attempt = 0; ; attempt++) {
			final GTFSProviderDbHelper helper = getDBHelper();
			try {
				if (!helper.isStaticDbDeployed()) {
					return null;
				}
				return openStaticPayload(helper.getReadableDatabase(), table, id);
			} catch (GTFSProviderDbHelper.RetiredDbHelperException e) {
				if (attempt + 1 >= MAX_RETIRED_HELPER_RETRIES) {
					throw e;
				}
			}
		}
	}

	@VisibleForTesting
	@Nullable
	InputStream openStaticPayload(@NonNull SQLiteDatabase db, @NonNull String table, long id) {
		return GTFSStaticDb.openPayload(db, table, id);
	}

	@Nullable
	public InputStream getScheduleStopInputStream(int stopId, @NonNull String legacyFileName) {
		try {
			final InputStream staticInputStream = openStaticPayload(
					GTFSCommons.T_SCHEDULE_STOP,
					stopId
			);
			if (staticInputStream != null) return staticInputStream;
		} catch (Exception e) {
			MTLog.w(LOG_TAG, e, "Error reading schedule stop from static DB, falling back to legacy file.");
		}
		final Context context = requireContextCompat();
		@SuppressLint("DiscouragedApi")
		final int fileId = context.getResources().getIdentifier(legacyFileName, "raw", context.getPackageName());
		return fileId == 0 ? null : context.getResources().openRawResource(fileId);
	}

	@Nullable
	public InputStream getFrequencyRouteInputStream(long routeId, @NonNull String legacyFileName) {
		try {
			final InputStream staticInputStream = openStaticPayload(
					GTFSCommons.T_FREQUENCY_ROUTE,
					routeId
			);
			if (staticInputStream != null) return staticInputStream;
		} catch (Exception e) {
			MTLog.w(LOG_TAG, e, "Error reading frequency route from static DB, falling back to legacy file.");
		}
		final Context context = requireContextCompat();
		@SuppressLint("DiscouragedApi")
		final int fileId = context.getResources().getIdentifier(legacyFileName, "raw", context.getPackageName());
		return fileId == 0 ? null : context.getResources().openRawResource(fileId);
	}

	@Nullable
	@Override
	public Cursor getPOI(@Nullable POIProviderContract.Filter poiFilter) {
		return GTFSPOIProvider.getPOI(this, poiFilter);
	}

	@Nullable
	@Override
	public Cursor getPOIFromDB(@Nullable POIProviderContract.Filter poiFilter) {
		return GTFSPOIProvider.getPOIFromDB(this, poiFilter);
	}

	@NonNull
	@Override
	public String[] getPoiProjection() {
		return GTFSPOIProvider.getPOIProjection(this);
	}

	@NonNull
	@Override
	public ArrayMap<String, String> getPoiProjectionMap() {
		return GTFSPOIProvider.getPOIProjectionMap(this);
	}

	@NonNull
	@Override
	public String getPOITable() {
		return GTFSPOIProvider.getPOITable(this);
	}

	@Nullable
	@Override
	public String getSortOrder(@NonNull Uri uri) {
		String sortOrder = GTFSPOIProvider.getSortOrderS(this, uri);
		if (sortOrder != null) {
			return sortOrder;
		}
		sortOrder = GTFSStatusProvider.getSortOrderS(this, uri);
		if (sortOrder != null) {
			return sortOrder;
		}
		sortOrder = GTFSRDSProvider.getSortOrderS(this, uri);
		if (sortOrder != null) {
			return sortOrder;
		}
		switch (getURIMATCHER(requireContextCompat()).match(uri)) {
		case ROUTE_LOGO:
			return null;
		default:
			return super.getSortOrder(uri);
		}
	}

	@Nullable
	@Override
	public String getTypeMT(@NonNull Uri uri) {
		String type = GTFSPOIProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		type = GTFSStatusProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		type = GTFSRDSProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		switch (getURIMATCHER(requireContextCompat()).match(uri)) {
		case ROUTE_LOGO:
			return null;
		default:
			return super.getTypeMT(uri);
		}
	}

	@Override
	public int deleteMT(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
		MTLog.w(this, "The delete method is not available.");
		return 0;
	}

	@Override
	public int updateMT(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection, @Nullable String[] selectionArgs) {
		MTLog.w(this, "The update method is not available.");
		return 0;
	}

	@Nullable
	@Override
	public Uri insertMT(@NonNull Uri uri, @Nullable ContentValues values) {
		MTLog.w(this, "The insert method is not available.");
		return null;
	}

	@Override
	public boolean isAgencyDeployed() {
		return SqlUtils.isDbExist(requireContextCompat(), getDbName());
	}

	@Override
	public boolean isAgencySetupRequired() {
		final Context context = requireContextCompat();
		boolean setupRequired = false;
		if (currentDbVersion > 0 && currentDbVersion != getCurrentDbVersion(context)) {
			setupRequired = true; // live update required => update
		} else if (!isAgencyDeployed()) {
			setupRequired = true; // not deployed => initialization
		} else if (SqlUtils.getCurrentDbVersion(requireContextCompat(), getDbName()) != getCurrentDbVersion(context)) {
			setupRequired = true; // update required => update
		}
		return setupRequired;
	}

	@NonNull
	@Override
	public UriMatcher getAgencyUriMatcher() {
		return getURIMATCHER(requireContextCompat());
	}

	@Override
	public int getStatusType() {
		return GTFSStatusProvider.getStatusType(this);
	}

	@Override
	public int getAgencyVersion() {
		return getCurrentDbVersion(requireContextCompat());
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public String getDbName() {
		return GTFSProviderDbHelper.DB_NAME;
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@StringRes
	@Override
	public int getAgencyLabelResId() {
		return R.string.gtfs_rts_label; // do not change to avoid breaking compat w/ old modules
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	@Override
	public String getAgencyColorString(@NonNull Context context) {
		return context.getString(R.string.gtfs_rts_color); // do not change to avoid breaking compat w/ old modules
	}

	@Nullable
	@Override
	public String getAgencyTimeZoneId(@NonNull Context context) {
		return context.getString(R.string.gtfs_rts_timezone);
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@Override
	public int getAgencyShortNameResId() {
		return R.string.gtfs_rts_short_name; // do not change to avoid breaking compat w/ old modules
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	@Override
	public Area getAgencyArea(@NonNull Context context) {
		String minLatS = getAREA_MIN_LAT(context);
		double minLat = TextUtils.isEmpty(minLatS) ? LocationUtils.MIN_LAT : Double.parseDouble(minLatS);
		String maxLatS = getAREA_MAX_LAT(context);
		double maxLat = TextUtils.isEmpty(maxLatS) ? LocationUtils.MAX_LAT : Double.parseDouble(maxLatS);
		String minLngS = getAREA_MIN_LNG(context);
		double minLng = TextUtils.isEmpty(minLngS) ? LocationUtils.MIN_LNG : Double.parseDouble(minLngS);
		String maxLngS = getAREA_MAX_LNG(context);
		double maxLng = TextUtils.isEmpty(maxLngS) ? LocationUtils.MAX_LNG : Double.parseDouble(maxLngS);
		return new Area(minLat, maxLat, minLng, maxLng);
	}

	@Override
	public int getAgencyMaxValidSec(@NonNull Context context) {
		return GTFSCurrentNextProvider.getLAST_LAST_DEPARTURE_IN_SEC(context);
	}

	@Override
	public int getAvailableVersionCode(@NonNull Context context, @Nullable String filterS) {
		return AppUpdateUtils.getAvailableVersionCode(context, filterS);
	}

	@NonNull
	@Override
	public String getContactUsWeb(@NonNull Context context) {
		return context.getResources().getString(R.string.gtfs_rts_contact_us); // do not change to avoid breaking compat w/ old modules
	}

	@NonNull
	@Override
	public String getContactUsWebFr(@NonNull Context context) {
		return context.getResources().getString(R.string.gtfs_rts_contact_us_fr); // do not change to avoid breaking compat w/ old modules
	}

	@NonNull
	@Override
	public String getFaresWeb(@NonNull Context context) {
		return context.getResources().getString(R.string.gtfs_rts_fares); // do not change to avoid breaking compat w/ old modules
	}

	@NonNull
	@Override
	public String getFaresWebFr(@NonNull Context context) {
		return context.getResources().getString(R.string.gtfs_rts_fares_fr); // do not change to avoid breaking compat w/ old modules
	}

	@DataSourceTypeId.DataSourceType
	@Override
	public int getExtendedTypeId(@NonNull Context context) {
		final int typeId = context.getResources().getInteger(R.integer.gtfs_rts_agency_extended_type); // do not change to avoid breaking compat w/ old modules
		if (typeId < 0) {
			return DataSourceTypeId.INVALID;
		}
		return typeId;
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	private int getCurrentDbVersion(@NonNull Context context) {
		return GTFSProviderDbHelper.getDbVersion(context);
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	public GTFSProviderDbHelper getNewDbHelper(@NonNull Context context) {
		return new GTFSProviderDbHelper(context.getApplicationContext());
	}

	@Nullable
	private static String routeLogo = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@Nullable
	private Cursor getRouteLogo(@NonNull Context context) {
		if (routeLogo == null) {
			routeLogo = readRouteLogo(context);
		}
		if (routeLogo.isEmpty()) {
			return null;
		}
		MatrixCursor matrixCursor = new MatrixCursor(new String[]{"routeLogo"});
		matrixCursor.addRow(new Object[]{routeLogo});
		return matrixCursor;
	}

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	private String readRouteLogo(@NonNull Context context) {
		BufferedReader br = null;
		try {
			StringBuilder routeLogoSb = new StringBuilder();
			String line;
			br = new BufferedReader(
					new InputStreamReader(
							context.getResources().openRawResource(R.raw.gtfs_rts_route_logo), // do not change to avoid breaking compat w/ old modules
							FileUtils.getUTF8()
					),
					8192);
			while ((line = br.readLine()) != null) {
				routeLogoSb.append(line);
			}
			return routeLogoSb.toString();
		} catch (Exception e) {
			MTLog.w(this, e, "Error while loading route logo!");
			return StringUtils.EMPTY; // empty string = done
		} finally {
			FileUtils.closeQuietly(br);
		}
	}
}
