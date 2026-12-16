package org.mtransit.android.commons.provider;

import static org.mtransit.android.commons.provider.regina.ReginaTransitConfig.validateProviderConfig;

import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mtransit.android.commons.FileUtils;
import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.NetworkUtils;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.ThreadSafeDateFormatter;
import org.mtransit.android.commons.TimeUtils;
import org.mtransit.android.commons.UriUtils;
import org.mtransit.android.commons.data.POI;
import org.mtransit.android.commons.data.POIStatus;
import org.mtransit.android.commons.data.RouteDirectionStop;
import org.mtransit.android.commons.data.Schedule;
import org.mtransit.android.commons.data.ScheduleStatusFilter;
import org.mtransit.android.commons.provider.common.ConfigurableProvider;
import org.mtransit.android.commons.provider.common.ContentProviderConstants;
import org.mtransit.android.commons.provider.common.MTContentProvider;
import org.mtransit.android.commons.provider.common.ProviderConfig;
import org.mtransit.android.commons.provider.common.ProviderConfigContract;
import org.mtransit.android.commons.provider.regina.ReginaTransitConfig;
import org.mtransit.android.commons.provider.regina.ReginaTransitDbHelper;
import org.mtransit.android.commons.provider.status.StatusProvider;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.commons.CleanUtils;
import org.mtransit.commons.FeatureFlags;
import org.mtransit.commons.SourceUtils;

import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

// DO NOT MOVE: referenced in modules AndroidManifest.xml
@SuppressLint("Registered")
public class ReginaTransitProvider extends MTContentProvider implements ConfigurableProvider, StatusProviderContract {

	protected static final String LOG_TAG = ReginaTransitProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	@NonNull
	@Override
	public String getType() {
		return ProviderConfig.TYPE_REGINA_TRANSIT;
	}

	@NonNull
	public static UriMatcher getNewUriMatcher(@NonNull String authority) {
		UriMatcher URI_MATCHER = new UriMatcher(UriMatcher.NO_MATCH);
		StatusProvider.append(URI_MATCHER, authority);
		return URI_MATCHER;
	}

	@NonNull
	private static UriMatcher getNewImportedUriMatcher(@NonNull String authority, @NonNull ProviderConfig config) {
		final UriMatcher URI_MATCHER = new UriMatcher(UriMatcher.NO_MATCH);
		if (config.getCapabilities().contains(ProviderConfig.CAPABILITY_STATUS)) {
			StatusProvider.append(URI_MATCHER, authority);
		}
		return URI_MATCHER;
	}

	@Nullable
	private volatile ProviderConfig importedProviderConfig = null;

	@Nullable
	private volatile ReginaTransitConfig config = null;

	@Override
	public void configureProviderConfig(@NonNull ProviderConfig config) {
		validateProviderConfig(this.importedProviderConfig, config);
		this.config = ReginaTransitConfig.fromProviderConfig(config);
		this.importedProviderConfig = config;
	}

	@NonNull
	public ReginaTransitConfig getConfig() {
		ReginaTransitConfig config = this.config;
		if (config == null) {
			config = ReginaTransitConfig.fromResources(requireContextCompat());
			this.config = config;
		}
		return config;
	}

	@Nullable
	public ReginaTransitConfig getImportedConfig() {
		return this.importedProviderConfig == null ? null : this.config;
	}

	@NonNull
	@Override
	public ProviderConfig getProviderConfig() {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported;
		}
		final Context context = requireContextCompat();
		return ReginaTransitConfig.toProviderConfig(
				getConfig(),
				getAUTHORITY(context),
				context.getString(R.string.regina_transit_status_for_poi_authority)
		);
	}

	@Override
	public synchronized void closeConfiguredRuntime() {
		final ReginaTransitDbHelper dbHelper = this.dbHelper;
		if (dbHelper != null) {
			dbHelper.close();
		}
		this.dbHelper = null;
	}

	@Nullable
	private UriMatcher uriMatcher = null;

	/**
	 * Override if multiple {@link ReginaTransitProvider} implementations in same app.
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
	 * Override if multiple {@link ReginaTransitProvider} implementations in same app.
	 */
	@NonNull
	private String getAUTHORITY(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported.getAuthority();
		}
		if (authority == null) {
			authority = context.getResources().getString(R.string.regina_transit_authority);
		}
		return authority;
	}

	@Nullable
	private Uri authorityUri = null;

	/**
	 * Override if multiple {@link ReginaTransitProvider} implementations in same app.
	 */
	@NonNull
	private Uri getAUTHORITY_URI(@NonNull Context context) {
		if (authorityUri == null) {
			authorityUri = UriUtils.newContentUri(getAUTHORITY(context));
		}
		return authorityUri;
	}

	@Override
	public void cacheStatus(@NonNull POIStatus newStatusToCache) {
		StatusProvider.cacheStatusS(this, newStatusToCache);
	}

	@Nullable
	@Override
	public POIStatus getCachedStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		if (!(statusFilter instanceof ScheduleStatusFilter)) {
			MTLog.w(this, "getNewStatus() > Can't find new schedule without schedule filter!");
			return null;
		}
		ScheduleStatusFilter scheduleStatusFilter = (ScheduleStatusFilter) statusFilter;
		RouteDirectionStop rds = scheduleStatusFilter.getRouteDirectionStop();
		POIStatus status = StatusProvider.getCachedStatusS(this, rds.getUUID());
		if (status != null) {
			status.setTargetUUID(rds.getUUID()); // target RDS UUID instead of custom provider tags
			if (status instanceof Schedule) {
				((Schedule) status).setNoPickup(rds.isNoPickup());
			}
		}
		return status;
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
	public String getStatusDbTableName() {
		return ReginaTransitDbHelper.T_TRANSIT_LIVE_STATUS;
	}

	@Override
	public int getStatusType() {
		return POI.ITEM_STATUS_TYPE_SCHEDULE;
	}

	@Nullable
	@Override
	public POIStatus getNewStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		if (!(statusFilter instanceof ScheduleStatusFilter)) {
			MTLog.w(this, "getNewStatus() > Can't find new schedule without schedule filter!");
			return null;
		}
		ScheduleStatusFilter scheduleStatusFilter = (ScheduleStatusFilter) statusFilter;
		RouteDirectionStop rds = scheduleStatusFilter.getRouteDirectionStop();
		loadRealTimeStatusFromWWW(rds);
		return getCachedStatus(statusFilter);
	}

	private static final TimeZone UTC_TZ = TimeZone.getTimeZone("UTC");

	protected static final ThreadSafeDateFormatter DATE_FORMATTER_UTC;

	static {
		final ThreadSafeDateFormatter dateFormatter = new ThreadSafeDateFormatter("hh:mm a", Locale.ENGLISH);
		dateFormatter.setTimeZone(UTC_TZ);
		DATE_FORMATTER_UTC = dateFormatter;
	}

	@NonNull
	private String getRealTimeStatusUrlString(@NonNull RouteDirectionStop rds) {
		return String.format(
				getConfig().getStatusUrl(),
				rds.getStop().getCode(),
				rds.getRoute().getShortName()
		);
	}

	private static final long PROVIDER_PRECISION_IN_MS = TimeUnit.SECONDS.toMillis(10L);

	private static final long ONE_HOUR = TimeUnit.HOURS.toMillis(1L);

	private void loadRealTimeStatusFromWWW(@NonNull RouteDirectionStop rds) {
		try {
			final String urlString = getRealTimeStatusUrlString(rds);
			MTLog.i(this, "Loading from '%s'...", urlString);
			final String sourceLabel = SourceUtils.getSourceLabel(getConfig().getStatusUrl());
			final URL url = new URL(urlString);
			final URLConnection urlc = url.openConnection();
			NetworkUtils.setupUrlConnection(urlc);
			final HttpURLConnection httpUrlConnection = (HttpURLConnection) urlc;
			switch (httpUrlConnection.getResponseCode()) {
			case HttpURLConnection.HTTP_OK:
				final long newLastUpdateInMs = TimeUtils.currentTimeMillis();
				final String jsonString = FileUtils.getString(urlc.getInputStream());
				final String timeZoneId = getConfig().getTimeZoneId();
				final TimeZone timeZone = TimeZone.getTimeZone(timeZoneId);
				MTLog.d(this, "loadRealTimeStatusFromWWW() > jsonString: %s.", jsonString);
				final Collection<POIStatus> statuses = ReginaTransitProviderExtKt.toStatusesOrNull(
						jsonString,
						timeZoneId,
						newLastUpdateInMs - ONE_HOUR,
						rds.getStop().getCode(),
						() -> {
							final Calendar beginningOfTodayCal = Calendar.getInstance(timeZone);
							beginningOfTodayCal.set(Calendar.HOUR_OF_DAY, 0);
							beginningOfTodayCal.set(Calendar.MINUTE, 0);
							beginningOfTodayCal.set(Calendar.SECOND, 0);
							beginningOfTodayCal.set(Calendar.MILLISECOND, 0);
							return beginningOfTodayCal.getTimeInMillis();
						},
						() -> new Schedule(
								null,
								rds.getUUID(),
								newLastUpdateInMs,
								getStatusMaxValidityInMs(),
								newLastUpdateInMs,
								PROVIDER_PRECISION_IN_MS,
								false,
								timeZoneId,
								sourceLabel,
								false
						),
						this::cleanTripHeadsign
				);
				StatusProvider.deleteCachedStatus(this, Collections.singleton(rds.getUUID()));
				if (statuses != null) {
					for (POIStatus status : statuses) {
						StatusProvider.cacheStatusS(this, status);
					}
				}
				return;
			default:
				MTLog.w(this, "ERROR: HTTP URL-Connection Response Code %s (Message: %s)", httpUrlConnection.getResponseCode(),
						httpUrlConnection.getResponseMessage());
			}
		} catch (UnknownHostException uhe) {
			if (MTLog.isLoggable(android.util.Log.DEBUG)) {
				MTLog.w(this, uhe, "No Internet Connection!");
			} else {
				MTLog.w(this, "No Internet Connection!");
			}
		} catch (SocketException se) {
			MTLog.w(LOG_TAG, se, "No Internet Connection!");
		} catch (Exception e) { // Unknown error
			MTLog.e(LOG_TAG, e, "INTERNAL ERROR: Unknown Exception");
		}
	}

	private static final Pattern ALBERT_NORTH = Pattern.compile("((^|\\W)(albert north)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String ALBERT_NORTH_REPLACEMENT = "$2North$4";

	private static final Pattern ALBERT_SOUTH = Pattern.compile("((^|\\W)(albert south)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String ALBERT_SOUTH_REPLACEMENT = "$2South$4";

	private static final String DOWNTOWN = "Downtown";

	private static final Pattern DOWN = Pattern.compile("((^|\\W)(down)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String DOWN_REPLACEMENT = "$2" + DOWNTOWN + "$4";

	private static final Pattern INDUST = Pattern.compile("((^|\\W)(indust)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String INDUST_REPLACEMENT = "$2" + "industrial" + "$4";

	private static final Pattern LAND = Pattern.compile("((^|\\W)(land)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String LAND_REPLACEMENT = "$2Landing$4";

	private static final Pattern MED = Pattern.compile("((^|\\W)(med)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String MED_REPLACEMENT = "$2Meadows$4";

	private static final Pattern NOR_HEIGHTS = Pattern.compile("((^|\\W)(nor\\.heights)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String NOR_HEIGHTS_REPLACEMENT = "$2Normandy Heights$4";

	private static final Pattern NOR = Pattern.compile("((^|\\W)(nor)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String NOR_REPLACEMENT = "$2Normandy$4";

	private static final Pattern VIC_DOWNTOWN = Pattern.compile("((^|\\W)(vic downtown)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String VIC_DOWNTOWN_REPLACEMENT = "$2" + DOWNTOWN + "$4";

	private static final Pattern VIC_EAST = Pattern.compile("((^|\\W)(vic east)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String VIC_EAST_REPLACEMENT = "$2East$4";

	private static final Pattern WHIT = Pattern.compile("((^|\\W)(whit)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String WHIT_REPLACEMENT = "$2Whitmore$4";

	private static final Pattern WOOD = Pattern.compile("((^|\\W)(wood)(\\W|$))", Pattern.CASE_INSENSITIVE);
	private static final String WOOD_REPLACEMENT = "$2woodland$4";

	@NonNull
	private String cleanTripHeadsign(@NonNull String tripHeadsign) {
		try {
			tripHeadsign = tripHeadsign.toLowerCase(Locale.ENGLISH);
			tripHeadsign = ALBERT_NORTH.matcher(tripHeadsign).replaceAll(ALBERT_NORTH_REPLACEMENT);
			tripHeadsign = ALBERT_SOUTH.matcher(tripHeadsign).replaceAll(ALBERT_SOUTH_REPLACEMENT);
			tripHeadsign = DOWN.matcher(tripHeadsign).replaceAll(DOWN_REPLACEMENT);
			tripHeadsign = INDUST.matcher(tripHeadsign).replaceAll(INDUST_REPLACEMENT);
			tripHeadsign = LAND.matcher(tripHeadsign).replaceAll(LAND_REPLACEMENT);
			tripHeadsign = MED.matcher(tripHeadsign).replaceAll(MED_REPLACEMENT);
			tripHeadsign = NOR_HEIGHTS.matcher(tripHeadsign).replaceAll(NOR_HEIGHTS_REPLACEMENT);
			tripHeadsign = NOR.matcher(tripHeadsign).replaceAll(NOR_REPLACEMENT);
			tripHeadsign = VIC_DOWNTOWN.matcher(tripHeadsign).replaceAll(VIC_DOWNTOWN_REPLACEMENT);
			tripHeadsign = VIC_EAST.matcher(tripHeadsign).replaceAll(VIC_EAST_REPLACEMENT);
			tripHeadsign = WHIT.matcher(tripHeadsign).replaceAll(WHIT_REPLACEMENT);
			tripHeadsign = WOOD.matcher(tripHeadsign).replaceAll(WOOD_REPLACEMENT);
			tripHeadsign = CleanUtils.cleanStreetTypes(tripHeadsign);
			return CleanUtils.cleanLabel(Locale.ENGLISH, tripHeadsign);
		} catch (Exception e) {
			MTLog.w(this, e, "Error while cleaning trip head sign '%s'!", tripHeadsign);
			return tripHeadsign;
		}
	}

	@MainThread
	@Override
	public boolean onCreateMT() {
		return true;
	}

	@Nullable
	private ReginaTransitDbHelper dbHelper;

	private int currentDbVersion = -1;

	@NonNull
	private ReginaTransitDbHelper getDBHelper(@NonNull Context context) {
		if (dbHelper == null) { // initialize
			dbHelper = getNewDbHelper(context);
			currentDbVersion = getCurrentDbVersion();
		} else { // reset
			try {
				if (currentDbVersion != getCurrentDbVersion()) {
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

	/**
	 * Override if multiple {@link ReginaTransitProvider} implementations in same app.
	 */
	public int getCurrentDbVersion() {
		return ReginaTransitDbHelper.getReginaDbVersion(requireContextCompat());
	}

	/**
	 * Override if multiple {@link ReginaTransitProvider} implementations in same app.
	 */
	@NonNull
	public ReginaTransitDbHelper getNewDbHelper(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		return new ReginaTransitDbHelper(context.getApplicationContext(),
				imported == null ? null : imported.getAuthorityStoragePrefix());
	}

	@NonNull
	@Override
	public UriMatcher getURI_MATCHER() {
		return getURIMATCHER(requireContextCompat());
	}

	@NonNull
	@Override
	public Uri getAuthorityUri() {
		return getAUTHORITY_URI(requireContextCompat());
	}

	@NonNull
	private SQLiteOpenHelper getDBHelper() {
		return getDBHelper(requireContextCompat());
	}

	@NonNull
	@Override
	public SQLiteDatabase getReadDB() {
		return getDBHelper().getReadableDatabase();
	}

	@NonNull
	@Override
	public SQLiteDatabase getWriteDB() {
		return getDBHelper().getWritableDatabase();
	}

	@Nullable
	@Override
	public Cursor queryMT(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String sortOrder) {
		if (getURI_MATCHER().match(uri) == ContentProviderConstants.CONFIG) {
			return getProviderConfig().toCursor();
		}
		Cursor cursor = StatusProvider.queryS(this, uri, selection);
		if (cursor != null) {
			return cursor;
		}
		throw new IllegalArgumentException(String.format("Unknown URI (query): '%s'", uri));
	}

	@Nullable
	@Override
	public String getTypeMT(@NonNull Uri uri) {
		if (getURI_MATCHER().match(uri) == ContentProviderConstants.CONFIG) {
			return ProviderConfigContract.MIME_TYPE;
		}
		String type = StatusProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		throw new IllegalArgumentException(String.format("Unknown URI (type): '%s'", uri));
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

}
