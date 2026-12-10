package org.mtransit.android.commons.provider.bike;

import static org.mtransit.android.commons.provider.bike.BikeStationConfig.validateProviderConfig;

import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.annotation.WorkerThread;
import androidx.collection.ArrayMap;

import org.mtransit.android.commons.AppUpdateUtils;
import org.mtransit.android.commons.LocationUtils;
import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.SqlUtils;
import org.mtransit.android.commons.StringUtils;
import org.mtransit.android.commons.TimeUtils;
import org.mtransit.android.commons.UriUtils;
import org.mtransit.android.commons.WordUtils;
import org.mtransit.android.commons.data.Area;
import org.mtransit.android.commons.data.AvailabilityPercentStatusFilter;
import org.mtransit.android.commons.data.DataSourceTypeId;
import org.mtransit.android.commons.data.POI;
import org.mtransit.android.commons.data.POIStatus;
import org.mtransit.android.commons.provider.agency.AgencyProvider;
import org.mtransit.android.commons.provider.common.ConfigurableProvider;
import org.mtransit.android.commons.provider.common.ContentProviderConstants;
import org.mtransit.android.commons.provider.common.ProviderConfig;
import org.mtransit.android.commons.provider.common.ProviderConfigContract;
import org.mtransit.android.commons.provider.poi.POIProvider;
import org.mtransit.android.commons.provider.poi.POIProviderContract;
import org.mtransit.android.commons.provider.status.StatusProvider;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.commons.FeatureFlags;

import java.util.Locale;
import java.util.regex.Pattern;

public abstract class BikeStationProvider extends AgencyProvider implements
		ConfigurableProvider,
		POIProviderContract,
		StatusProviderContract {

	private static final String LOG_TAG = BikeStationProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	@Nullable
	protected BikeStationDbHelper dbHelper;

	private int currentDbVersion = -1;

	@Nullable
	private UriMatcher uriMatcher = null;

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	private UriMatcher getURIMATCHER(@NonNull Context context) {
		if (uriMatcher == null) {
			final String authority = getAUTHORITY(context);
			final ProviderConfig imported = this.importedProviderConfig;
			final UriMatcher newUriMatcher = imported == null
					? getNewUriMatcher(authority)
					: getNewImportedUriMatcher(authority, imported);
			if (FeatureFlags.F_EXPORT_PROVIDER_CONFIG || imported != null) {
				ProviderConfigContract.append(newUriMatcher, authority);
			}
			uriMatcher = newUriMatcher;
		}
		return uriMatcher;
	}

	@Nullable
	private String authority = null;

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	protected String getAUTHORITY(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported.getAuthority();
		}
		if (authority == null) {
			authority = context.getResources().getString(R.string.bike_station_authority);
		}
		return authority;
	}

	@Nullable
	private Uri authorityUri = null;

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	private Uri getAUTHORITYURI(@NonNull Context context) {
		if (authorityUri == null) {
			authorityUri = UriUtils.newContentUri(getAUTHORITY(context));
		}
		return authorityUri;
	}

	@Nullable
	private volatile ProviderConfig importedProviderConfig = null;

	@Nullable
	private volatile BikeStationConfig config = null;

	@Override
	public final void configureProviderConfig(@NonNull ProviderConfig config) {
		validateProviderConfig(this.importedProviderConfig, config);
		this.config = BikeStationConfig.fromProviderConfig(config);
		this.importedProviderConfig = config;
	}

	@NonNull
	public BikeStationConfig getConfig() {
		BikeStationConfig config = this.config;
		if (config == null) {
			config = BikeStationConfig.fromResources(requireContextCompat());
			this.config = config;
		}
		return config;
	}

	protected boolean hasImportedProviderConfig() {
		return this.importedProviderConfig != null;
	}

	@NonNull
	@Override
	public final ProviderConfig getProviderConfig() {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported;
		}
		final Context context = requireContextCompat();
		return BikeStationConfig.toProviderConfig(
				getConfig(),
				getAUTHORITY(context),
				context.getString(R.string.bike_station_status_for_poi_authority)
		);
	}

	@Override
	public final synchronized void closeConfiguredRuntime() {
		final BikeStationDbHelper dbHelper = this.dbHelper;
		if (dbHelper != null) {
			dbHelper.close();
		}
		this.dbHelper = null;
		this.storage = null;
	}

	@NonNull
	private BikeStationDbHelper getDBHelper(@NonNull Context context) {
		if (dbHelper == null) { // initialize
			dbHelper = getNewDbHelper(context);
			currentDbVersion = getCurrentDbVersion(context);
		} else { // reset
			try {
				if (currentDbVersion != getCurrentDbVersion(context)) {
					dbHelper.close();
					dbHelper = null;
					return getDBHelper(context);
				}
			} catch (Exception e) { // fail if locked, will try again later
				MTLog.w(this, e, "Can't check DB version!");
			}
		}
		return dbHelper;
	}

	@NonNull
	private SQLiteOpenHelper getDBHelper() {
		return getDBHelper(requireContextCompat());
	}

	@WorkerThread
	@NonNull
	@Override
	public SQLiteDatabase getReadDB() {
		return getDBHelper().getReadableDatabase();
	}

	@WorkerThread
	@NonNull
	@Override
	public SQLiteDatabase getWriteDB() {
		return getDBHelper().getWritableDatabase();
	}

	@Nullable
	@Override
	public Cursor getSearchSuggest(@Nullable String query) {
		return POIProvider.getDefaultSearchSuggest(query, this);
	}

	@Nullable
	@Override
	public Cursor getPOI(@Nullable POIProviderContract.Filter poiFilter) {
		if (poiFilter != null && poiFilter.getExtraBoolean(POIProviderContract.POI_FILTER_EXTRA_AVOID_LOADING, false)) {
			if (getLastUpdateInMs() + getPoiMaxValidityInMs() > TimeUtils.currentTimeMillis()) { // not too old to display
				final Cursor cursor = getPOIFromDB(poiFilter);
				if (cursor != null && cursor.getCount() > 0) {
					return cursor; // returned cached results instead of loading while user is waiting
				}
			}
		}
		return getPOIBikeStations(poiFilter);
	}

	@Nullable
	public abstract Cursor getPOIBikeStations(@Nullable POIProviderContract.Filter poiFilter);

	public abstract long getLastUpdateInMs();

	@Nullable
	@Override
	public Cursor getPOIFromDB(@Nullable POIProviderContract.Filter poiFilter) {
		return POIProvider.getDefaultPOIFromDB(poiFilter, this);
	}

	@Nullable
	@Override
	public POIStatus getNewStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		if (!(statusFilter instanceof AvailabilityPercentStatusFilter)) {
			MTLog.w(this, "getNewStatus() > Can't find new schedule without AvailabilityPercentStatusFilter!");
			return null;
		}
		AvailabilityPercentStatusFilter availabilityPercentStatusFilter = (AvailabilityPercentStatusFilter) statusFilter;
		return getNewBikeStationStatus(availabilityPercentStatusFilter);
	}

	@Nullable
	public abstract POIStatus getNewBikeStationStatus(@NonNull AvailabilityPercentStatusFilter filter);

	@Override
	public void cacheStatus(@NonNull POIStatus newStatusToCache) {
		StatusProvider.cacheStatusS(this, newStatusToCache);
	}

	@Nullable
	@Override
	public POIStatus getCachedStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		return StatusProvider.getCachedStatusS(this, statusFilter.getTargetUUID());
	}

	@Override
	public boolean purgeUselessCachedStatuses() {
		return StatusProvider.purgeUselessCachedStatuses(this);
	}

	@Override
	public boolean deleteCachedStatus(int cachedStatusId) {
		return StatusProvider.deleteCachedStatus(this, cachedStatusId);
	}

	@NonNull
	@Override
	public Uri getAuthorityUri() {
		return getAUTHORITYURI(requireContextCompat());
	}

	@Nullable
	@Override
	public Cursor queryMT(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String
			sortOrder) {
		if (getURI_MATCHER().match(uri) == ContentProviderConstants.CONFIG) {
			return getProviderConfig().toCursor();
		}
		if (this.importedProviderConfig != null) {
			final Cursor poiCursor = POIProvider.queryS(this, uri, selection);
			if (poiCursor != null) {
				return poiCursor;
			}
			final Cursor statusCursor = StatusProvider.queryS(this, uri, selection);
			if (statusCursor != null) {
				return statusCursor;
			}
			throw new IllegalArgumentException(String.format("Unknown URI (query): '%s'", uri));
		}
		try {
			Cursor cursor = super.queryMT(uri, projection, selection, selectionArgs, sortOrder);
			if (cursor != null) {
				return cursor;
			}
			cursor = POIProvider.queryS(this, uri, selection);
			if (cursor != null) {
				return cursor;
			}
			cursor = StatusProvider.queryS(this, uri, selection);
			if (cursor != null) {
				return cursor;
			}
			throw new IllegalArgumentException(String.format("Unknown URI (query): '%s'", uri));
		} catch (Exception e) {
			MTLog.w(this, e, "Error while resolving query '%s'!", uri);
			return null;
		}
	}

	public abstract void updateBikeStationDataIfRequired();

	public abstract void updateBikeStationStatusDataIfRequired(@NonNull StatusProviderContract.Filter statusFilter);

	@Nullable
	public String getSortOrder(@NonNull Uri uri) {
		String sortOrder = POIProvider.getSortOrderS(this, uri);
		if (sortOrder != null) {
			return sortOrder;
		}
		sortOrder = StatusProvider.getSortOrderS(this, uri);
		if (sortOrder != null) {
			return sortOrder;
		}
		return super.getSortOrder(uri);
	}

	@Nullable
	@Override
	public String getTypeMT(@NonNull Uri uri) {
		if (getURI_MATCHER().match(uri) == ContentProviderConstants.CONFIG) {
			return ProviderConfigContract.MIME_TYPE;
		}
		if (this.importedProviderConfig != null) {
			final String poiType = POIProvider.getTypeS(this, uri);
			if (poiType != null) {
				return poiType;
			}
			final String statusType = StatusProvider.getTypeS(this, uri);
			if (statusType != null) {
				return statusType;
			}
			throw new IllegalArgumentException(String.format("Unknown URI (type): '%s'", uri));
		}
		String type = POIProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		type = StatusProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		return super.getTypeMT(uri);
	}

	@Override
	public int deleteMT(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
		MTLog.w(this, "The delete method is not available.");
		return 0;
	}

	@SuppressWarnings("UnusedReturnValue")
	public int deleteAllBikeStationData() {
		int affectedRows = 0;
		try {
			affectedRows = getWriteDB().delete(BikeStationDbHelper.T_BIKE_STATION, null, null);
		} catch (Exception e) {
			MTLog.w(this, e, "Error while deleting all bike station data!");
		}
		return affectedRows;
	}

	@SuppressWarnings("UnusedReturnValue")
	public int deleteAllBikeStationStatusData() {
		int affectedRows = 0;
		try {
			affectedRows = getWriteDB().delete(BikeStationDbHelper.T_BIKE_STATION_STATUS, null, null);
		} catch (Exception e) {
			MTLog.w(this, e, "Error while deleting all bike station status data!");
		}
		return affectedRows;
	}

	@NonNull
	@Override
	public String getStatusDbTableName() {
		return BikeStationDbHelper.T_BIKE_STATION_STATUS;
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

	@NonNull
	public static UriMatcher getNewUriMatcher(@NonNull String authority) {
		final UriMatcher URI_MATCHER = AgencyProvider.getNewUriMatcher(authority);
		StatusProvider.append(URI_MATCHER, authority);
		POIProvider.append(URI_MATCHER, authority);
		return URI_MATCHER;
	}

	@NonNull
	private static UriMatcher getNewImportedUriMatcher(@NonNull String authority, @NonNull ProviderConfig config) {
		final UriMatcher uriMatcher = new UriMatcher(UriMatcher.NO_MATCH);
		if (config.getCapabilities().contains(ProviderConfig.CAPABILITY_POI)) {
			POIProvider.append(uriMatcher, authority);
		}
		if (config.getCapabilities().contains(ProviderConfig.CAPABILITY_STATUS)) {
			StatusProvider.append(uriMatcher, authority);
		}
		return uriMatcher;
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
		} else if (!SqlUtils.isDbExist(requireContextCompat(), getDbName())) {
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
		return POI.ITEM_STATUS_TYPE_AVAILABILITY_PERCENT;
	}

	@Override
	public int getAgencyVersion() {
		return getCurrentDbVersion(requireContextCompat());
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@StringRes
	@Override
	public int getAgencyLabelResId() {
		return R.string.bike_station_label;
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	@Override
	public String getAgencyColorString(@NonNull Context context) {
		return context.getString(R.string.bike_station_color);
	}

	@Nullable
	@Override
	public String getAgencyTimeZoneId(@NonNull Context context) {
		return context.getString(R.string.bike_station_timezone);
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@StringRes
	@Override
	public int getAgencyShortNameResId() {
		return R.string.bike_station_short_name;
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	@Override
	public Area getAgencyArea(@NonNull Context context) {
		final String minLatS = context.getString(R.string.bike_station_area_min_lat);
		final double minLat = TextUtils.isEmpty(minLatS) ? LocationUtils.MIN_LAT : Double.parseDouble(minLatS);
		final String maxLatS = context.getString(R.string.bike_station_area_max_lat);
		final double maxLat = TextUtils.isEmpty(maxLatS) ? LocationUtils.MAX_LAT : Double.parseDouble(maxLatS);
		final String minLngS = context.getString(R.string.bike_station_area_min_lng);
		final double minLng = TextUtils.isEmpty(minLngS) ? LocationUtils.MIN_LNG : Double.parseDouble(minLngS);
		final String maxLngS = context.getString(R.string.bike_station_area_max_lng);
		final double maxLng = TextUtils.isEmpty(maxLngS) ? LocationUtils.MAX_LNG : Double.parseDouble(maxLngS);
		return new Area(minLat, maxLat, minLng, maxLng);
	}

	@Override
	public int getAgencyMaxValidSec(@NonNull Context context) {
		return 0; // unlimited
	}

	@Override
	public int getAvailableVersionCode(@NonNull Context context, @Nullable String filterS) {
		return AppUpdateUtils.getAvailableVersionCode(context, filterS);
	}

	@NonNull
	@Override
	public String getContactUsWeb(@NonNull Context context) {
		return context.getResources().getString(R.string.bike_station_contact_us);
	}

	@NonNull
	@Override
	public String getContactUsWebFr(@NonNull Context context) {
		return context.getResources().getString(R.string.bike_station_contact_us_fr);
	}

	@NonNull
	@Override
	public String getFaresWeb(@NonNull Context context) {
		return context.getResources().getString(R.string.bike_station_fares);
	}

	@NonNull
	@Override
	public String getFaresWebFr(@NonNull Context context) {
		return context.getResources().getString(R.string.bike_station_fares_fr);
	}

	@DataSourceTypeId.DataSourceType
	@Override
	public int getExtendedTypeId(@NonNull Context context) {
		return DataSourceTypeId.INVALID; // not supported (yes?)
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	public String getDbName() {
		final ProviderConfig imported = this.importedProviderConfig;
		return BikeStationDbHelper.getDbName(imported == null ? null : imported.getAuthorityStoragePrefix());
	}

	@NonNull
	@Override
	public UriMatcher getURI_MATCHER() {
		return getURIMATCHER(requireContextCompat());
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	private int getCurrentDbVersion(@NonNull Context context) {
		return BikeStationDbHelper.getBikeStationDbVersion(context);
	}

	private volatile BikeStationStorage storage = null;

	@NonNull
	public BikeStationStorage getStorage(@NonNull Context context) {
		BikeStationStorage storage = this.storage;
		if (storage == null) {
			synchronized (this) {
				storage = this.storage;
				if (storage == null) {
					final ProviderConfig imported = this.importedProviderConfig;
					storage = createStorage(context.getApplicationContext(),
							imported == null ? null : imported.getAuthorityStoragePrefix());
					this.storage = storage;
				}
			}
		}
		return storage;
	}

	@NonNull
	protected BikeStationStorage createStorage(@NonNull Context context, @Nullable String prefix) {
		return new BikeStationStorage(context, prefix);
	}

	/**
	 * Override if multiple {@link BikeStationProvider} implementations in same app.
	 */
	@NonNull
	public BikeStationDbHelper getNewDbHelper(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		return new BikeStationDbHelper(context.getApplicationContext(), getStorage(context),
				imported == null ? null : imported.getAuthorityStoragePrefix());
	}

	@Nullable
	private ArrayMap<String, String> poiProjectionMap;

	@NonNull
	@Override
	public ArrayMap<String, String> getPoiProjectionMap() {
		if (poiProjectionMap == null) {
			poiProjectionMap = POIProvider.getNewPoiProjectionMap(
					getAUTHORITY(requireContextCompat()),
					getConfig().getAgencyTypeId()
			);
		}
		return poiProjectionMap;
	}

	@NonNull
	@Override
	public String[] getPoiProjection() {
		return POIProviderContract.getPROJECTION_POI();
	}

	@NonNull
	@Override
	public String getPOITable() {
		return BikeStationDbHelper.T_BIKE_STATION;
	}

	@NonNull
	@Override
	public String getSearchSuggestTable() {
		return getPOITable();
	}

	@NonNull
	@Override
	public ArrayMap<String, String> getSearchSuggestProjectionMap() {
		return POIProvider.POI_SEARCH_SUGGEST_PROJECTION_MAP;
	}

	private static final Pattern CLEAN_SLASHES = Pattern.compile("(\\w)\\s*/\\s*(\\w)");
	private static final String CLEAN_SLASHES_REPLACEMENT = "$1 / $2";

	private static final Pattern CLEAN_DOUBLE_SPACES = Pattern.compile("\\s+");
	private static final String CLEAN_DOUBLE_SPACES_REPLACEMENT = " ";

	private static final Pattern CLEAN_PARENTHESES_1 = Pattern.compile("\\(\\s*(\\w)");
	private static final String CLEAN_PARENTHESES_1_REPLACEMENT = "($1";
	private static final Pattern CLEAN_PARENTHESES_2 = Pattern.compile("(\\w)\\s*\\)");
	private static final String CLEAN_PARENTHESES_2_REPLACEMENT = "$1)";

	@NonNull
	public static String cleanBikeStationName(@Nullable String name) {
		if (name == null || name.isEmpty()) {
			return StringUtils.EMPTY;
		}
		name = CLEAN_SLASHES.matcher(name).replaceAll(CLEAN_SLASHES_REPLACEMENT);
		name = CLEAN_PARENTHESES_1.matcher(name).replaceAll(CLEAN_PARENTHESES_1_REPLACEMENT);
		name = CLEAN_PARENTHESES_2.matcher(name).replaceAll(CLEAN_PARENTHESES_2_REPLACEMENT);
		name = CLEAN_DOUBLE_SPACES.matcher(name).replaceAll(CLEAN_DOUBLE_SPACES_REPLACEMENT);
		name = WordUtils.capitalize(name.toLowerCase(Locale.ENGLISH), ' ', '-', '/', '\'', '(');
		return name.trim();
	}

	@NonNull
	@Override
	public String toString() {
		return getClass().getSimpleName() + '[' +//
				"authority:" + (getContext() == null ? null : getAUTHORITY(getContext())) + // logging
				']';
	}
}
