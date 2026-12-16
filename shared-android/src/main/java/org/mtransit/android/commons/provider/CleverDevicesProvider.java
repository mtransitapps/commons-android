package org.mtransit.android.commons.provider;

import static org.mtransit.android.commons.provider.cleverdevices.CleverDevicesConfig.validateProviderConfig;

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

import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.NetworkUtils;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.TimeUtils;
import org.mtransit.android.commons.UriUtils;
import org.mtransit.android.commons.data.Accessibility;
import org.mtransit.android.commons.data.Direction;
import org.mtransit.android.commons.data.POI;
import org.mtransit.android.commons.data.POIStatus;
import org.mtransit.android.commons.data.RouteDirectionStop;
import org.mtransit.android.commons.data.Schedule;
import org.mtransit.android.commons.data.Schedule.Timestamp;
import org.mtransit.android.commons.data.ScheduleStatusFilter;
import org.mtransit.android.commons.helpers.MTDefaultHandler;
import org.mtransit.android.commons.provider.cleverdevices.CleverDevicesConfig;
import org.mtransit.android.commons.provider.cleverdevices.CleverDevicesDbHelper;
import org.mtransit.android.commons.provider.common.ConfigurableProvider;
import org.mtransit.android.commons.provider.common.ContentProviderConstants;
import org.mtransit.android.commons.provider.common.MTContentProvider;
import org.mtransit.android.commons.provider.common.ProviderConfig;
import org.mtransit.android.commons.provider.common.ProviderConfigContract;
import org.mtransit.android.commons.provider.status.StatusProvider;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.commons.CleanUtils;
import org.mtransit.commons.CollectionUtils;
import org.mtransit.commons.FeatureFlags;
import org.mtransit.commons.SourceUtils;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

// DO NOT MOVE: referenced in modules AndroidManifest.xml
@SuppressLint("Registered")
public class CleverDevicesProvider extends MTContentProvider implements ConfigurableProvider, StatusProviderContract {

	private static final String LOG_TAG = CleverDevicesProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	@NonNull
	@Override
	public String getType() {
		return ProviderConfig.TYPE_CLEVER_DEVICES;
	}

	@NonNull
	private static UriMatcher getNewUriMatcher(@NonNull String authority) {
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
	private volatile CleverDevicesConfig config = null;

	@Override
	public void configureProviderConfig(@NonNull ProviderConfig config) {
		validateProviderConfig(this.importedProviderConfig, config);
		this.config = CleverDevicesConfig.fromProviderConfig(config);
		this.importedProviderConfig = config;
	}

	@NonNull
	public CleverDevicesConfig getConfig() {
		CleverDevicesConfig config = this.config;
		if (config == null) {
			config = CleverDevicesConfig.fromResources(requireContextCompat());
			this.config = config;
		}
		return config;
	}

	@Nullable
	public CleverDevicesConfig getImportedConfig() {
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
		return CleverDevicesConfig.toProviderConfig(
				getConfig(),
				getAUTHORITY(context),
				context.getString(R.string.clever_devices_status_for_poi_authority)
		);
	}

	@Override
	public synchronized void closeConfiguredRuntime() {
		final CleverDevicesDbHelper dbHelper = this.dbHelper;
		if (dbHelper != null) {
			dbHelper.close();
		}
		this.dbHelper = null;
	}

	@Nullable
	private UriMatcher uriMatcher = null;

	/**
	 * Override if multiple {@link CleverDevicesProvider} implementations in same app.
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
	 * Override if multiple {@link CleverDevicesProvider} implementations in same app.
	 */
	@NonNull
	private String getAUTHORITY(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		if (imported != null) {
			return imported.getAuthority();
		}
		if (authority == null) {
			authority = context.getResources().getString(R.string.clever_devices_authority);
		}
		return authority;
	}

	@Nullable
	private Uri authorityUri = null;

	/**
	 * Override if multiple {@link CleverDevicesProvider} implementations in same app.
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
			MTLog.w(this, "getCachedStatus() > Can't find new schedule w/o schedule filter!");
			return null;
		}
		ScheduleStatusFilter scheduleStatusFilter = (ScheduleStatusFilter) statusFilter;
		RouteDirectionStop rds = scheduleStatusFilter.getRouteDirectionStop();
		if (TextUtils.isEmpty(rds.getStop().getCode())) {
			return null;
		}
		String uuid = getAgencyRouteStopTargetUUID(rds);
		POIStatus cachedStatus = StatusProvider.getCachedStatusS(this, uuid);
		if (cachedStatus != null) {
			cachedStatus.setTargetUUID(rds.getUUID()); // target RDS UUID instead of custom Clever Devices tags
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
	private static String getAgencyRouteStopTargetUUID(@NonNull RouteDirectionStop rds) {
		return rds.getUUID();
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
		return CleverDevicesDbHelper.T_CLEVER_DEVICES_STATUS;
	}

	@Override
	public int getStatusType() {
		return POI.ITEM_STATUS_TYPE_SCHEDULE;
	}

	@Nullable
	@Override
	public POIStatus getNewStatus(@NonNull StatusProviderContract.Filter statusFilter) {
		if (!(statusFilter instanceof ScheduleStatusFilter)) {
			MTLog.w(this, "getNewStatus() > Can't find new schedule w/o schedule filter!");
			return null;
		}
		ScheduleStatusFilter scheduleStatusFilter = (ScheduleStatusFilter) statusFilter;
		RouteDirectionStop rds = scheduleStatusFilter.getRouteDirectionStop();
		if (TextUtils.isEmpty(rds.getStop().getCode())) {
			return null;
		}
		loadRealTimeStatusFromWWW(rds);
		return getCachedStatus(statusFilter);
	}

	private String getRealTimeStatusUrlString(@NonNull RouteDirectionStop rds) {
		if (TextUtils.isEmpty(rds.getStop().getCode())) {
			MTLog.w(LOG_TAG, "Can't create real-time status URL (no stop code) for %s", rds);
			return null;
		}
		return String.format(getConfig().getStatusUrl(), rds.getRoute().getShortName(), rds.getStop().getCode());
	}

	private void loadRealTimeStatusFromWWW(@NonNull RouteDirectionStop rds) {
		try {
			String urlString = getRealTimeStatusUrlString(rds);
			if (TextUtils.isEmpty(urlString)) {
				return;
			}
			MTLog.i(this, "Loading from '%s'...", urlString);
			String sourceLabel = SourceUtils.getSourceLabel(urlString);
			URL url = new URL(urlString);
			URLConnection urlc = url.openConnection();
			NetworkUtils.setupUrlConnection(urlc);
			HttpURLConnection httpUrlConnection = (HttpURLConnection) urlc;
			switch (httpUrlConnection.getResponseCode()) {
			case HttpURLConnection.HTTP_OK:
				long newLastUpdateInMs = TimeUtils.currentTimeMillis();
				SAXParserFactory spf = SAXParserFactory.newInstance();
				SAXParser sp = spf.newSAXParser();
				XMLReader xr = sp.getXMLReader();
				CleverDevicesPredictionsDataHandler handler = new CleverDevicesPredictionsDataHandler(
						this, newLastUpdateInMs, getConfig().getTimeZoneId(), sourceLabel, rds
				);
				xr.setContentHandler(handler);
				xr.parse(new InputSource(httpUrlConnection.getInputStream()));
				Collection<POIStatus> statuses = handler.getStatuses();
				StatusProvider.deleteCachedStatus(this, Collections.singleton(getAgencyRouteStopTargetUUID(rds)));
				MTLog.i(this, "Loaded %d statuses.", statuses.size());
				for (POIStatus status : statuses) {
					StatusProvider.cacheStatusS(this, status);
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

	@MainThread
	@Override
	public boolean onCreateMT() {
		return true;
	}

	@Nullable
	private CleverDevicesDbHelper dbHelper;

	private int currentDbVersion = -1;

	@NonNull
	private CleverDevicesDbHelper getDBHelper(@NonNull Context context) {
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
	 * Override if multiple {@link CleverDevicesProvider} implementations in same app.
	 */
	public int getCurrentDbVersion() {
		return CleverDevicesDbHelper.getCleverDevicesDbVersion(requireContextCompat());
	}

	/**
	 * Override if multiple {@link CleverDevicesProvider} implementations in same app.
	 */
	@NonNull
	public CleverDevicesDbHelper getNewDbHelper(@NonNull Context context) {
		final ProviderConfig imported = this.importedProviderConfig;
		return new CleverDevicesDbHelper(context.getApplicationContext(),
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

	private static class CleverDevicesPredictionsDataHandler extends MTDefaultHandler {

		private static final String LOG_TAG = CleverDevicesProvider.LOG_TAG + ">" + CleverDevicesPredictionsDataHandler.class.getSimpleName();

		@NonNull
		@Override
		public String getLogTag() {
			return LOG_TAG;
		}

		private static final String STOP = "stop";
		private static final String NO_PREDICTION_MESSAGE = "noPredictionMessage";
		private static final String PRE = "pre";
		private static final String PT = "pt";
		private static final String PU = "pu";
		private static final String FD = "fd";
		private static final String RN = "rn";
		private static final String RD = "rd";
		private static final String V = "v";
		private static final String ZONE = "zone";

		private static final String MINUTES = "MINUTES";
		private static final String DELAYED = "DELAYED"; // 0 minutes (0 minutes in official app)
		private static final String APPROACHING = "APPROACHING"; // 1-0 minutes

		private String currentLocalName = STOP;

		@NonNull
		private final CleverDevicesProvider provider;
		@NonNull
		private final CleverDevicesConfig config;
		private final long lastUpdateInMs;
		@NonNull
		private final String localTimeZoneId;
		@Nullable
		private final String sourceLabel;
		@NonNull
		private final RouteDirectionStop rds;

		@NonNull
		private final StringBuilder currentPt = new StringBuilder();
		@NonNull
		private final StringBuilder currentPu = new StringBuilder();
		@NonNull
		private final StringBuilder currentFd = new StringBuilder();
		@NonNull
		private final ArrayList<Timestamp> currentTimestamps = new ArrayList<>();

		@NonNull
		private final HashSet<POIStatus> statuses = new HashSet<>();

		CleverDevicesPredictionsDataHandler(
				@NonNull CleverDevicesProvider provider,
				long lastUpdateInMs,
				@NonNull String localTimeZoneId,
				@Nullable String sourceLabel,
				@NonNull RouteDirectionStop rds
		) {
			this.provider = provider;
			this.config = provider.getConfig();
			this.lastUpdateInMs = lastUpdateInMs;
			this.localTimeZoneId = localTimeZoneId;
			this.sourceLabel = sourceLabel;
			this.rds = rds;
		}

		@NonNull
		public Collection<POIStatus> getStatuses() {
			return this.statuses;
		}

		@Override
		public void startElement(String uri, String localName, String qName, Attributes attributes) throws SAXException {
			super.startElement(uri, localName, qName, attributes);
			this.currentLocalName = localName;
			if (PRE.equals(this.currentLocalName)) {
				this.currentPt.setLength(0); // reset
				this.currentPu.setLength(0); // reset
				this.currentFd.setLength(0); // reset
			}
		}

		@Override
		public void characters(char[] ch, int start, int length) throws SAXException {
			super.characters(ch, start, length);
			try {
				String string = new String(ch, start, length);
				if (TextUtils.isEmpty(string)) {
					return;
				}
				if (PT.equals(this.currentLocalName)) {
					this.currentPt.append(string);
				} else if (PU.equals(this.currentLocalName)) {
					this.currentPu.append(string);
				} else if (FD.equals(this.currentLocalName)) { //
					this.currentFd.append(string);
				} else if (STOP.equals(this.currentLocalName)) { // ignore
				} else if (PRE.equals(this.currentLocalName)) { // ignore
				} else if (RN.equals(this.currentLocalName)) { // ignore
				} else if (RD.equals(this.currentLocalName)) { // ignore
				} else if (V.equals(this.currentLocalName)) { // ignore
				} else if (ZONE.equals(this.currentLocalName)) { // ignore
				} else if (NO_PREDICTION_MESSAGE.equals(this.currentLocalName)) { // ignore
				} else {
					MTLog.d(this, "characters() > unexpected characters '%s' for '%s'", string.trim(), this.currentLocalName);
				}
			} catch (Exception e) {
				MTLog.w(this, e, "Error while parsing '%s' value '%s, %s, %s'!", this.currentLocalName, ch, start, length);
			}
		}

		private static final long PROVIDER_PRECISION_IN_MS = TimeUnit.SECONDS.toMillis(10L);

		@Override
		public void endElement(String uri, String localName, String qName) throws SAXException {
			super.endElement(uri, localName, qName);
			if (PRE.equals(localName)) {
				int minutes;
				String pu = this.currentPu.toString().trim();
				switch (pu) {
				case APPROACHING:
				case DELAYED:
					minutes = 0;
					break;
				case MINUTES:
					minutes = Integer.parseInt(this.currentPt.toString().trim());
					break;
				default:
					MTLog.d(this, "endElement() > Unexpected PU: %s (skip)", pu);
					return;
				}
				long t = TimeUtils.timeToTheMinuteMillis(this.lastUpdateInMs) + TimeUnit.MINUTES.toMillis(minutes);
				Schedule.Timestamp timestamp = new Schedule.Timestamp(t, this.localTimeZoneId);
				if (!TextUtils.isEmpty(this.currentFd)) {
					timestamp.setHeadsign(Direction.HEADSIGN_TYPE_STRING, cleanTripHeadsign(this.provider.requireContextCompat(), this.currentFd.toString().trim(), rds));
				}
				timestamp.setRealTime(true); // all (1) result(s) are(is) real-time ELSE no result
				timestamp.setAccessible(Accessibility.UNKNOWN); // no info available on website
				this.currentTimestamps.add(timestamp);
			}
			if (STOP.equals(localName)) {
				if (CollectionUtils.getSize(this.currentTimestamps) == 0) {
					MTLog.d(this, "endElement() > No timestamp for %s", this.rds);
					return;
				}
				final Schedule newSchedule = new Schedule(
						null,
						getAgencyRouteStopTargetUUID(this.rds),
						this.lastUpdateInMs,
						this.provider.getStatusMaxValidityInMs(),
						this.lastUpdateInMs,
						PROVIDER_PRECISION_IN_MS,
						false,
						this.localTimeZoneId,
						this.sourceLabel
				);
				newSchedule.setTimestampsAndSort(this.currentTimestamps);
				this.statuses.add(newSchedule);
			}
		}

		private String cleanTripHeadsign(@NonNull Context context, String tripHeadsign, RouteDirectionStop optRDS) {
			try {
				if (this.config.getScheduleHeadSignToLowerCase()) {
					tripHeadsign = tripHeadsign.toLowerCase(Locale.ENGLISH);
				}
				for (int c = 0; c < this.config.getScheduleHeadSignCleanRegex().size(); c++) {
					try {
						tripHeadsign = Pattern.compile(this.config.getScheduleHeadSignCleanRegex().get(c), Pattern.CASE_INSENSITIVE)
								.matcher(tripHeadsign).replaceAll(this.config.getScheduleHeadSignCleanReplacement().get(c));
					} catch (Exception e) {
						MTLog.w(this, e, "Error while cleaning trip head sign %s for %s cleaning configuration!", tripHeadsign, c);
					}
				}
				tripHeadsign = CleanUtils.cleanStreetTypes(tripHeadsign);
				if (optRDS != null) {
					String heading = optRDS.getDirection().getHeading(context);
					tripHeadsign = Pattern.compile("((^|\\W)(" + heading + ")(\\W|$))", Pattern.CASE_INSENSITIVE).matcher(tripHeadsign).replaceAll(" ");
				}
				tripHeadsign = CleanUtils.cleanLabel(Locale.ENGLISH, tripHeadsign);
				return tripHeadsign;
			} catch (Exception e) {
				MTLog.w(this, e, "Error while cleaning trip head sign '%s'!", tripHeadsign);
				return tripHeadsign;
			}
		}
	}

}
