package org.mtransit.android.commons.provider.gtfs;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.PreferenceUtils;
import org.mtransit.android.commons.R;
import org.mtransit.android.commons.TimeUtils;
import org.mtransit.android.commons.provider.GTFSProvider;
import org.mtransit.android.commons.receiver.DataChange;

public class GTFSCurrentNextProvider implements MTLog.Loggable {

	private static final String LOG_TAG = GTFSCurrentNextProvider.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	// private static final boolean USE_CURRENT_SCHEDULE_EVEN_WHEN_NEXT_SCHEDULE_EXIST = false;
	private static final boolean USE_CURRENT_SCHEDULE_EVEN_WHEN_NEXT_SCHEDULE_EXIST = true;

	@Nullable
	private static Integer nextFirstDepartureInSec = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	private static Integer getNEXT_FIRST_DEPARTURE_IN_SEC(@NonNull Context context) {
		if (nextFirstDepartureInSec == null) {
			nextFirstDepartureInSec = context.getResources().getInteger(R.integer.next_gtfs_rts_first_departure_in_sec); // do not change to avoid breaking compat w/ old modules
		}
		return nextFirstDepartureInSec;
	}

	@Nullable
	private static Integer nextLastDepartureInSec = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	private static Integer getNEXT_LAST_DEPARTURE_IN_SEC(@NonNull Context context) {
		if (nextLastDepartureInSec == null) {
			nextLastDepartureInSec = context.getResources().getInteger(R.integer.next_gtfs_rts_last_departure_in_sec); // do not change to avoid breaking compat w/ old modules
		}
		return nextLastDepartureInSec;
	}

	@Nullable
	private static Integer currentFirstDepartureInSec = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	private static Integer getCURRENT_FIRST_DEPARTURE_IN_SEC(@NonNull Context context) {
		if (currentFirstDepartureInSec == null) {
			currentFirstDepartureInSec = context.getResources().getInteger(R.integer.current_gtfs_rts_first_departure_in_sec); // do not change to avoid breaking compat w/ old modules
		}
		return currentFirstDepartureInSec;
	}

	@Nullable
	private static Integer currentLastDepartureInSec = null;

	/**
	 * Override if multiple {@link GTFSProvider} implementations in same app.
	 */
	@NonNull
	private static Integer getCURRENT_LAST_DEPARTURE_IN_SEC(@NonNull Context context) {
		if (currentLastDepartureInSec == null) {
			currentLastDepartureInSec = context.getResources().getInteger(R.integer.current_gtfs_rts_last_departure_in_sec); // do not change to avoid breaking compat w/ old modules
		}
		return currentLastDepartureInSec;
	}

	@Nullable
	private static String currentNextData = null;

	private static final String PREF_KEY_CURRENT_NEXT_DATA = "pGTFSCurrentNextData";

	private static final String CURRENT_NEXT_DATA_UNKNOWN = "unknown";
	private static final String CURRENT_NEXT_DATA_CURRENT = "current";
	private static final String CURRENT_NEXT_DATA_NEXT = "next";
	private static final String CURRENT_NEXT_DATA_DEFAULT = CURRENT_NEXT_DATA_UNKNOWN;

	@NonNull
	private static String getCurrentNextData(@NonNull Context context) {
		if (currentNextData == null) {
			currentNextData = PreferenceUtils.getPrefLcl(context).getString(PREF_KEY_CURRENT_NEXT_DATA, CURRENT_NEXT_DATA_DEFAULT);
		}
		return currentNextData;
	}

	private static void setCurrentNextData(@NonNull Context context, @NonNull String newCurrentNextData) {
		if (newCurrentNextData.equals(currentNextData)) return; // skip (same value)
		currentNextData = newCurrentNextData;
		PreferenceUtils.getPrefLcl(context).edit().putString(PREF_KEY_CURRENT_NEXT_DATA, currentNextData).apply();
	}

	public static boolean isNextData(@NonNull Context context) {
		checkForNextData(context);
		return CURRENT_NEXT_DATA_NEXT.equals(getCurrentNextData(context));
	}

	public static boolean isNextDataWithoutCheck(@NonNull Context context) {
		final String current = getCurrentNextData(context);
		if (CURRENT_NEXT_DATA_UNKNOWN.equals(current)) {
			return hasNextData(context) //
					&& getCURRENT_LAST_DEPARTURE_IN_SEC(context) < TimeUtils.currentTimeSec();
		}
		return CURRENT_NEXT_DATA_NEXT.equals(current);
	}

	@VisibleForTesting
	static void resetForTesting() {
		nextFirstDepartureInSec = null;
		nextLastDepartureInSec = null;
		currentFirstDepartureInSec = null;
		currentLastDepartureInSec = null;
		currentNextData = null;
	}

	public static void checkForNextData(@NonNull Context context) {
		final String oldCurrentNextData = getCurrentNextData(context);
		final int now = TimeUtils.currentTimeSec();
		boolean isNextData = hasNextData(context) //
				&& getCURRENT_LAST_DEPARTURE_IN_SEC(context) < now; // now AFTER current last departure
		// FIXME in GTFS specification, NEXT schedule overrides any previously uploaded CURRENT schedule
		final String newCurrentNextData = isNextData ? CURRENT_NEXT_DATA_NEXT : CURRENT_NEXT_DATA_CURRENT;
		if (CURRENT_NEXT_DATA_UNKNOWN.equals(oldCurrentNextData)) {
			MTLog.i(LOG_TAG, "Data: '%s' > '%s' #CurrentNext", oldCurrentNextData, newCurrentNextData);
			setCurrentNextData(context, newCurrentNextData); // 1st
		} else if (!newCurrentNextData.equals(oldCurrentNextData)) {
			MTLog.i(LOG_TAG, "Data: '%s' > '%s' #CurrentNext", oldCurrentNextData, newCurrentNextData);
			setCurrentNextData(context, newCurrentNextData); // 1st
			//noinspection ConstantConditions
			if (CURRENT_NEXT_DATA_CURRENT.equals(oldCurrentNextData) //
					&& CURRENT_NEXT_DATA_NEXT.equals(newCurrentNextData)) { // Current => Next
				broadcastNextDataChange(context); // 2nd
			} // ELSE DO NOTHING (DB version changed)
		}
	}

	private static void broadcastNextDataChange(@NonNull Context context) {
		MTLog.i(LOG_TAG, "Data: triggering switch to '%s'. #CurrentNext", getCurrentNextData(context));
		GTFSProvider.onCurrentNextDataChange(context);
		GTFSStatusProvider.onCurrentNextDataChange();
		DataChange.broadcastDataChange(context, GTFSProvider.getAUTHORITY(context), context.getPackageName(), true);
	}

	static int getLAST_DEPARTURE_IN_SEC(@NonNull Context context) {
		if (USE_CURRENT_SCHEDULE_EVEN_WHEN_NEXT_SCHEDULE_EXIST) {
			if (isNextData(context)) {
				return getNEXT_LAST_DEPARTURE_IN_SEC(context);
			} else {
				return getCURRENT_LAST_DEPARTURE_IN_SEC(context);
			}
		} else {
			return getLAST_LAST_DEPARTURE_IN_SEC(context);
		}
	}

	public static int getLAST_LAST_DEPARTURE_IN_SEC(@NonNull Context context) {
		final int nextLastDepartureInSec = getNEXT_LAST_DEPARTURE_IN_SEC(context);
		if (nextLastDepartureInSec > 0) {
			return nextLastDepartureInSec;
		}
		return getCURRENT_LAST_DEPARTURE_IN_SEC(context);
	}

	private static boolean hasNextData(@NonNull Context context) {
		return getNEXT_FIRST_DEPARTURE_IN_SEC(context) > 0 && getNEXT_LAST_DEPARTURE_IN_SEC(context) > 0;
	}

	public static boolean hasCurrentData(@NonNull Context context) {
		return getCURRENT_FIRST_DEPARTURE_IN_SEC(context) > 0 && getCURRENT_LAST_DEPARTURE_IN_SEC(context) > 0;
	}
}
