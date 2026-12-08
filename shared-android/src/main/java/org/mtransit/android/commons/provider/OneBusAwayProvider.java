package org.mtransit.android.commons.provider;

import static org.mtransit.android.commons.provider.onebusaway.OneBusAwayConfig.validateProviderConfig;

import android.annotation.SuppressLint;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mtransit.android.commons.FileUtils;
import org.mtransit.android.commons.KeysIds;
import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.NetworkUtils;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.SecureStringUtils;
import org.mtransit.android.commons.StringUtils;
import org.mtransit.android.commons.TimeUtils;
import org.mtransit.android.commons.UriUtils;
import org.mtransit.android.commons.data.Direction;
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
import org.mtransit.android.commons.provider.onebusaway.OneBusAwayConfig;
import org.mtransit.android.commons.provider.onebusaway.OneBusAwayDbHelper;
import org.mtransit.android.commons.provider.status.StatusProvider;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.commons.CleanUtils;
import org.mtransit.commons.FeatureFlags;
import org.mtransit.commons.SourceUtils;
import org.mtransit.commons.provider.OneBusAwayProviderCommons;

import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

// DO NOT MOVE: referenced in modules AndroidManifest.xml
@SuppressLint("Registered")
public class OneBusAwayProvider extends MTContentProvider implements ConfigurableProvider, StatusProviderContract {

	protected static final String LOG_TAG = OneBusAwayProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	@NonNull
	@Override
	public String getType() {
		return ProviderConfig.TYPE_ONE_BUS_AWAY;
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

	@NonNull
	private String getApiKey(@NonNull Context context, @Nullable String providedEncodedKey) {
		final String providedKey = SecureStringUtils.dec(providedEncodedKey);
		if (providedKey != null) {
			return providedKey;
		}
		final ProviderConfig imported = this.importedProviderConfig;
		return imported == null ? getAPI_KEY(context) : OneBusAwayConfig.getApiKey(imported);
	}

	@Nullable
	private volatile ProviderConfig importedProviderConfig = null;

	@Nullable
	private volatile OneBusAwayConfig config = null;

	@Override
	public void configureProviderConfig(@NonNull ProviderConfig config) {
		validateProviderConfig(this.importedProviderConfig, config);
		this.config = OneBusAwayConfig.fromProviderConfig(config);
		this.importedProviderConfig = config;
	}

	@NonNull
	public OneBusAwayConfig getConfig() {
		OneBusAwayConfig config = this.config;
		if (config == null) {
			config = OneBusAwayConfig.fromResources(requireContextCompat());
			this.config = config;
		}
		return config;
	}

	@Nullable
	public OneBusAwayConfig getImportedConfig() {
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
		return OneBusAwayConfig.toProviderConfig(
				getConfig(),
				getAUTHORITY(context),
				context.getString(R.string.one_bus_away_for_poi_authority),
				getAPI_KEY(context)
		);
	}

	@Override
	public synchronized void closeConfiguredRuntime() {
		final OneBusAwayDbHelper dbHelper = this.dbHelper;
		if (dbHelper != null) {
			dbHelper.close();
		}
		this.dbHelper = null;
	}

	@Nullable
	private UriMatcher uriMatcher = null;

	/**
	 * Override if multiple {@link OneBusAwayProvider} implementations in same app.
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
	 * Override if multiple {@link OneBusAwayProvider} implementations in same app.
	 */
	@NonNull
	private String getAUTHORITY(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported.getAuthority();
		}
		if (authority == null) {
			authority = context.getResources().getString(R.string.one_bus_away_authority);
		}
		return authority;
	}

	@Nullable
	private Uri authorityUri = null;

	/**
	 * Override if multiple {@link OneBusAwayProvider} implementations in same app.
	 */
	@NonNull
	private Uri getAUTHORITY_URI(@NonNull Context context) {
		if (authorityUri == null) {
			authorityUri = UriUtils.newContentUri(getAUTHORITY(context));
		}
		return authorityUri;
	}

	@Nullable
	private static String apiKey = null;

	/**
	 * Override if multiple {@link OneBusAwayProvider} implementations in same app.
	 */
	@NonNull
	private static String getAPI_KEY(@NonNull Context context) {
		if (apiKey == null) {
			apiKey = context.getResources().getString(R.string.one_bus_away_api_key);
		}
		return apiKey;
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
		String targetUUID = getAgencyRouteStopTagTargetUUID(rds);
		POIStatus cachedStatus = StatusProvider.getCachedStatusS(this, targetUUID);
		if (cachedStatus != null) {
			cachedStatus.setTargetUUID(rds.getUUID()); // target RDS UUID instead of custom OneBusAway Route & Stop tags
			if (rds.isNoPickup()) {
				if (cachedStatus instanceof Schedule) {
					Schedule schedule = (Schedule) cachedStatus;
					schedule.setNoPickup(true); // API doesn't know about "descent only"
				}
			}
		}
		return cachedStatus;
	}

	@NonNull
	private String getAgencyRouteStopTagTargetUUID(@NonNull RouteDirectionStop rds) {
		return rds.getUUID();
	}

	@NonNull
	private String getStopTag(@NonNull RouteDirectionStop rds) {
		if (getConfig().getAgencyStopTagIsStopCode()) {
			return rds.getStop().getCode();
		}
		return String.valueOf(rds.getStop().getId());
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
		return OneBusAwayDbHelper.T_ONE_BUS_AWAY_STATUS;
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
		final Context context = requireContextCompat();
		final String apiKey = getApiKey(context, statusFilter.getProvidedEncryptKey(KeysIds.ONE_BUS_AWAY_API_KEY));
		loadPredictionsFromWWW(context, rds, apiKey);
		return getCachedStatus(statusFilter);
	}

	// http://developer.onebusaway.org/modules/onebusaway-application-modules/1.1.14/api/where/methods/arrivals-and-departures-for-stop.html
	// http://developer.onebusaway.org/modules/onebusaway-application-modules/1.1.14/api/where/elements/arrival-and-departure.html
	@NonNull
	private String getStopPredictionsUrlString(@NonNull String apiKey, @NonNull RouteDirectionStop rds) {
		return String.format(getConfig().getPredictionUrl(), getStopTag(rds), apiKey);
	}

	private void loadPredictionsFromWWW(@NonNull Context context, @NonNull RouteDirectionStop rds, @NonNull String apiKey) {
		try {
			final String urlString = getStopPredictionsUrlString(apiKey, rds);
			MTLog.i(this, "Loading from '%s'...", getStopPredictionsUrlString("API_KEY", rds));
			final OneBusAwayConfig config = getConfig();
			final String sourceLabel = SourceUtils.getSourceLabel(config.getPredictionUrl());
			final URL url = new URL(urlString);
			final URLConnection urlc = url.openConnection();
			NetworkUtils.setupUrlConnection(urlc);
			final HttpURLConnection httpUrlConnection = (HttpURLConnection) urlc;
			switch (httpUrlConnection.getResponseCode()) {
			case HttpURLConnection.HTTP_OK:
				final long newLastUpdateInMs = TimeUtils.currentTimeMillis();
				final String jsonString = FileUtils.getString(urlc.getInputStream());
				MTLog.d(this, "loadPredictionsFromWWW() > jsonString: %s.", jsonString);
				final Collection<POIStatus> statuses = OneBusAwayProviderExtKt.toStatusesOrNull(
						jsonString,
						config.getTimeZoneId(),
						() -> new Schedule(
								null,
								getAgencyRouteStopTagTargetUUID(rds),
								newLastUpdateInMs,
								getStatusMaxValidityInMs(),
								newLastUpdateInMs,
								PROVIDER_PRECISION_IN_MS,
								false,
								config.getTimeZoneId(),
								sourceLabel,
								false
						),
						(tripHeadsign, forRds) -> forRds ? cleanDirectionHeadsign(context, tripHeadsign, rds) : cleanDirectionHeadsign(tripHeadsign),
						(jRouteId, jRouteShortName) -> isSameRoute(rds, jRouteId, jRouteShortName),
						(jTripHeadsign) -> isSameDirection(rds, jTripHeadsign)
				);
				StatusProvider.deleteCachedStatus(this, Collections.singleton(getAgencyRouteStopTagTargetUUID(rds)));
				MTLog.i(this, "Found %d schedule statuses.", (statuses == null ? 0 : statuses.size()));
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

	protected static final long PROVIDER_PRECISION_IN_MS = TimeUnit.SECONDS.toMillis(10L);

	private String cleanDirectionHeadsign(@NonNull String tripHeadsign) {
		try {
			final List<Pattern> patterns = getConfig().getScheduleHeadSignCleanPatterns();
			final List<String> replacements = getConfig().getScheduleHeadSignCleanReplacement();
			for (int c = 0; c < patterns.size(); c++) {
				try {
					final Pattern pattern = patterns.get(c);
					final String replacement = replacements.get(c);
					if (pattern == null || replacement == null) {
						continue; // skip invalid pattern & replacement
					}
					tripHeadsign = pattern.matcher(tripHeadsign).replaceAll(replacement);
				} catch (Exception e) {
					MTLog.w(this, e, "Error while cleaning trip head sign %s for %s cleaning configuration!", tripHeadsign, c);
				}
			}
			tripHeadsign = OneBusAwayProviderCommons.cleanTripHeadsign(tripHeadsign); // TODO keep via if same to?
			return tripHeadsign;
		} catch (Exception e) {
			MTLog.w(this, e, "Error while cleaning trip head sign '%s'!", tripHeadsign);
			return tripHeadsign;
		}
	}

	@NonNull
	protected String cleanDirectionHeadsign(@NonNull Context context, @NonNull String tripHeadsign, @NonNull RouteDirectionStop rds) {
		try {
			final String rdsDirectionHeading = rds.getDirection().getHeading(context);
			final String routeLongName = rds.getRoute().getLongName();
			tripHeadsign = CleanUtils.removeStrings(tripHeadsign, rdsDirectionHeading, routeLongName);
			//noinspection deprecation
			tripHeadsign = CleanUtils.cleanLabel(tripHeadsign);
			return tripHeadsign;
		} catch (Exception e) {
			MTLog.w(this, e, "Error while cleaning trip head sign '%s'!", tripHeadsign);
			return tripHeadsign;
		}
	}

	protected boolean isSameRoute(@NonNull RouteDirectionStop rds, @NonNull String jRouteId, @NonNull String jRouteShortName) { // YRT Viva ONLY
		boolean same = false;
		if (!TextUtils.isEmpty(jRouteShortName)
				&& jRouteShortName.equals(rds.getRoute().getShortName())) {
			same = true; // same route short name
		} else if (!StringUtils.hasDigits(jRouteShortName) // route short name != digits
				&& !TextUtils.isEmpty(jRouteId) //
				&& jRouteId.endsWith(String.valueOf(rds.getRoute().getId()))) {
			same = true; // JSON route ID ends with GTFS route ID (ex: YRT_603 & 603)
		}
		return same;
	}

	private boolean isSameDirection(@NonNull RouteDirectionStop rds, @NonNull String jTripHeadsign) {
		switch (rds.getDirection().getHeadsignType()) {
		case Direction.HEADSIGN_TYPE_STRING:
			final String gtfsDirectionHeadSign = rds.getDirection().getHeadsignValue();
			final List<Pattern> obaRegexList = getConfig().getTripHeadSignMatchOBAPatterns();
			final List<Pattern> gtfsRegexList = getConfig().getTripHeadSignMatchGTFSPatterns();
			if (obaRegexList.isEmpty() && gtfsRegexList.isEmpty()) {
				return true; // no check = all trips match
			}
			boolean matchAtLeastOneObaRegex = false;
			for (int c = 0; c < obaRegexList.size(); c++) {
				final Pattern obaRegex = obaRegexList.get(c);
				final Pattern gtfsRegex = c >= gtfsRegexList.size() ? null : gtfsRegexList.get(c);
				if (obaRegex == null || gtfsRegex == null) {
					continue; // skip invalid regex
				}
				try {
					if (obaRegex.matcher(jTripHeadsign).find()) {
						matchAtLeastOneObaRegex = true;
						return gtfsRegex.matcher(gtfsDirectionHeadSign).find();
					}
				} catch (Exception e) {
					MTLog.w(this, e, "Error while matching pattern '%s' for %s cleaning configuration!", obaRegex, gtfsRegex, c);
				}
			}
			if (!matchAtLeastOneObaRegex) {
				MTLog.d(this, "No checks for trip head-sign '%s'.", gtfsDirectionHeadSign);
				return true; // no check for this kind of trip head-sign
			}
		case Direction.HEADSIGN_TYPE_NO_PICKUP:
		case Direction.HEADSIGN_TYPE_DIRECTION:
		case Direction.HEADSIGN_TYPE_INBOUND:
		case Direction.HEADSIGN_TYPE_NONE:
		case Direction.HEADSIGN_TYPE_STOP_ID:
			break;
		}
		MTLog.w(this, "Unexpected trip '%s' to match with '%s'!", jTripHeadsign, rds);
		return true; // unknown?
	}

	@MainThread
	@Override
	public boolean onCreateMT() {
		return true;
	}

	@Nullable
	private OneBusAwayDbHelper dbHelper;

	private int currentDbVersion = -1;

	@NonNull
	private OneBusAwayDbHelper getDBHelper(@NonNull Context context) {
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

	/**
	 * Override if multiple {@link OneBusAwayProvider} implementations in same app.
	 */
	public int getCurrentDbVersion() {
		return OneBusAwayDbHelper.getOneBusAwayDbVersion(requireContextCompat());
	}

	/**
	 * Override if multiple {@link OneBusAwayProvider} implementations in same app.
	 */
	@NonNull
	public OneBusAwayDbHelper getNewDbHelper(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		return new OneBusAwayDbHelper(context.getApplicationContext(),
				imported == null ? null : imported.getAuthorityStoragePrefix());
	}

}
