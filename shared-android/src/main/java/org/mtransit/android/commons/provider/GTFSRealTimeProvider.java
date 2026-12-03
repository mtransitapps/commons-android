package org.mtransit.android.commons.provider;

import static org.mtransit.android.commons.provider.gtfs.GTFSRealTimeProviderExtKt.makeRequest;
import static org.mtransit.android.commons.provider.serviceupdate.GTFSRealTimeServiceAlertsProvider.getSERVICE_ALERTS_MAX_AGE_MS;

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
import androidx.collection.ArrayMap;

import com.google.android.gms.common.util.Hex;
import com.google.transit.realtime.GtfsRealtime;

import org.mtransit.android.commons.Constants;
import org.mtransit.android.commons.HtmlUtils;
import org.mtransit.android.commons.KeysIds;
import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.NetworkUtils;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.SecureStringUtils;
import org.mtransit.android.commons.SecurityUtils;
import org.mtransit.android.commons.SqlUtils;
import org.mtransit.android.commons.StringUtils;
import org.mtransit.android.commons.ThreadSafeDateFormatter;
import org.mtransit.android.commons.TimeUtils;
import org.mtransit.android.commons.UriUtils;
import org.mtransit.android.commons.data.Direction;
import org.mtransit.android.commons.data.POI;
import org.mtransit.android.commons.data.POIStatus;
import org.mtransit.android.commons.data.Route;
import org.mtransit.android.commons.data.ServiceUpdate;
import org.mtransit.android.commons.data.ServiceUpdates;
import org.mtransit.android.commons.data.Stop;
import org.mtransit.android.commons.provider.agency.AgencyUtils;
import org.mtransit.android.commons.provider.common.ConfigurableProvider;
import org.mtransit.android.commons.provider.common.ContentProviderConstants;
import org.mtransit.android.commons.provider.common.MTContentProvider;
import org.mtransit.android.commons.provider.common.ProviderConfig;
import org.mtransit.android.commons.provider.common.ProviderConfigContract;
import org.mtransit.android.commons.provider.gtfs.GTFSRealTimeDbHelper;
import org.mtransit.android.commons.provider.gtfs.GTFSRealTimeProviderExtKt;
import org.mtransit.android.commons.provider.gtfs.GtfsRealTimeConfig;
import org.mtransit.android.commons.provider.gtfs.GtfsRealTimeStorage;
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt;
import org.mtransit.android.commons.provider.gtfs.alert.GTFSRTAlertsManager;
import org.mtransit.android.commons.provider.serviceupdate.GTFSRealTimeServiceAlertsProvider;
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateCleaner;
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProvider;
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProviderContract;
import org.mtransit.android.commons.provider.status.GTFSRealTimeTripUpdatesProvider;
import org.mtransit.android.commons.provider.status.StatusProvider;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.android.commons.provider.vehiclelocations.GTFSRealTimeVehiclePositionsProvider;
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProvider;
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProviderContract;
import org.mtransit.android.commons.provider.vehiclelocations.model.VehicleLocation;
import org.mtransit.commons.Cleaner;
import org.mtransit.commons.CollectionUtils;
import org.mtransit.commons.FeatureFlags;
import org.mtransit.commons.GTFSCommons;
import org.mtransit.commons.SourceUtils;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.security.MessageDigest;
import java.text.ParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLHandshakeException;

import kotlin.Pair;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

// DO NOT MOVE: referenced in modules AndroidManifest.xml
@SuppressLint("Registered")
public class GTFSRealTimeProvider extends MTContentProvider implements
		ConfigurableProvider,
		VehicleLocationProviderContract,
		StatusProviderContract,
		ServiceUpdateProviderContract {

	private static final String LOG_TAG = GTFSRealTimeProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	public static final String MT_HASH_SECRET_AND_DATE = "MtHashSecretAndDate";

	public static final boolean ALLOW_IGNORE_TRIP_DESCRIPTOR_DIRECTION_ID = true; // often static != real-time (if trip_id provided, ignore direction_id)

	@NonNull
	private static UriMatcher getNewUriMatcher(String authority) {
		final UriMatcher URI_MATCHER = new UriMatcher(UriMatcher.NO_MATCH);
		ServiceUpdateProvider.append(URI_MATCHER, authority);
		StatusProvider.append(URI_MATCHER, authority);
		VehicleLocationProvider.append(URI_MATCHER, authority);
		return URI_MATCHER;
	}

	@NonNull
	private static UriMatcher getNewImportedUriMatcher(String authority) {
		final UriMatcher URI_MATCHER = new UriMatcher(UriMatcher.NO_MATCH);
		VehicleLocationProvider.append(URI_MATCHER, authority); // imported config only for vehicle locations (for now)
		return URI_MATCHER;
	}

	@Nullable
	private volatile ProviderConfig importedProviderConfig = null;

	@Nullable
	private volatile GtfsRealTimeConfig config = null;

	@Override
	public void configureProviderConfig(@NonNull ProviderConfig config) {
		if (this.importedProviderConfig != null) {
			throw new IllegalStateException("Provider runtime already configured");
		}
		if (config.getSchemaVersion() != ProviderConfig.SCHEMA_VERSION) {
			throw new IllegalArgumentException("Unsupported provider config version");
		}
		if (config.getTargetAuthority().trim().isEmpty()) {
			throw new IllegalArgumentException("Missing GTFS Real-Time config target authority");
		}
		this.config = GtfsRealTimeConfig.fromProviderConfig(config);
		this.importedProviderConfig = config;
	}

	/**
	 * @return imported config (main app runtime) or config loaded once from resources (module app)
	 */
	@NonNull
	public GtfsRealTimeConfig getConfig() {
		GtfsRealTimeConfig config = this.config;
		if (config == null) {
			config = GtfsRealTimeConfig.fromResources(requireContextCompat());
			this.config = config;
		}
		return config;
	}

	/**
	 * @return imported config (main app runtime) or NULL (module app)
	 */
	@Nullable
	public GtfsRealTimeConfig getImportedConfig() {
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
		return GtfsRealTimeConfig.toProviderConfig(
				GtfsRealTimeConfig.withAreaFromResources(getConfig(), context),
				getAuthority(),
				getTARGET_AUTHORITY(context),
				getAGENCY_URL_TOKEN(context),
				getAGENCY_URL_SECRET(context),
				getAGENCY_URL_HEADER_VALUES(context),
				getAGENCY_VEHICLE_POSITIONS_URL_CACHED(context)
		);
	}

	@Override
	public synchronized void closeConfiguredRuntime() {
		final GTFSRealTimeDbHelper dbHelper = this.dbHelper;
		if (dbHelper != null) {
			dbHelper.close();
		}
		this.dbHelper = null;
		this.storage = null;
	}

	@Nullable
	private UriMatcher uriMatcher = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private UriMatcher getURIMATCHER(@NonNull Context context) {
		if (uriMatcher == null) {
			final String authority = getAUTHORITY(context);
			final boolean imported = this.importedProviderConfig != null;
			final UriMatcher newUriMatcher = imported ? getNewImportedUriMatcher(authority) : getNewUriMatcher(authority);
			if (FeatureFlags.F_EXPORT_PROVIDER_CONFIG || imported) {
				ProviderConfigContract.append(newUriMatcher, authority);
			}
			uriMatcher = newUriMatcher;
		}
		return uriMatcher;
	}

	@Nullable
	private String authority = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAUTHORITY(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported.getAuthority();
		}
		if (authority == null) {
			authority = context.getResources().getString(R.string.gtfs_real_time_authority);
		}
		return authority;
	}

	@Nullable
	private Uri authorityUri = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private Uri getAUTHORITY_URI(@NonNull Context context) {
		if (authorityUri == null) {
			authorityUri = UriUtils.newContentUri(getAUTHORITY(context));
		}
		return authorityUri;
	}

	@Nullable
	private String agencyBoldWords = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_BOLD_WORDS(@NonNull Context context) {
		if (agencyBoldWords == null) {
			agencyBoldWords = context.getResources().getString(R.string.gtfs_real_time_agency_bold_words);
		}
		return agencyBoldWords;
	}

	@Nullable
	private java.util.List<String> agencyExtraLanguages = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private java.util.List<String> getAGENCY_EXTRA_LANGUAGES(@NonNull Context context) {
		if (agencyExtraLanguages == null) {
			agencyExtraLanguages = Arrays.asList(context.getResources().getStringArray(R.array.gtfs_real_time_agency_extra_languages));
		}
		return agencyExtraLanguages;
	}

	@Nullable
	private java.util.List<String> agencyExtraBoldWords = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private java.util.List<String> getAGENCY_EXTRA_BOLD_WORDS(@NonNull Context context) {
		if (agencyExtraBoldWords == null) {
			agencyExtraBoldWords = Arrays.asList(context.getResources().getStringArray(R.array.gtfs_real_time_agency_extra_bold_words));
		}
		return agencyExtraBoldWords;
	}

	@Nullable
	private String agencyUrlToken = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	public String getAGENCY_URL_TOKEN(@NonNull Context context) {
		if (agencyUrlToken == null) {
			final ProviderConfig imported = this.importedProviderConfig;
			agencyUrlToken = imported != null ? GtfsRealTimeConfig.getUrlToken(imported)
					: context.getResources().getString(R.string.gtfs_real_time_agency_url_token);
		}
		return agencyUrlToken;
	}

	@Nullable
	public String providedAgencyUrlToken = null;

	@Nullable
	private String agencyUrlSecret = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_URL_SECRET(@NonNull Context context) {
		if (agencyUrlSecret == null) {
			final ProviderConfig imported = this.importedProviderConfig;
			agencyUrlSecret = imported != null ? GtfsRealTimeConfig.getUrlSecret(imported)
					: context.getResources().getString(R.string.gtfs_real_time_agency_url_secret);
		}
		return agencyUrlSecret;
	}

	@Nullable
	private String providedAgencyUrlSecret = null;

	@Nullable
	private java.util.List<String> agencyUrlHeaderValue = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	public java.util.List<String> getAGENCY_URL_HEADER_VALUES(@NonNull Context context) {
		if (agencyUrlHeaderValue == null) {
			final ProviderConfig imported = this.importedProviderConfig;
			agencyUrlHeaderValue = imported != null ? GtfsRealTimeConfig.getUrlHeaderValues(imported, getConfig().getUrlHeaderNames().size())
					: Arrays.asList(context.getResources().getStringArray(R.array.gtfs_real_time_agency_url_header_values));
		}
		return agencyUrlHeaderValue;
	}

	@NonNull
	@SuppressLint("StringFormatInvalid") // empty string: set in module app
	private static String formatUrl(@NonNull String urlTemplate, @NonNull String token) {
		return String.format(Locale.ENGLISH, urlTemplate,
				token, // 1st (some agency config have only 1 "%s")
				MT_HASH_SECRET_AND_DATE
		);
	}

	@Nullable
	private String agencyServiceAlertsUrl = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_SERVICE_ALERTS_URL(@NonNull Context context) {
		if (agencyServiceAlertsUrl == null) {
			agencyServiceAlertsUrl = context.getResources().getString(R.string.gtfs_real_time_agency_service_alerts_url);
		}
		return agencyServiceAlertsUrl;
	}

	@Nullable
	private String agencyServiceAlertsUrlCached = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_SERVICE_ALERTS_URL_CACHED(@NonNull Context context) {
		if (agencyServiceAlertsUrlCached == null) {
			agencyServiceAlertsUrlCached = context.getResources().getString(R.string.gtfs_real_time_agency_service_alerts_url_cached);
		}
		return agencyServiceAlertsUrlCached;
	}

	@NonNull
	public String getAgencyVehiclePositionsUrlString(@NonNull String token) {
		return formatUrl(getConfig().getVehiclePositionsUrl(), token);
	}

	@Nullable
	private String agencyVehiclePositionsUrlCached = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	public String getAGENCY_VEHICLE_POSITIONS_URL_CACHED(@NonNull Context context) {
		if (agencyVehiclePositionsUrlCached == null) {
			final ProviderConfig imported = this.importedProviderConfig;
			agencyVehiclePositionsUrlCached = imported != null ? GtfsRealTimeConfig.getVehiclePositionsUrlCached(imported)
					: context.getResources().getString(R.string.gtfs_real_time_agency_vehicle_positions_url_cached);
		}
		return agencyVehiclePositionsUrlCached;
	}

	@NonNull
	public String getAgencyTripUpdatesUrlString(@NonNull Context context, @NonNull String token) {
		return formatUrl(getAGENCY_TRIP_UPDATES_URL(context), token);
	}

	@Nullable
	private String agencyTripUpdatesUrl = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_TRIP_UPDATES_URL(@NonNull Context context) {
		if (agencyTripUpdatesUrl == null) {
			agencyTripUpdatesUrl = context.getResources().getString(R.string.gtfs_real_time_agency_trip_updates_url);
		}
		return agencyTripUpdatesUrl;
	}

	@Nullable
	private String agencyTripUpdatesUrlCached = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	public String getAGENCY_TRIP_UPDATES_URL_CACHED(@NonNull Context context) {
		if (agencyTripUpdatesUrlCached == null) {
			agencyTripUpdatesUrlCached = context.getResources().getString(R.string.gtfs_real_time_agency_trip_updates_url_cached);
		}
		return agencyTripUpdatesUrlCached;
	}

	@Nullable
	private String targetAuthority = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	public String getTARGET_AUTHORITY(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported.getTargetAuthority();
		}
		if (targetAuthority == null) {
			targetAuthority = context.getResources().getString(R.string.gtfs_real_time_for_poi_authority);
		}
		return targetAuthority;
	}

	@Nullable
	private String agencyIdCleanupRegex = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_ID_CLEANUP_REGEX(@NonNull Context context) {
		if (agencyIdCleanupRegex == null) {
			agencyIdCleanupRegex = context.getResources().getString(R.string.gtfs_rts_agency_id_cleanup_regex); // do not change to avoid breaking compat w/ old modules
		}
		return agencyIdCleanupRegex;
	}

	@Nullable
	private String serviceIdCleanupRegex = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getSERVICE_ID_CLEANUP_REGEX(@NonNull Context context) {
		if (serviceIdCleanupRegex == null) {
			serviceIdCleanupRegex = context.getResources().getString(R.string.gtfs_rts_service_id_cleanup_regex); // do not change to avoid breaking compat w/ old modules
		}
		return serviceIdCleanupRegex;
	}

	@Nullable
	private String stopIdCleanupRegex = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getSTOP_ID_CLEANUP_REGEX(@NonNull Context context) {
		if (stopIdCleanupRegex == null) {
			stopIdCleanupRegex = context.getResources().getString(R.string.gtfs_rts_stop_id_cleanup_regex); // do not change to avoid breaking compat w/ old modules
		}
		return stopIdCleanupRegex;
	}

	@Nullable
	private String agencyTimeRegex = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_TIME_REGEX(@NonNull Context context) {
		if (agencyTimeRegex == null) {
			agencyTimeRegex = context.getResources().getString(R.string.gtfs_real_time_agency_time_regex);
		}
		return agencyTimeRegex;
	}

	@Nullable
	private String agencyTimeHourFormat = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_TIME_HOUR_FORMAT(@NonNull Context context) {
		if (agencyTimeHourFormat == null) {
			agencyTimeHourFormat = context.getResources().getString(R.string.gtfs_real_time_agency_time_hour_format);
		}
		return agencyTimeHourFormat;
	}

	@Nullable
	private String agencyTimeMinuteFormat = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	private String getAGENCY_TIME_MINUTE_FORMAT(@NonNull Context context) {
		if (agencyTimeMinuteFormat == null) {
			agencyTimeMinuteFormat = context.getResources().getString(R.string.gtfs_real_time_agency_time_minute_format);
		}
		return agencyTimeMinuteFormat;
	}

	@Nullable
	private String agencyTimeAmPmFormat = null;

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	private String getAGENCY_TIME_AM_PM_FORMAT(@NonNull Context context) {
		if (agencyTimeAmPmFormat == null) {
			agencyTimeAmPmFormat = context.getResources().getString(R.string.gtfs_real_time_agency_time_ampm_format);
		}
		return agencyTimeAmPmFormat;
	}

	@Override
	public long getStatusMaxValidityInMs() {
		return GTFSRealTimeTripUpdatesProvider.adaptForCachedAPI(StatusProviderContract.super.getStatusMaxValidityInMs(), this);
	}

	@Override
	public long getStatusValidityInMs(boolean inFocus) {
		return GTFSRealTimeTripUpdatesProvider.adaptForCachedAPI(StatusProviderContract.super.getStatusValidityInMs(inFocus), this);
	}

	@Override
	public long getMinDurationBetweenStatusRefreshInMs(boolean inFocus) {
		return GTFSRealTimeTripUpdatesProvider.adaptForCachedAPI(StatusProviderContract.super.getMinDurationBetweenStatusRefreshInMs(inFocus), this);
	}

	@Nullable
	@Override
	public POIStatus getNewStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		this.providedAgencyUrlToken = SecureStringUtils.dec(statusFilter.getProvidedEncryptKey(KeysIds.GTFS_REAL_TIME_URL_TOKEN));
		this.providedAgencyUrlSecret = SecureStringUtils.dec(statusFilter.getProvidedEncryptKey(KeysIds.GTFS_REAL_TIME_URL_SECRET));
		return GTFSRealTimeTripUpdatesProvider.getNew(this, statusFilter);
	}

	@Override
	public void cacheStatus(@NonNull POIStatus newStatusToCache) {
		StatusProvider.cacheStatusS(this, newStatusToCache);
	}

	@Nullable
	@Override
	public POIStatus getCachedStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		return GTFSRealTimeTripUpdatesProvider.getCached(this, statusFilter);
	}

	@Override
	public boolean purgeUselessCachedStatuses() {
		return StatusProvider.purgeUselessCachedStatuses(this);
	}

	@Override
	public boolean deleteCachedStatus(int cachedStatusId) {
		return StatusProvider.deleteCachedStatus(this, cachedStatusId);
	}

	public boolean deleteAllCachedStatus() {
		return StatusProvider.deleteAllCachedStatus(this);
	}

	@Override
	public int getStatusType() {
		return POI.ITEM_STATUS_TYPE_SCHEDULE;
	}

	@NonNull
	@Override
	public String getStatusDbTableName() {
		return GTFSRealTimeDbHelper.T_GTFS_REAL_TIME_TRIP_UPDATES;
	}

	@SuppressWarnings("unused")
	@Override
	public long getMinDurationBetweenVehicleLocationRefreshInMs(boolean inFocus) {
		return GTFSRealTimeVehiclePositionsProvider.adaptForCachedAPI(VehicleLocationProviderContract.super.getMinDurationBetweenVehicleLocationRefreshInMs(inFocus), this);
	}

	@Override
	public long getVehicleLocationMaxValidityInMs() {
		return GTFSRealTimeVehiclePositionsProvider.adaptForCachedAPI(VehicleLocationProviderContract.super.getVehicleLocationMaxValidityInMs(), this);
	}

	@Override
	public long getVehicleLocationValidityInMs(boolean inFocus) {
		return GTFSRealTimeVehiclePositionsProvider.adaptForCachedAPI(VehicleLocationProviderContract.super.getVehicleLocationValidityInMs(inFocus), this);
	}

	@Override
	public void cacheVehicleLocations(@NonNull List<VehicleLocation> newVehicleLocations) {
		VehicleLocationProvider.cacheVehicleLocationsS(this, newVehicleLocations);
	}

	@Override
	public @Nullable List<VehicleLocation> getCachedVehicleLocations(@NonNull VehicleLocationProviderContract.Filter vehicleLocationFilter) {
		return GTFSRealTimeVehiclePositionsProvider.getCached(this, vehicleLocationFilter);
	}

	@Override
	public @Nullable List<VehicleLocation> getNewVehicleLocations(@NonNull VehicleLocationProviderContract.Filter vehicleLocationFilter) {
		this.providedAgencyUrlToken = SecureStringUtils.dec(vehicleLocationFilter.getProvidedEncryptKey(KeysIds.GTFS_REAL_TIME_URL_TOKEN));
		this.providedAgencyUrlSecret = SecureStringUtils.dec(vehicleLocationFilter.getProvidedEncryptKey(KeysIds.GTFS_REAL_TIME_URL_SECRET));
		return GTFSRealTimeVehiclePositionsProvider.getNew(this, vehicleLocationFilter);
	}

	@Override
	public boolean deleteCachedVehicleLocation(int vehicleLocationId) {
		return VehicleLocationProvider.deleteCachedVehicleLocation(this, vehicleLocationId);
	}

	public boolean deleteAllCachedVehicleLocations() {
		return VehicleLocationProvider.deleteAllCachedVehicleLocations(this);
	}

	@Override
	public boolean purgeUselessCachedVehicleLocations() {
		return VehicleLocationProvider.purgeUselessCachedVehicleLocations(this);
	}

	@Override
	public @NonNull String getVehicleLocationDbTableName() {
		return GTFSRealTimeDbHelper.T_GTFS_REAL_TIME_VEHICLE_LOCATION;
	}

	@Nullable
	private volatile Boolean vehicleLocationTripIdsOutOfSync = null;

	@Nullable
	public Boolean getVehicleLocationTripIdsOutOfSync() {
		return this.vehicleLocationTripIdsOutOfSync;
	}

	public void setVehicleLocationTripIdsOutOfSync(@Nullable Boolean vehicleLocationTripIdsOutOfSync) {
		this.vehicleLocationTripIdsOutOfSync = vehicleLocationTripIdsOutOfSync;
	}

	@NonNull
	private final Object vehicleLocationUpdateLock = new Object();

	@NonNull
	public Object getVehicleLocationUpdateLock() {
		return this.vehicleLocationUpdateLock;
	}

	@NonNull
	@Override
	public String getServiceUpdateDbTableName() {
		return GTFSRealTimeDbHelper.T_GTFS_REAL_TIME_SERVICE_UPDATE;
	}

	@Override
	public void cacheServiceUpdates(@NonNull ServiceUpdates newServiceUpdates) {
		ServiceUpdateProvider.cacheServiceUpdatesS(this, newServiceUpdates);
	}

	@Nullable
	@Override
	public ServiceUpdates getCachedServiceUpdates(@NonNull ServiceUpdateProviderContract.Filter serviceUpdateFilter) {
		final ServiceUpdates cachedServiceUpdates = GTFSRealTimeServiceAlertsProvider.getCached(this, serviceUpdateFilter);
		GTFSRealTimeServiceAlertsProvider.enhanceServiceUpdate(this, cachedServiceUpdates);
		// if (org.mtransit.android.commons.Constants.DEBUG) {
		// MTLog.d(ALERTS_LOG_TAG, "getCachedServiceUpdates() > %s service updates for %s.", cachedServiceUpdates == null ? null : cachedServiceUpdates.size(), serviceUpdateFilter.getTargetUUID());
		// if (cachedServiceUpdates != null) {
		// for (ServiceUpdate serviceUpdate : cachedServiceUpdates) {
		// MTLog.d(ALERTS_LOG_TAG, "getCachedServiceUpdates() > - %s", serviceUpdate);
		// }
		// }
		// }
		return cachedServiceUpdates;
	}

	@NonNull
	public String getAgencyTag() {
		return getConfig().getAgencyId();
	}

	@NonNull
	public String getRouteTag(@NonNull Route route) {
		return String.valueOf(route.getOriginalIdHash());
	}

	@Nullable
	public Integer getRouteTypeTag(@NonNull Route route) {
		return route.getType();
	}

	@Nullable
	public Integer getDirectionTag(@NonNull Direction direction) {
		return direction.getOriginalDirectionIdOrNull();
	}

	@Nullable
	public String getStopTag(@NonNull Stop stop) {
		return stop.getOriginalIdHashString();
	}

	@Nullable
	public static String getAgencyStopTagTargetUUID(@NonNull String agencyTag, @Nullable String stopTag) {
		if (stopTag == null) return null;
		return POI.POIUtils.makeUUID(agencyTag, "si" + stopTag);
	}

	@NonNull
	public static String getAgencyRouteTagTargetUUID(@NonNull String agencyTag, @NonNull String routeTag) {
		return POI.POIUtils.makeUUID(agencyTag, "ri" + routeTag);
	}

	@Nullable
	public static String getAgencyRouteStopTagTargetUUID(@NonNull String agencyTag, @NonNull String routeTag, @Nullable String stopTag) {
		if (stopTag == null) return null;
		return POI.POIUtils.makeUUID(agencyTag, "ri" + routeTag, "si" + stopTag);
	}

	@Nullable
	public static String getAgencyRouteTypeTagTargetUUID(@NonNull String agencyTag, @Nullable Integer routeType) {
		if (routeType == null) return null;
		return POI.POIUtils.makeUUID(agencyTag, "t" + routeType);
	}

	@Nullable
	public static String getAgencyRouteDirectionTagTargetUUID(@NonNull String agencyTag, @NonNull String routeTag, @Nullable Integer directionTag) {
		if (directionTag == null) return null;
		return POI.POIUtils.makeUUID(agencyTag, "ri" + routeTag, "d" + directionTag);
	}

	@Nullable
	public static String getAgencyRouteDirectionStopTagTargetUUID(@NonNull String agencyTag, @NonNull String routeTag, @Nullable Integer directionTag, @Nullable String stopTag) {
		if (directionTag == null) return null;
		if (stopTag == null) return null;
		return POI.POIUtils.makeUUID(agencyTag, "ri" + routeTag, "d" + directionTag, "si" + stopTag);
	}

	@NonNull
	public static String getAgencyTagTargetUUID(@NonNull String agencyTag) {
		return POI.POIUtils.makeUUID(agencyTag);
	}

	@Override
	public @Nullable ServiceUpdates getNewServiceUpdates(@NonNull ServiceUpdateProviderContract.Filter serviceUpdateFilter) {
		this.providedAgencyUrlToken = SecureStringUtils.dec(serviceUpdateFilter.getProvidedEncryptKey(KeysIds.GTFS_REAL_TIME_URL_TOKEN));
		this.providedAgencyUrlSecret = SecureStringUtils.dec(serviceUpdateFilter.getProvidedEncryptKey(KeysIds.GTFS_REAL_TIME_URL_SECRET));
		return GTFSRealTimeServiceAlertsProvider.getNew(this, serviceUpdateFilter);
	}

	public static final String AGENCY_SOURCE_ID = "gtfs_real_time_service_alerts";

	@Nullable
	private volatile GtfsRealTimeStorage storage = null;

	@NonNull
	public GtfsRealTimeStorage getStorage(@NonNull Context context) {
		GtfsRealTimeStorage storage = this.storage;
		if (storage == null) {
			synchronized (this) {
				storage = this.storage;
				if (storage == null) {
					final ProviderConfig imported = this.importedProviderConfig;
					storage = new GtfsRealTimeStorage(context.getApplicationContext(), imported == null ? null : imported.getAuthorityStoragePrefix());
					this.storage = storage;
				}
			}
		}
		return storage;
	}

	public void updateAgencyServiceUpdateDataIfRequired(@NonNull Context context, boolean inFocus) {
		final long lastUpdateInMs = getStorage(context).getServiceUpdateLastUpdateMs(0L);
		final Integer lastUpdateCode = getServiceUpdateLastUpdateCode();
		if (lastUpdateCode != null && lastUpdateCode != HttpURLConnection.HTTP_OK) {
			inFocus = true; // force earlier retry if last fetch returned HTTP error
		}
		final long minUpdateMs = Math.min(getServiceUpdateMaxValidityInMs(), getServiceUpdateValidityInMs(inFocus));
		final long nowInMs = TimeUtils.currentTimeMillis();
		if (lastUpdateInMs + minUpdateMs > nowInMs) {
			return;
		}
		updateAgencyServiceUpdateDataIfRequiredSync(context, lastUpdateInMs, inFocus);
	}

	private synchronized void updateAgencyServiceUpdateDataIfRequiredSync(@NonNull Context context, long lastUpdateInMs, boolean inFocus) {
		if (getStorage(context).getServiceUpdateLastUpdateMs(0L) > lastUpdateInMs) return; // too late, another thread already updated
		final long nowInMs = TimeUtils.currentTimeMillis();
		boolean deleteAllRequired = false;
		//noinspection RedundantIfStatement
		if (lastUpdateInMs + getServiceUpdateMaxValidityInMs() < nowInMs) {
			deleteAllRequired = true; // too old to display
		}
		final long minUpdateMs = Math.min(getServiceUpdateMaxValidityInMs(), getServiceUpdateValidityInMs(inFocus));
		if (!deleteAllRequired && nowInMs <= lastUpdateInMs + minUpdateMs) {
			return;
		}
		updateAllAgencyServiceUpdateDataFromWWW(context, deleteAllRequired); // try to update
	}

	private void updateAllAgencyServiceUpdateDataFromWWW(@NonNull Context context, boolean deleteAllRequired) {
		boolean deleteAllDone = false;
		if (deleteAllRequired) {
			deleteAllAgencyServiceUpdateData();
			deleteAllDone = true;
		}
		final ServiceUpdates newServiceUpdates = loadAgencyServiceUpdateDataFromWWW(context);
		if (newServiceUpdates != null) { // empty is OK
			if (!deleteAllDone) {
				deleteAllAgencyServiceUpdateData();
			}
			cacheServiceUpdates(newServiceUpdates);
		} // else keep whatever we have until max validity reached
	}

	@NonNull
	private String getAgencyServiceAlertsUrlString(@NonNull Context context, @NonNull String token) {
		return formatUrl(getAGENCY_SERVICE_ALERTS_URL(context), token);
	}

	private static final TimeZone UTC_TZ = TimeZone.getTimeZone("UTC");

	private static final ThreadSafeDateFormatter HASH_DATE_FORMATTER;

	static {
		ThreadSafeDateFormatter dateFormatter = new ThreadSafeDateFormatter("yyyyMMdd'T'HHmm'Z'", Locale.ENGLISH);
		dateFormatter.setTimeZone(UTC_TZ);
		HASH_DATE_FORMATTER = dateFormatter;
	}

	@Nullable
	private volatile OkHttpClient okHttpClient = null;

	@NonNull
	public OkHttpClient getOkHttpClient(@NonNull Context context) {
		OkHttpClient okHttpClient = this.okHttpClient;
		if (okHttpClient != null) return okHttpClient;
		synchronized (this) {
			okHttpClient = this.okHttpClient;
			if (okHttpClient == null) {
				final boolean large = true; // protobuf files can be large for big agencies
				okHttpClient = NetworkUtils.makeNewOkHttpClientWithInterceptor(context, large);
				this.okHttpClient = okHttpClient;
			}
		}
		return okHttpClient;
	}

	private static final String ALERTS_LOG_TAG = GTFSRealTimeServiceAlertsProvider.getLOG_TAG();

	@Nullable
	private ServiceUpdates loadAgencyServiceUpdateDataFromWWW(@NonNull Context context) {
		try {
			final Request urlRequest = makeRequest(
					this,
					this,
					context,
					getAGENCY_SERVICE_ALERTS_URL_CACHED(context),
					token -> getAgencyServiceAlertsUrlString(context, token)
			);
			if (urlRequest == null) return null;
			try (Response response = getOkHttpClient(context).newCall(urlRequest).execute()) {
				setServiceUpdateLastUpdateCode(response.code());
				getStorage(context).saveServiceUpdateLastUpdateMs(TimeUtils.currentTimeMillis());
				switch (response.code()) {
				case HttpURLConnection.HTTP_OK:
					final long newLastUpdateInMs = TimeUtils.currentTimeMillis();
					final ServiceUpdates serviceUpdates = new ServiceUpdates();
					final String sourceLabel = SourceUtils.getSourceLabel( // always use source from official API
							getAgencyServiceAlertsUrlString(context, "T")
					);
					final boolean ignoreDirection = getConfig().getIgnoreDirection();
					try {
						final GtfsRealtime.FeedMessage gFeedMessage = GtfsRealtime.FeedMessage.parseFrom(response.body().bytes());
						final boolean outdated = gFeedMessage.hasHeader() && gFeedMessage.getHeader().hasTimestamp()
								&& TimeUnit.SECONDS.toMillis(gFeedMessage.getHeader().getTimestamp()) + getSERVICE_ALERTS_MAX_AGE_MS() < newLastUpdateInMs;
						if (outdated) {
							MTLog.w(ALERTS_LOG_TAG, "loadAgencyServiceUpdateDataFromWWW() > IGNORE cached feed (too old: %s)",
									MTLog.formatDateTime(TimeUnit.SECONDS.toMillis(gFeedMessage.getHeader().getTimestamp()))
							);
						}
						final List<Pair<GtfsRealtime.Alert, String>> alertsWithIdPair = outdated ? Collections.emptyList() : GtfsRealtimeExt.toAlertsWithIdPair(gFeedMessage.getEntityList());
						if (Constants.DEBUG) MTLog.d(ALERTS_LOG_TAG, "loadAgencyServiceUpdateDataFromWWW() > GTFS alerts[%s]: ", alertsWithIdPair.size());
						for (Pair<GtfsRealtime.Alert, String> gAlertAndId : GtfsRealtimeExt.sortAlertsPair(alertsWithIdPair, newLastUpdateInMs)) {
							final GtfsRealtime.Alert gAlert = gAlertAndId.getFirst();
							final String feedEntityId = gAlertAndId.getSecond();
							if (Constants.DEBUG) {
								MTLog.d(ALERTS_LOG_TAG, "loadAgencyServiceUpdateDataFromWWW() > GTFS - [%s] %s", feedEntityId, GtfsRealtimeExt.toStringExt(gAlert));
							}
							final ServiceUpdates alertsServiceUpdates = processAlerts(context, sourceLabel, feedEntityId, newLastUpdateInMs, gAlert, ignoreDirection);
							if (alertsServiceUpdates != null && !alertsServiceUpdates.isEmpty()) {
								serviceUpdates.addAll(alertsServiceUpdates);
							}
						}
					} catch (Exception e) {
						MTLog.w(ALERTS_LOG_TAG, e, "loadAgencyServiceUpdateDataFromWWW() > error while parsing GTFS Real Time data!");
					}
					MTLog.i(ALERTS_LOG_TAG, "Found %d service updates.", serviceUpdates.size());
					if (Constants.DEBUG) {
						for (ServiceUpdate serviceUpdate : serviceUpdates) {
							MTLog.d(ALERTS_LOG_TAG, "loadAgencyServiceUpdateDataFromWWW() > - %s.", serviceUpdate);
						}
					}
					GTFSRealTimeServiceAlertsProvider.setTripIdsOutOfSync(this, serviceUpdates);
					return serviceUpdates;
				default:
					MTLog.w(ALERTS_LOG_TAG, "ERROR: HTTP URL-Connection Response Code %s (Message: %s)", response.code(),
							response.message());
					return null;
				}
			}
		} catch (SSLHandshakeException sslhe) {
			MTLog.w(ALERTS_LOG_TAG, sslhe, "SSL error!");
			SecurityUtils.logCertPathValidatorException(sslhe);
			setServiceUpdateLastUpdateCode(567); // SSL certificate not trusted (on this device)
			getStorage(context).saveServiceUpdateLastUpdateMs(TimeUtils.currentTimeMillis());
			return null;
		} catch (InterruptedIOException iioe) {
			MTLog.w(ALERTS_LOG_TAG, iioe, "Connection timeout!");
			setServiceUpdateLastUpdateCode(567);
			getStorage(context).saveServiceUpdateLastUpdateMs(TimeUtils.currentTimeMillis());
			return null;
		} catch (UnknownHostException uhe) {
			if (MTLog.isLoggable(android.util.Log.DEBUG)) {
				MTLog.w(ALERTS_LOG_TAG, uhe, "No Internet Connection!");
			} else {
				MTLog.w(ALERTS_LOG_TAG, "No Internet Connection!");
			}
			setServiceUpdateLastUpdateCode(567);
			getStorage(context).saveServiceUpdateLastUpdateMs(TimeUtils.currentTimeMillis());
			return null;
		} catch (SocketException se) {
			MTLog.w(ALERTS_LOG_TAG, se, "No Internet Connection!");
			setServiceUpdateLastUpdateCode(567);
			getStorage(context).saveServiceUpdateLastUpdateMs(TimeUtils.currentTimeMillis());
			return null;
		} catch (IOException ioe) {
			MTLog.w(ALERTS_LOG_TAG, ioe, "I/O error!");
			setServiceUpdateLastUpdateCode(567);
			getStorage(context).saveServiceUpdateLastUpdateMs(TimeUtils.currentTimeMillis());
			return null;
		} catch (Exception e) { // Unknown error
			MTLog.e(ALERTS_LOG_TAG, e, "INTERNAL ERROR: Unknown Exception");
			return null;
		}
	}

	@Nullable
	public String getHashSecretAndDate(@NonNull Context context) {
		try {
			final String secret = this.providedAgencyUrlSecret != null ? this.providedAgencyUrlSecret : getAGENCY_URL_SECRET(context);
			final String date = HASH_DATE_FORMATTER.formatThreadSafe(new Date());
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			final String saltedSecret = secret + date;
			md.update(saltedSecret.getBytes());
			final byte[] digest = md.digest();
			return Hex.bytesToStringUppercase(digest);
		} catch (Exception e) {
			MTLog.w(this, e, "Error while trying to encode hash secret & password!");
			return null;
		}
	}

	@Nullable
	private ServiceUpdates processAlerts(
			@NonNull Context context,
			@NonNull String sourceLabel,
			@Nullable String feedEntityId,
			long newLastUpdateInMs,
			GtfsRealtime.Alert gAlert,
			boolean ignoreDirection
	) {
		if (gAlert == null) return null;
		java.util.List<GtfsRealtime.EntitySelector> gInformedEntityList = gAlert.getInformedEntityList();
		if (CollectionUtils.getSize(gInformedEntityList) == 0) {
			MTLog.w(ALERTS_LOG_TAG, "processAlerts() > SKIP (no informed entity selectors!) (%s)", GtfsRealtimeExt.toStringExt(gAlert));
			return null;
		}
		if (!GtfsRealtimeExt.isActive(gAlert)) {
			MTLog.d(ALERTS_LOG_TAG, "processAlerts() > SKIP (not in active period): %s.", GtfsRealtimeExt.toStringExt(gAlert));
			return null;
		}
		// TODO use? GtfsRealtime.Alert.Cause gCause = gAlert.getCause();
		GtfsRealtime.Alert.Effect gEffect = gAlert.getEffect();
		HashMap<String, String> targetUUIDAndTripId = new HashMap<>();
		ArrayMap<String, Integer> targetUUIDSeverities = new ArrayMap<>();
		final String providerAgencyId = getConfig().getAgencyId();
		for (GtfsRealtime.EntitySelector gInformedEntity : gInformedEntityList) {
			final String rtAgencyId = GTFSRealTimeProviderExtKt.parseAgencyId(this, gInformedEntity);
			if (gInformedEntity.hasAgencyId()
					&& rtAgencyId != null && !rtAgencyId.isEmpty()
					&& !providerAgencyId.isEmpty()
					&& !providerAgencyId.equals(rtAgencyId)) {
				MTLog.w(ALERTS_LOG_TAG, "processAlerts() > Alert targets another agency: '%s'!", gInformedEntity.getAgencyId());
				continue;
			}
			final String targetUUID = GTFSRealTimeServiceAlertsProvider.parseProviderTargetUUID(this, gInformedEntity, ignoreDirection);
			if (targetUUID == null || targetUUID.isEmpty()) continue;
			final String targetTripId = !FeatureFlags.F_USE_TRIP_IS_FOR_SERVICE_UPDATES ? null : GTFSRealTimeServiceAlertsProvider.parseTargetTripId(this, gInformedEntity);
			targetUUIDAndTripId.put(targetUUID, targetTripId);
			final int severity = GTFSRTAlertsManager.parseSeverity(gInformedEntity, gEffect);
			targetUUIDSeverities.put(targetUUID, severity);
		}
		if (targetUUIDAndTripId.isEmpty()) {
			MTLog.w(ALERTS_LOG_TAG, "processAlerts() > no target UUIDs!");
			return null;
		}
		ArrayMap<String, String> headerTexts = parseTranslations(gAlert.getHeaderText());
		ArrayMap<String, String> descriptionTexts = parseTranslations(gAlert.getDescriptionText());
		ArrayMap<String, String> urlTexts = parseTranslations(gAlert.getUrl());
		HashSet<String> languages = new HashSet<>();
		languages.addAll(headerTexts.keySet());
		languages.addAll(descriptionTexts.keySet());
		languages.addAll(urlTexts.keySet());
		setServiceUpdateLanguages(languages);
		final boolean noService = gEffect == GtfsRealtime.Alert.Effect.NO_SERVICE;
		final ServiceUpdates serviceUpdates = new ServiceUpdates();
		long serviceUpdateMaxValidityInMs = getServiceUpdateMaxValidityInMs();
		for (Map.Entry<String, String> entry : targetUUIDAndTripId.entrySet()) {
			final String targetUUID = entry.getKey();
			final String targetTripId = entry.getValue();
			final Integer severity = targetUUIDSeverities.get(targetUUID);
			for (String language : languages) {
				final ServiceUpdate newServiceUpdate = generateNewServiceUpdate(
						context,
						sourceLabel,
						feedEntityId,
						newLastUpdateInMs,
						headerTexts,
						descriptionTexts,
						urlTexts,
						serviceUpdateMaxValidityInMs,
						targetUUID,
						targetTripId,
						severity == null ? ServiceUpdate.SEVERITY_INFO_UNKNOWN : severity,
						noService,
						language
				);
				serviceUpdates.add(newServiceUpdate);
			}
		}
		return serviceUpdates.distinct();
	}

	@Nullable
	private Cleaner boldWords = null;

	@Nullable
	private Cleaner getBoldWords(@NonNull Context context) {
		if (boldWords == null) {
			try {
				if (!getAGENCY_BOLD_WORDS(context).isEmpty()) {
					boldWords = new Cleaner(getAGENCY_BOLD_WORDS(context), true);
				}
			} catch (Exception e) {
				MTLog.w(ALERTS_LOG_TAG, e, "Error while compiling bold words regex!");
				boldWords = null;
			}
		}
		return boldWords;
	}

	@NonNull
	private final ArrayMap<String, Cleaner> extraBoldWords = new ArrayMap<>();

	@Nullable
	private Cleaner getExtraBoldWords(@NonNull Context context, String language) {
		if (!extraBoldWords.containsKey(language)) {
			try {
				final int index = getAGENCY_EXTRA_LANGUAGES(context).indexOf(language);
				if (index >= 0 && index < getAGENCY_EXTRA_BOLD_WORDS(context).size()) {
					final String regex = getAGENCY_EXTRA_BOLD_WORDS(context).get(index);
					if (!regex.isEmpty()) {
						extraBoldWords.put(language, new Cleaner(regex, true));
					}
				}
			} catch (Exception e) {
				MTLog.w(ALERTS_LOG_TAG, e, "Error while compiling extra bold words regex for language '%s'!", language);
				extraBoldWords.remove(language);
			}
		}
		return extraBoldWords.get(language);
	}

	@Nullable
	private Cleaner getBoldWords(@NonNull Context context, String language) {
		if (DEFAULT_LANGUAGE.equals(language)) {
			return getBoldWords(context); // EN = default
		}
		return getExtraBoldWords(context, language); // FR...
	}

	@NonNull
	private ServiceUpdate generateNewServiceUpdate(
			@NonNull Context context,
			@NonNull String sourceLabel,
			@Nullable String feedEntityId,
			long newLastUpdateInMs,
			Map<String, String> headerTexts,
			Map<String, String> descriptionTexts,
			Map<String, String> urlTexts,
			long serviceUpdateMaxValidityInMs,
			@NonNull String targetUUID,
			@Nullable String targetTripId,
			int severity,
			boolean noService,
			String language
	) {
		final String header = headerTexts.get(language);
		final String description = descriptionTexts.get(language);
		final String url = urlTexts.get(language);
		final Cleaner boldWords = getBoldWords(context, language);
		final String replacement = ServiceUpdateCleaner.getReplacement(severity);
		String textHtml = description;
		if (textHtml != null) {
			textHtml = HtmlUtils.toHTML(description);
			textHtml = HtmlUtils.fixTextViewBR(textHtml);
			textHtml = ServiceUpdateCleaner.clean(textHtml, replacement, language);
			textHtml = enhanceHtml(textHtml, boldWords, replacement);
		}
		return new ServiceUpdate(
				null,
				targetUUID,
				targetTripId,
				newLastUpdateInMs,
				serviceUpdateMaxValidityInMs,
				ServiceUpdateCleaner.makeText(header, description),
				ServiceUpdateCleaner.makeTextHTML(header, textHtml, url),
				severity,
				noService,
				AGENCY_SOURCE_ID,
				sourceLabel,
				feedEntityId,
				language
		);
	}

	@Nullable
	private String enhanceHtml(@Nullable String originalHtml, @Nullable Cleaner boldWords, @Nullable String replacement) {
		if (originalHtml == null || originalHtml.isEmpty()) {
			return originalHtml;
		}
		try {
			String html = originalHtml;
			html = enhanceHtmlBold(html, boldWords, replacement);
			return html;
		} catch (Exception e) {
			MTLog.w(ALERTS_LOG_TAG, e, "Error while trying to enhance HTML (using original)!");
			return originalHtml;
		}
	}

	private String enhanceHtmlBold(String html, @Nullable Cleaner regex, @Nullable String replacement) {
		if (regex == null || html.isEmpty() || replacement == null) {
			return html;
		}
		try {
			return regex.clean(html, replacement);
		} catch (Exception e) {
			MTLog.w(ALERTS_LOG_TAG, e, "Error while making text bold!");
			return html;
		}
	}

	@Nullable
	private Cleaner agencyCleanTime = null;

	@Nullable
	private Cleaner getAgencyCleanTime(@NonNull Context context) {
		if (TextUtils.isEmpty(getAGENCY_TIME_REGEX(context))) {
			return null;
		}
		if (agencyCleanTime == null) {
			agencyCleanTime = Cleaner.compile(getAGENCY_TIME_REGEX(context));
		}
		return agencyCleanTime;
	}

	@Nullable
	private ThreadSafeDateFormatter timeParser = null;

	private static final String COLON = ":";

	@Nullable
	private ThreadSafeDateFormatter getTimeParser(@NonNull Context context) {
		if (timeParser == null) {
			try {
				if (TextUtils.isEmpty(getAGENCY_TIME_HOUR_FORMAT(context)) || TextUtils.isEmpty(getAGENCY_TIME_MINUTE_FORMAT(context))) {
					return null;
				}
				String formatter = getAGENCY_TIME_HOUR_FORMAT(context) + COLON + getAGENCY_TIME_MINUTE_FORMAT(context);
				if (!TextUtils.isEmpty(getAGENCY_TIME_AM_PM_FORMAT(context))) {
					formatter += StringUtils.SPACE_STRING + getAGENCY_TIME_AM_PM_FORMAT(context);
				}
				timeParser = new ThreadSafeDateFormatter(formatter, Locale.ENGLISH);
				final String agencyTimeZoneId = AgencyUtils.getAgencyTimeZoneId(context);
				timeParser.setTimeZone(TimeZone.getTimeZone(agencyTimeZoneId));
			} catch (Exception e) {
				MTLog.w(ALERTS_LOG_TAG, e, "Error while initializing time formatter!");
				timeParser = null;
			}
		}
		return timeParser;
	}

	@Nullable
	public String enhanceHtmlDateTime(@NonNull Context context, @Nullable String html) throws ParseException {
		if (TextUtils.isEmpty(html)) {
			return html;
		}
		final Cleaner agencyCleanTime = getAgencyCleanTime(context);
		ThreadSafeDateFormatter timeParser = getTimeParser(context);
		if (agencyCleanTime == null || timeParser == null) {
			return html;
		}
		Matcher timeMatcher = agencyCleanTime.matcher(html);
		while (timeMatcher.find()) {
			String time = timeMatcher.group(0);
			if (time == null) {
				return html;
			}
			String hours = timeMatcher.group(1);
			String minutes = timeMatcher.group(2);
			String amPm = null;
			if (timeMatcher.groupCount() > 2) {
				amPm = StringUtils.trim(timeMatcher.group(3));
			}
			String timeToParse = hours + COLON + minutes;
			if (!TextUtils.isEmpty(amPm)) {
				timeToParse += StringUtils.SPACE_STRING + amPm;
			}
			Date timeD = timeParser.parseThreadSafe(timeToParse);
			if (timeD == null) {
				return html;
			}
			String fTime = TimeUtils.formatTime(false, context, timeD);
			html = html.replace(time, HtmlUtils.applyBold(fTime));
		}
		return html;
	}

	@NonNull
	private ArrayMap<String, String> parseTranslations(@NonNull GtfsRealtime.TranslatedString gTranslatedString) {
		ArrayMap<String, String> translations = new ArrayMap<>();
		java.util.List<GtfsRealtime.TranslatedString.Translation> gTranslations = GtfsRealtimeExt.filterUseless(gTranslatedString.getTranslationList());
		if (CollectionUtils.getSize(gTranslations) > 0) {
			boolean hasEnglishDefault = false;
			for (GtfsRealtime.TranslatedString.Translation gTranslation : gTranslations) {
				final String language = parseLanguage(gTranslation.getLanguage());
				if (language.equals(DEFAULT_LANGUAGE)) {
					hasEnglishDefault = true;
				}
				final String translationText = gTranslation.getText();
				if (translationText == null || translationText.trim().isEmpty()) {
					continue; // SKIP empty text
				}
				if (translations.containsKey(language)) {
					MTLog.w(ALERTS_LOG_TAG, "Language '%s' translation '%s' already provided with '%s'!", language, translationText, translations.get(language));
				}
				translations.put(language, translationText.trim());
			}
			if (!hasEnglishDefault) {
				translations.put(DEFAULT_LANGUAGE, translations.valueAt(0));
			}
		}
		return translations;
	}

	@Nullable
	private Pattern agencyIdCleanupPattern = null;

	private boolean agencyIdCleanupPatternSet = false;

	@Nullable
	public Pattern getAgencyIdCleanupPattern(@NonNull Context context) {
		if (this.agencyIdCleanupPattern == null && !agencyIdCleanupPatternSet) {
			this.agencyIdCleanupPattern = GTFSCommons.makeIdCleanupPattern(getAGENCY_ID_CLEANUP_REGEX(context));
			this.agencyIdCleanupPatternSet = true;
		}
		return this.agencyIdCleanupPattern;
	}

	@Nullable
	private Pattern serviceIdCleanupPattern = null;

	private boolean serviceIdCleanupPatternSet = false;

	@SuppressWarnings("unused")
	@Nullable
	private Pattern getServiceIdCleanupPattern(@NonNull Context context) {
		if (this.serviceIdCleanupPattern == null && !serviceIdCleanupPatternSet) {
			this.serviceIdCleanupPattern = GTFSCommons.makeIdCleanupPattern(getSERVICE_ID_CLEANUP_REGEX(context));
			this.serviceIdCleanupPatternSet = true;
		}
		return this.serviceIdCleanupPattern;
	}

	@Nullable
	private Pattern routeIdCleanupPattern = null;

	private boolean routeIdCleanupPatternSet = false;

	@Nullable
	public Pattern getRouteIdCleanupPattern() {
		if (this.routeIdCleanupPattern == null && !routeIdCleanupPatternSet) {
			this.routeIdCleanupPattern = GTFSCommons.makeIdCleanupPattern(getConfig().getRouteIdCleanupRegex());
			this.routeIdCleanupPatternSet = true;
		}
		return this.routeIdCleanupPattern;
	}

	@Nullable
	private Pattern tripIdCleanupPattern = null;

	private boolean tripIdCleanupPatternSet = false;

	@Nullable
	public Pattern getTripIdCleanupPattern() {
		if (this.tripIdCleanupPattern == null && !tripIdCleanupPatternSet) {
			this.tripIdCleanupPattern = GTFSCommons.makeIdCleanupPattern(getConfig().getTripIdCleanupRegex());
			this.tripIdCleanupPatternSet = true;
		}
		return this.tripIdCleanupPattern;
	}

	@Nullable
	private Pattern stopIdCleanupPattern = null;

	private boolean stopIdCleanupPatternSet = false;

	@Nullable
	public Pattern getStopIdCleanupPattern(@NonNull Context context) {
		if (this.stopIdCleanupPattern == null && !stopIdCleanupPatternSet) {
			this.stopIdCleanupPattern = GTFSCommons.makeIdCleanupPattern(getSTOP_ID_CLEANUP_REGEX(context));
			this.stopIdCleanupPatternSet = true;
		}
		return this.stopIdCleanupPattern;
	}

	@NonNull
	private String parseLanguage(@Nullable String gLanguage) {
		if (gLanguage == null || gLanguage.isEmpty()) {
			return DEFAULT_LANGUAGE;
		}
		final String providedLanguage = Locale.forLanguageTag(gLanguage).getLanguage();
		if (providedLanguage.isEmpty()) {
			return DEFAULT_LANGUAGE;
		}
		return providedLanguage;
	}

	@SuppressWarnings("UnusedReturnValue")
	private int deleteAllAgencyServiceUpdateData() {
		int affectedRows = 0;
		try {
			String selection = SqlUtils.getWhereEqualsString(ServiceUpdateProviderContract.Columns.T_SERVICE_UPDATE_K_SOURCE_ID, AGENCY_SOURCE_ID);
			affectedRows = getWriteDB().delete(getServiceUpdateDbTableName(), selection, null);
		} catch (Exception e) {
			MTLog.w(ALERTS_LOG_TAG, e, "Error while deleting all agency service update data!");
		}
		return affectedRows;
	}

	private static final String DEFAULT_LANGUAGE = Locale.ENGLISH.getLanguage();

	@Nullable
	private String serviceUpdateLanguage = null;

	@NonNull
	@Override
	public String getServiceUpdateLanguage() {
		if (serviceUpdateLanguage == null) {
			final Set<String> serviceUpdateLanguages = getServiceUpdateLanguages();
			if (serviceUpdateLanguages == null || serviceUpdateLanguages.isEmpty()) {
				return DEFAULT_LANGUAGE; // we will know later
			}
			if (serviceUpdateLanguages.contains(Locale.getDefault().getLanguage())) {
				serviceUpdateLanguage = Locale.getDefault().getLanguage();
			} else {
				serviceUpdateLanguage = DEFAULT_LANGUAGE;
			}
		}
		return serviceUpdateLanguage;
	}

	@Nullable
	private Set<String> serviceUpdateLanguages = null;

	private void setServiceUpdateLanguages(@NonNull Set<String> languages) {
		serviceUpdateLanguages = languages;
		getStorage(requireContextCompat()).saveServiceUpdateLanguages(serviceUpdateLanguages);
	}

	@Nullable
	private Set<String> getServiceUpdateLanguages() {
		if (serviceUpdateLanguages == null) {
			serviceUpdateLanguages = getStorage(requireContextCompat()).getServiceUpdateLanguages(null);
		}
		return serviceUpdateLanguages;
	}

	@Nullable
	private Integer serviceUpdateLastUpdateCode = null;

	private void setServiceUpdateLastUpdateCode(@NonNull Integer code) {
		if (Objects.equals(serviceUpdateLastUpdateCode, code)) return;
		serviceUpdateLastUpdateCode = code;
		getStorage(requireContextCompat()).saveServiceUpdateLastUpdateCode(serviceUpdateLastUpdateCode);
	}

	@Nullable
	private Integer getServiceUpdateLastUpdateCode() {
		if (serviceUpdateLastUpdateCode == null) {
			final int code = getStorage(requireContextCompat()).getServiceUpdateLastUpdateCode(-1);
			serviceUpdateLastUpdateCode = code == -1 ? null : code;
		}
		return serviceUpdateLastUpdateCode;
	}

	@Override
	public boolean purgeUselessCachedServiceUpdates() {
		return ServiceUpdateProvider.purgeUselessCachedServiceUpdates(this);
	}

	@Override
	public boolean deleteCachedServiceUpdate(int serviceUpdateId) {
		return ServiceUpdateProvider.deleteCachedServiceUpdate(this, serviceUpdateId);
	}

	@Override
	public boolean deleteCachedServiceUpdate(@NonNull String targetUUID, @NonNull String sourceId) {
		return ServiceUpdateProvider.deleteCachedServiceUpdate(this, targetUUID, sourceId);
	}

	@MainThread
	@Override
	public boolean onCreateMT() {
		return true;
	}

	@Nullable
	private GTFSRealTimeDbHelper dbHelper;

	private int currentDbVersion = -1;

	@NonNull
	private GTFSRealTimeDbHelper getDBHelper(@NonNull Context context) {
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
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	public int getCurrentDbVersion() {
		return GTFSRealTimeDbHelper.getGtfsRtDbVersion(requireContextCompat());
	}

	/**
	 * Override if multiple {@link GTFSRealTimeProvider} implementations in same app.
	 */
	@NonNull
	public GTFSRealTimeDbHelper getNewDbHelper(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		return new GTFSRealTimeDbHelper(context.getApplicationContext(), getStorage(context),
				imported == null ? null : imported.getAuthorityStoragePrefix());
	}

	@NonNull
	@Override
	public UriMatcher getURI_MATCHER() {
		return getURIMATCHER(requireContextCompat());
	}

	@NonNull
	@Override
	public String getAuthority() {
		return getAUTHORITY(requireContextCompat());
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

	@Override
	public void onLowMemory() {
		GTFSRealTimeTripUpdatesProvider.onLowMemory();
	}

	@Override
	public void onTrimMemory(int level) {
		GTFSRealTimeTripUpdatesProvider.onTrimMemory(level);
	}

	@Nullable
	@Override
	public Cursor queryMT(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String sortOrder) {
		if (getURI_MATCHER().match(uri) == ContentProviderConstants.CONFIG) {
			return getProviderConfig().toCursor();
		}
		Cursor cursor = ServiceUpdateProvider.queryS(this, uri, selection);
		if (cursor != null) {
			return cursor;
		}
		cursor = StatusProvider.queryS(this, uri, selection);
		if (cursor != null) {
			return cursor;
		}
		cursor = VehicleLocationProvider.queryS(this, uri, selection);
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
		String type = ServiceUpdateProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		type = StatusProvider.getTypeS(this, uri);
		if (type != null) {
			return type;
		}
		type = VehicleLocationProvider.getTypeS(this, uri);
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
