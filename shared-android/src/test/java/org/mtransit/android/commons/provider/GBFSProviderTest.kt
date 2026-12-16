package org.mtransit.android.commons.provider

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class GBFSProviderTest {

    @Test
    fun test_getIntOrBoolean() {
        // int - GBFS v1
        assertEquals(false, JsonPrimitive(0).getIntOrBoolean("key"))
        assertEquals(true, JsonPrimitive(1).getIntOrBoolean("key"))
        assertEquals(null, JsonPrimitive(2).getIntOrBoolean("key"))

        // boolean - GBFS v2
        assertEquals(false, JsonPrimitive(false).getIntOrBoolean("key"))
        assertEquals(true, JsonPrimitive(true).getIntOrBoolean("key"))
        assertEquals(null, JsonPrimitive(null).getIntOrBoolean("key"))
    }

    @Test
    fun test_makeGBFSUrl() {
        assertEquals(
            "https://gbfs.velobixi.com/gbfs/en/station_information.json",
            "https://gbfs.velobixi.com/gbfs/".makeGBFSUrl(STATION_INFORMATION_JSON_FILE)
        )
        assertEquals(
            "https://gbfs.velobixi.com/gbfs/en/station_status.json",
            "https://gbfs.velobixi.com/gbfs/".makeGBFSUrl(STATION_STATUS_JSON_FILE)
        )
        assertEquals(
            "https://gbfs.velobixi.com/gbfs/en/station_status.json",
            "https://gbfs.velobixi.com/gbfs".makeGBFSUrl(STATION_STATUS_JSON_FILE)
        )
        assertEquals(
            "https://gbfs.velobixi.com/gbfs/en/station_status.json",
            "https://gbfs.velobixi.com/gbfs/en/".makeGBFSUrl(STATION_STATUS_JSON_FILE)
        )
        assertEquals(
            "https://gbfs.velobixi.com/gbfs/fr/station_status.json",
            "https://gbfs.velobixi.com/gbfs/fr/".makeGBFSUrl(STATION_STATUS_JSON_FILE)
        )
        assertEquals(
            "https://gbfs.velobixi.com/gbfs/fr/station_status.json",
            "https://gbfs.velobixi.com/gbfs/".makeGBFSUrl(STATION_STATUS_JSON_FILE, lang = "fr")
        )
        assertEquals(
            "https://api.cyclocity.fr/contracts/toulouse/gbfs/v2/station_information.json",
            "https://api.cyclocity.fr/contracts/toulouse/gbfs/v2/gbfs.json".makeGBFSUrl(STATION_INFORMATION_JSON_FILE)
        )
        assertEquals(
            "https://api.cyclocity.fr/contracts/toulouse/gbfs/v2/station_status.json",
            "https://api.cyclocity.fr/contracts/toulouse/gbfs/v2/gbfs.json".makeGBFSUrl(STATION_STATUS_JSON_FILE)
        )
        assertEquals(
            "https://api.cyclocity.fr/contracts/toulouse/gbfs/v2/system_information.json",
            "https://api.cyclocity.fr/contracts/toulouse/gbfs/v2/gbfs.json".makeGBFSUrl("system_information.json")
        )
    }

    @Test
    fun test_toStationIdOrNull() {
        assertEquals(null, null.toStationIdOrNull())
        assertEquals(null, "".toStationIdOrNull())
        assertEquals(null, "   ".toStationIdOrNull())
        assertEquals(0, "0".toStationIdOrNull())
        assertEquals(123, "123".toStationIdOrNull())
        assertEquals(123, " 123 ".toStationIdOrNull())
        assertEquals("station-1".hashCode(), "station-1".toStationIdOrNull())
        assertEquals("station_abc".hashCode(), " station_abc ".toStationIdOrNull())
        assertEquals("99999999999999".hashCode(), "99999999999999".toStationIdOrNull())
    }
}
