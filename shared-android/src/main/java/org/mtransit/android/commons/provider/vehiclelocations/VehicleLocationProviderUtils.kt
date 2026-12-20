package org.mtransit.android.commons.provider.vehiclelocations

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.mtransit.android.commons.LocationUtils
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.data.Area
import org.mtransit.android.commons.data.Area.Companion.toAreaValue
import org.mtransit.android.commons.provider.GTFSProvider

object VehicleLocationProviderUtils : MTLogK.Loggable {

    private val LOG_TAG: String = VehicleLocationProviderUtils::class.java.simpleName

    override fun getLogTag() = LOG_TAG

    private const val MAX_DISTANCE_PCT_ALLOWED = 0.10

    fun vehicleNearbyAgencyLocation(context: Context, vehicleLat: Float, vehicleLng: Float) =
        vehicleNearbyAgencyLocation(
            agencyAreaMinLat = GTFSProvider.getAREA_MIN_LAT(context).toAreaValue(),
            agencyAreaMaxLat = GTFSProvider.getAREA_MAX_LAT(context).toAreaValue(),
            agencyAreaMinLng = GTFSProvider.getAREA_MIN_LNG(context).toAreaValue(),
            agencyAreaMaxLng = GTFSProvider.getAREA_MAX_LNG(context).toAreaValue(),
            vehicleLat = vehicleLat,
            vehicleLng = vehicleLng,
        )

    fun vehicleNearbyAgencyLocation(
        agencyAreaMinLat: Double?,
        agencyAreaMaxLat: Double?,
        agencyAreaMinLng: Double?,
        agencyAreaMaxLng: Double?,
        vehicleLat: Float,
        vehicleLng: Float,
    ) =
        vehicleNearbyAgencyLocation(
            agencyAreaMinLat = agencyAreaMinLat,
            agencyAreaMaxLat = agencyAreaMaxLat,
            agencyAreaMinLng = agencyAreaMinLng,
            agencyAreaMaxLng = agencyAreaMaxLng,
            vehicleLat = vehicleLat.toString().toAreaValue(),
            vehicleLng = vehicleLng.toString().toAreaValue(),
            distanceToInMeters = { startLat: Double, startLng: Double, endLat: Double, endLng: Double ->
                LocationUtils.distanceToInMeters(startLat, startLng, endLat, endLng)
            }
        )

    // Some transit agency RT feeds contain unrelated vehicle that are far away (like Metrolinx...)
    @VisibleForTesting
    internal fun vehicleNearbyAgencyLocation(
        agencyAreaMinLat: Double?,
        agencyAreaMaxLat: Double?,
        agencyAreaMinLng: Double?,
        agencyAreaMaxLng: Double?,
        vehicleLat: Double?,
        vehicleLng: Double?,
        distanceToInMeters: (startLat: Double, startLng: Double, endLat: Double, endLng: Double) -> Float,
    ): Boolean? {
        try {
            if (vehicleLat == null || vehicleLng == null) return null
            if (agencyAreaMaxLat == null || agencyAreaMinLat == null || agencyAreaMaxLng == null || agencyAreaMinLng == null) return null
            val agencyArea = Area(minLat = agencyAreaMinLat, maxLat = agencyAreaMaxLat, minLng = agencyAreaMinLng, maxLng = agencyAreaMaxLng)
            if (agencyArea.isInside(vehicleLat, vehicleLng)) {
                return true
            }
            val (agencyClosestLat, agencyClosestLng) = agencyArea.getNearestLatLng(vehicleLat, vehicleLng)
            val distanceFromAreaInMeters = distanceToInMeters(vehicleLat, vehicleLng, agencyClosestLat, agencyClosestLng)
            val distanceFromAreaMinMax = distanceToInMeters(agencyArea.minLat, agencyArea.minLng, agencyArea.maxLat, agencyArea.maxLng)
            val nearby = distanceFromAreaInMeters <= distanceFromAreaMinMax.times(MAX_DISTANCE_PCT_ALLOWED)
            if (!nearby) {
                MTLogK.w(LOG_TAG, "Vehicle location IGNORED because it's ${distanceFromAreaInMeters.div(1000)} km away from agency area!")
            }
            return nearby
        } catch (e: Exception) {
            MTLogK.w(LOG_TAG, "Error while validating vehicle location is nearby agency area", e)
            return null
        }
    }
}
