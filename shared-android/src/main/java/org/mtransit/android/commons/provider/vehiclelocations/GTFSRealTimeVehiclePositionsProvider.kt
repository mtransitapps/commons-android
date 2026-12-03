package org.mtransit.android.commons.provider.vehiclelocations

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.google.transit.realtime.headerOrNull
import org.mtransit.android.commons.Constants
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.SecurityUtils
import org.mtransit.android.commons.TimeUtils
import org.mtransit.android.commons.provider.GTFSRealTimeProvider
import org.mtransit.android.commons.provider.GTFSRealTimeProvider.ALLOW_IGNORE_TRIP_DESCRIPTOR_DIRECTION_ID
import org.mtransit.android.commons.provider.GTFSRealTimeProvider.getAgencyRouteDirectionTagTargetUUID
import org.mtransit.android.commons.provider.GTFSRealTimeProvider.getAgencyRouteTagTargetUUID
import org.mtransit.android.commons.provider.GTFSRealTimeProvider.getAgencyTagTargetUUID
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optBearing
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optDirectionIdValid
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optId
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optLabel
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optLatitude
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optLongitude
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optPosition
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optSpeed
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optTimestamp
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optTimestampMs
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optTrip
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optTripIdNotEmpty
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.optVehicle
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.sortVehicles
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.toStringExt
import org.mtransit.android.commons.provider.gtfs.GtfsRealtimeExt.toVehicles
import org.mtransit.android.commons.provider.gtfs.getTargetUUIDs
import org.mtransit.android.commons.provider.gtfs.getTripIds
import org.mtransit.android.commons.provider.gtfs.ignoreDirection
import org.mtransit.android.commons.provider.gtfs.makeRequest
import org.mtransit.android.commons.provider.gtfs.parseRouteId
import org.mtransit.android.commons.provider.gtfs.parseTripId
import org.mtransit.android.commons.provider.gtfs.setTripIdsOutOfSync
import org.mtransit.android.commons.provider.gtfs.storage
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProvider.Companion.getCachedVehicleLocationsS
import org.mtransit.android.commons.provider.vehiclelocations.VehicleLocationProviderUtils.vehicleNearbyAgencyLocation
import org.mtransit.android.commons.provider.vehiclelocations.model.VehicleLocation
import org.mtransit.android.commons.secsToInstant
import org.mtransit.android.commons.toDateTimeLog
import org.mtransit.android.commons.toDurationLog
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds
import com.google.transit.realtime.GtfsRealtime.FeedMessage as GFeedMessage
import com.google.transit.realtime.GtfsRealtime.TripDescriptor.ScheduleRelationship as GTDScheduleRelationship
import com.google.transit.realtime.GtfsRealtime.VehiclePosition as GVehiclePosition

object GTFSRealTimeVehiclePositionsProvider : MTLogK.Loggable {

    internal val LOG_TAG: String = GTFSRealTimeVehiclePositionsProvider::class.java.simpleName

    override fun getLogTag() = LOG_TAG

    @JvmStatic
    fun Long.adaptForCachedAPI(provider: GTFSRealTimeProvider) =
        if (provider.context?.let { provider.getAGENCY_VEHICLE_POSITIONS_URL_CACHED(it) }?.isNotBlank() == true) {
            this * 2L // fewer calls to Cached API $$
        } else {
            this
        }

    private fun GTFSRealTimeProvider.getTripIdOutOfSync() = vehicleLocationTripIdsOutOfSync
        ?: storage.getVehicleLocationTripIdsOutOfSync(default = false).also {
            vehicleLocationTripIdsOutOfSync = it
        }

    private const val INCLUDE_AGENCY_TAG = true // some transit agencies only use the trip IDs to target #TransitWindsor

    @JvmStatic
    fun GTFSRealTimeProvider.getCached(filter: VehicleLocationProviderContract.Filter) =
        getCached(
            filter,
            tripIdsOutOfSync = getTripIdOutOfSync(),
            getTripIds = { authority, routeId, directionId ->
                context?.getTripIds(authority, routeId, directionId)
            },
            getCachedVehicleLocations = { targetUUIDs, tripIds ->
                getCachedVehicleLocationsS(targetUUIDs, tripIds)
            }
        )

    @VisibleForTesting
    internal fun GTFSRealTimeProvider.getCached(
        filter: VehicleLocationProviderContract.Filter,
        tripIdsOutOfSync: Boolean?,
        getTripIds: (authority: String, routeId: Long, directionId: Long?) -> Set<String>?,
        getCachedVehicleLocations: (targetUUIDs: Collection<String>, tripIds: Set<String>?) -> List<VehicleLocation>?,
    ): List<VehicleLocation>? {
        val tripIdsOutOfSync = tripIdsOutOfSync == true
        @Suppress("SimplifyBooleanWithConstants")
        return filter.getTargetUUIDs(this, includeAgencyTag = INCLUDE_AGENCY_TAG && !tripIdsOutOfSync)
            ?.let { targetUUIDs ->
                val tripIds = if (tripIdsOutOfSync) {
                    null
                } else {
                    filter.targetAuthority?.let { targetAuthority ->
                        filter.routeId?.let { routeId ->
                            getTripIds(targetAuthority, routeId, filter.directionId)
                        }
                    }
                }
                targetUUIDs to tripIds?.takeIf { it.isNotEmpty() } // no trip IDS == fallback to primary target UUID only
            }?.let { (targetUUIDs, tripIds) ->
                getCached(targetUUIDs, tripIds, getCachedVehicleLocations)
            }
    }

    private fun getCached(
        targetUUIDs: Map<String, String>,
        tripIds: Set<String>?,
        getCachedVehicleLocations: (targetUUIDs: Collection<String>, tripIds: Set<String>?) -> List<VehicleLocation>?,
    ) = buildList {
        getCachedVehicleLocations(targetUUIDs.keys, tripIds)?.takeIf { it.isNotEmpty() }
            ?.let {
                addAll(it)
            }
    }.map { it.copy(targetUUID = targetUUIDs[it.targetUUID] ?: it.targetUUID) }

    @JvmStatic
    fun GTFSRealTimeProvider.getNew(filter: VehicleLocationProviderContract.Filter): List<VehicleLocation>? {
        updateAgencyDataIfRequired(filter.isInFocusOrDefault)
        return getCached(filter)
    }

    private fun GTFSRealTimeProvider.updateAgencyDataIfRequired(inFocus: Boolean) {
        var inFocus = inFocus
        val lastUpdateInMs = storage.getVehicleLocationLastUpdateMs(0L)
        val lastUpdateCode = storage.getVehicleLocationLastUpdateCode(-1).takeIf { it >= 0 }
        if (lastUpdateCode != null && lastUpdateCode != HttpURLConnection.HTTP_OK) {
            inFocus = true // force earlier retry if last fetch returned HTTP error
        }
        val minUpdateMs = min(vehicleLocationMaxValidityInMs, getVehicleLocationValidityInMs(inFocus))
        val nowInMs = TimeUtils.currentTimeMillis()
        if (lastUpdateInMs + minUpdateMs > nowInMs) {
            return
        }
        updateAgencyDataIfRequiredSync(lastUpdateInMs, inFocus)
    }

    private fun GTFSRealTimeProvider.updateAgencyDataIfRequiredSync(lastUpdateInMs: Long, inFocus: Boolean) {
        synchronized(vehicleLocationUpdateLock) {
            if (storage.getVehicleLocationLastUpdateMs(0L) > lastUpdateInMs) return // too late, another thread already updated
            val nowInMs = TimeUtils.currentTimeMillis()
            var deleteAllRequired = false
            if (lastUpdateInMs + vehicleLocationMaxValidityInMs < nowInMs) {
                deleteAllRequired = true // too old to display
            }
            val minUpdateMs = min(vehicleLocationMaxValidityInMs, getVehicleLocationValidityInMs(inFocus))
            if (deleteAllRequired || lastUpdateInMs + minUpdateMs < nowInMs) {
                updateAllAgencyDataFromWWW(deleteAllRequired) // try to update
            }
        }
    }

    private fun GTFSRealTimeProvider.updateAllAgencyDataFromWWW(deleteAllRequired: Boolean) {
        var deleteAllDone = false
        if (deleteAllRequired) {
            deleteAllCachedVehicleLocations()
            deleteAllDone = true
        }
        val newVehicleLocations = loadAgencyDataFromWWW()
        if (newVehicleLocations != null) { // empty is OK
            if (!deleteAllDone) {
                deleteAllCachedVehicleLocations()
            }
            cacheVehicleLocations(newVehicleLocations)
        } // else keep whatever we have until max validity reached
    }

    // Best practices: 90 seconds
    // https://gtfs.org/documentation/realtime/realtime-best-practices/#feed-publishing-general-practices
    // Montréal-based competitor: 3 minutes
    private val VEHICLE_POSITIONS_MAX_AGE_MS = 90.times(2).seconds.inWholeMilliseconds

    private fun GTFSRealTimeProvider.loadAgencyDataFromWWW(): List<VehicleLocation>? {
        try {
            val context = requireContextCompat()
            val urlRequest = makeRequest(
                loggable = this@GTFSRealTimeVehiclePositionsProvider,
                context = context,
                urlCachedString = getAGENCY_VEHICLE_POSITIONS_URL_CACHED(context),
                getUrlString = { token -> getAgencyVehiclePositionsUrlString(token) }
            ) ?: return null
            getOkHttpClient(context).newCall(urlRequest).execute().use { response ->
                storage.saveVehicleLocationLastUpdateCode(response.code)
                storage.saveVehicleLocationLastUpdateMs(TimeUtils.currentTimeMillis())
                when (response.code) {
                    HttpURLConnection.HTTP_OK -> {
                        val newLastUpdateInMs = TimeUtils.currentTimeMillis()
                        val vehicleLocations = mutableListOf<VehicleLocation>()
                        try {
                            val gFeedMessage = GFeedMessage.parseFrom(response.body.bytes())
                            val feedTimestampMs = gFeedMessage.headerOrNull?.optTimestampMs
                            val outdated = feedTimestampMs?.let {
                                it + VEHICLE_POSITIONS_MAX_AGE_MS < newLastUpdateInMs
                            } == true
                            if (outdated) {
                                MTLogK.w(LOG_TAG, "loadAgencyDataFromWWW() > IGNORE cached feed (too old: ${feedTimestampMs.toDateTimeLog()})")
                            }
                            val gVehiclePositions = gFeedMessage.takeIf { !outdated }?.entityList?.toVehicles().orEmpty()
                            if (Constants.DEBUG) {
                                MTLogK.d(LOG_TAG, "loadAgencyDataFromWWW() > GTFS vehicles[${gVehiclePositions.size}]: ")
                            }
                            val ignoreDirection = ignoreDirection
                            for (gVehiclePosition in gVehiclePositions.sortVehicles()) {
                                if (Constants.DEBUG) {
                                    MTLogK.d(LOG_TAG, "loadAgencyDataFromWWW() > GTFS - ${gVehiclePosition.toStringExt()}.")
                                }
                                processVehiclePositions(context, newLastUpdateInMs, gVehiclePosition, ignoreDirection)
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let {
                                        vehicleLocations.addAll(it)
                                    }
                            }
                        } catch (e: Exception) {
                            MTLogK.w(LOG_TAG, "loadAgencyDataFromWWW() > error while parsing GTFS Real Time data!", e)
                        }
                        MTLogK.i(LOG_TAG, "Found ${vehicleLocations.size} vehicle locations.")
                        if (Constants.DEBUG) {
                            for (vehicleLocation in vehicleLocations) {
                                MTLogK.d(LOG_TAG, "loadAgencyDataFromWWW() > - new ${vehicleLocation.toStringShort()}.")
                            }
                        }
                        setTripIdsOutOfSync(vehicleLocations)
                        return vehicleLocations
                    }

                    else -> {
                        MTLogK.w(LOG_TAG, "ERROR: HTTP URL-Connection Response Code ${response.code} (Message: ${response.message})")
                        return null
                    }
                }
            }
        } catch (sslhe: SSLHandshakeException) {
            MTLogK.w(LOG_TAG, "SSL error!", sslhe)
            SecurityUtils.logCertPathValidatorException(sslhe)
            storage.saveVehicleLocationLastUpdateCode(567) // SSL certificate not trusted (on this device)
            storage.saveVehicleLocationLastUpdateMs(TimeUtils.currentTimeMillis())
            return null
        } catch (iioe: InterruptedIOException) {
            MTLogK.w(LOG_TAG, "Connection timeout!", iioe)
            storage.saveVehicleLocationLastUpdateCode(567)
            storage.saveVehicleLocationLastUpdateMs(TimeUtils.currentTimeMillis())
            return null
        } catch (uhe: UnknownHostException) {
            if (MTLogK.isLoggable(android.util.Log.DEBUG)) {
                MTLogK.w(LOG_TAG, "No Internet Connection!", uhe)
            } else {
                MTLogK.w(LOG_TAG, "No Internet Connection!")
            }
            storage.saveVehicleLocationLastUpdateCode(567)
            storage.saveVehicleLocationLastUpdateMs(TimeUtils.currentTimeMillis())
            return null
        } catch (se: SocketException) {
            MTLogK.w(LOG_TAG, "No Internet Connection!", se)
            storage.saveVehicleLocationLastUpdateCode(567)
            storage.saveVehicleLocationLastUpdateMs(TimeUtils.currentTimeMillis())
            return null
        } catch (ioe: IOException) {
            MTLogK.w(LOG_TAG, "I/O error!", ioe)
            storage.saveVehicleLocationLastUpdateCode(567)
            storage.saveVehicleLocationLastUpdateMs(TimeUtils.currentTimeMillis())
            return null
        } catch (e: Exception) { // Unknown error
            MTLogK.e(LOG_TAG, "INTERNAL ERROR: Unknown Exception", e)
            return null
        }
    }

    private fun GTFSRealTimeProvider.setTripIdsOutOfSync(vehicleLocations: Iterable<VehicleLocation>) {
        setTripIdsOutOfSync(
            getOneTripId = { vehicleLocations.firstOrNull { it.targetTripId != null }?.targetTripId },
            saveTripIdsOutOfSync = { tripIdsOutOfSync ->
                if (tripIdsOutOfSync) {
                    MTLogK.w(LOG_TAG, "Trip IDs out of sync!")
                }
                storage.saveVehicleLocationTripIdsOutOfSync(tripIdsOutOfSync)
                vehicleLocationTripIdsOutOfSync = tripIdsOutOfSync
            }
        )
    }

    private fun GTFSRealTimeProvider.processVehiclePositions(
        context: Context,
        lastUpdateInMs: Long,
        gVehiclePosition: GVehiclePosition,
        ignoreDirection: Boolean,
    ): Set<VehicleLocation>? {
        val vehicleLat = gVehiclePosition.optPosition?.optLatitude ?: return null
        val vehicleLng = gVehiclePosition.optPosition?.optLongitude ?: return null
        gVehiclePosition.optTimestampMs?.let { vpTimestamp ->
            if (vpTimestamp + VEHICLE_POSITIONS_MAX_AGE_MS < lastUpdateInMs) {
                MTLogK.d(LOG_TAG, "processVehiclePositions() > IGNORE ${(lastUpdateInMs - vpTimestamp).toDurationLog()} old: ${gVehiclePosition.toStringExt()}")
                return null
            }
        }
        val importedConfig = importedConfig
        val nearbyAgencyLocation = if (importedConfig != null) {
            vehicleNearbyAgencyLocation(
                agencyAreaMinLat = importedConfig.areaMinLat,
                agencyAreaMaxLat = importedConfig.areaMaxLat,
                agencyAreaMinLng = importedConfig.areaMinLng,
                agencyAreaMaxLng = importedConfig.areaMaxLng,
                vehicleLat = vehicleLat,
                vehicleLng = vehicleLng,
            )
        } else {
            vehicleNearbyAgencyLocation(context, vehicleLat, vehicleLng)
        }
        if (nearbyAgencyLocation == false) return null
        val targetUUIDs = parseProviderTargetUUID(gVehiclePosition, ignoreDirection)?.takeIf { it.isNotBlank() } ?: return null
        return setOf(
            VehicleLocation(
                authority = this.authority,
                targetUUID = targetUUIDs,
                targetTripId = gVehiclePosition.optTrip?.let { parseTripId(it) },
                lastUpdateInMs = lastUpdateInMs,
                maxValidityInMs = this@processVehiclePositions.vehicleLocationMaxValidityInMs,
                //
                vehicleId = gVehiclePosition.optVehicle?.optId,
                vehicleLabel = gVehiclePosition.optVehicle?.optLabel,
                reportTimestamp = gVehiclePosition.optTimestamp?.secsToInstant(),
                latitude = vehicleLat,
                longitude = vehicleLng,
                bearingDegrees = gVehiclePosition.optPosition?.optBearing?.toInt(), // in degrees
                speedMetersPerSecond = gVehiclePosition.optPosition?.optSpeed?.toInt(), // in meters per second
            )
        )
    }

    @VisibleForTesting
    internal fun GTFSRealTimeProvider.parseProviderTargetUUID(gVehiclePosition: GVehiclePosition, ignoreDirection: Boolean): String? {
        val gTripDescriptor = gVehiclePosition.optTrip ?: return null
        if (gTripDescriptor.hasModifiedTrip()) {
            MTLogK.d(LOG_TAG, "parseTargetUUID() > unhandled modified trip: ${gTripDescriptor.toStringExt()}")
        }
        if (gTripDescriptor.hasStartTime() || gTripDescriptor.hasStartDate()) {
            MTLogK.d(LOG_TAG, "parseTargetUUID() > unhandled start date & time: ${gTripDescriptor.toStringExt()}")
        }
        @Suppress("DEPRECATION")
        when (gTripDescriptor.scheduleRelationship) {
            GTDScheduleRelationship.SCHEDULED -> {} // handled

            GTDScheduleRelationship.ADDED,
            GTDScheduleRelationship.UNSCHEDULED,
            GTDScheduleRelationship.CANCELED,
            GTDScheduleRelationship.REPLACEMENT,
            GTDScheduleRelationship.DUPLICATED,
            GTDScheduleRelationship.DELETED,
            GTDScheduleRelationship.NEW,
                -> MTLogK.d(LOG_TAG, "parseTargetUUID() > unhandled schedule relationship: ${gTripDescriptor.scheduleRelationship}")
        }
        parseRouteId(gTripDescriptor)?.let { routeId ->
            @Suppress("SimplifyBooleanWithConstants")
            if (!ALLOW_IGNORE_TRIP_DESCRIPTOR_DIRECTION_ID || gTripDescriptor.optTripIdNotEmpty == null) {
                gTripDescriptor.optDirectionIdValid?.takeIf { !ignoreDirection }?.let { directionId ->
                    return getAgencyRouteDirectionTagTargetUUID(agencyTag, routeId, directionId)
                }
            }
            return getAgencyRouteTagTargetUUID(agencyTag, routeId)
        }
        return getAgencyTagTargetUUID(agencyTag)
    }
}
