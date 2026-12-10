package org.mtransit.android.commons.provider.common

import android.database.MatrixCursor
import androidx.annotation.StringDef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.intellij.lang.annotations.Language
import org.mtransit.android.commons.Constants
import org.mtransit.android.commons.SecureStringUtils

@Serializable
class ProviderConfig private constructor(
    @SerialName("version")
    val schemaVersion: Int,
    @SerialName("type")
    @ProviderType val type: String,
    @SerialName("capabilities")
    val capabilities: Set<@ProviderCapability String>,
    @SerialName("authority")
    val authority: String,
    @SerialName("target_authority")
    val targetAuthority: String,
    @SerialName("capability_targets")
    val capabilityTargets: Map<@ProviderCapability String, String> = emptyMap(), // only to override capability targets defaults
    @SerialName("params")
    val params: JsonObject,
    @SerialName("secrets")
    val encSecrets: Map<String, String> = emptyMap(),
) {

    companion object {
        const val SCHEMA_VERSION = 1 // avoid changing schema version, try to stay backward compatible with old modules

        const val TYPE_GTFS_REAL_TIME = "gtfs_rt" // vehicle locations & service updates (status still from module)
        const val TYPE_GBFS = "gbfs" // POI & status
        const val TYPE_NEXT_BUS = "next_bus" // vehicle locations & service updates (status still from module)
        const val TYPE_ONE_BUS_AWAY = "one_bus_away" // status only
        const val TYPE_CLEVER_DEVICES = "clever_devices" // status only

        const val TYPE_INSTAGRAM = "instagram"
        const val TYPE_RSS = "rss"
        const val TYPE_TWITTER = "twitter"
        const val TYPE_YOUTUBE = "youtube"

        const val TYPE_REGINA_TRANSIT = "regina_transit" // status only
        const val TYPE_RTC_QUEBEC = "rtc_quebec" // service updates (status still from module)
        const val TYPE_STM_INFO_API = "stm_info_api" // service updates (status still from module)
        const val TYPE_WINNIPEG_TRANSIT = "winnipeg_transit" // status & news

        @Target(
            AnnotationTarget.PROPERTY,
            AnnotationTarget.TYPE,
            AnnotationTarget.VALUE_PARAMETER,
        )
        @Retention(AnnotationRetention.SOURCE)
        @StringDef(
            TYPE_GTFS_REAL_TIME,
            TYPE_GBFS,
            TYPE_NEXT_BUS,
            TYPE_ONE_BUS_AWAY,
            TYPE_CLEVER_DEVICES,
            TYPE_INSTAGRAM,
            TYPE_RSS,
            TYPE_TWITTER,
            TYPE_YOUTUBE,
            TYPE_REGINA_TRANSIT,
            TYPE_RTC_QUEBEC,
            TYPE_STM_INFO_API,
            TYPE_WINNIPEG_TRANSIT,
        )
        annotation class ProviderType

        const val CAPABILITY_AGENCY = "agency_provider"
        const val CAPABILITY_POI = "poi_provider"
        const val CAPABILITY_RDS = "rts_provider" // do not change to avoid breaking compat w/ old modules
        const val CAPABILITY_STATUS = "status_provider"
        const val CAPABILITY_SCHEDULE = "schedule_provider"
        const val CAPABILITY_SERVICE_UPDATE = "service_update_provider"
        const val CAPABILITY_VEHICLE_LOCATION = "vehicle_location_provider"
        const val CAPABILITY_NEWS = "news_provider"

        @Target(AnnotationTarget.TYPE, AnnotationTarget.VALUE_PARAMETER)
        @Retention(AnnotationRetention.SOURCE)
        @StringDef(
            CAPABILITY_AGENCY,
            CAPABILITY_POI,
            CAPABILITY_RDS,
            CAPABILITY_STATUS,
            CAPABILITY_SCHEDULE,
            CAPABILITY_SERVICE_UPDATE,
            CAPABILITY_VEHICLE_LOCATION,
            CAPABILITY_NEWS,
        )
        annotation class ProviderCapability

        @JvmStatic
        fun create(
            @ProviderType type: String,
            capabilities: Set<@ProviderCapability String>,
            authority: String,
            targetAuthority: String,
            params: JsonObject,
            capabilityTargets: Map<@ProviderCapability String, String> = emptyMap(), // only to override capability targets defaults
            secrets: Map<String, String> = emptyMap(),
            encoder: (clear: String) -> String? = SecureStringUtils::enc,
        ) = ProviderConfig(
            schemaVersion = SCHEMA_VERSION,
            type = type,
            capabilities = capabilities,
            authority = authority,
            targetAuthority = targetAuthority,
            params = params,
            capabilityTargets = capabilityTargets.filter { (capability, target) ->
                capabilities.contains(capability) && target != targetAuthority // only keep overrides
            },
            encSecrets = secrets.filterValues { it.isNotBlank() }.mapValues {
                @Suppress("RedundantRequireNotNullCall")
                requireNotNull(encoder(it.value)) { "Cannot encode provider config secret" }
            },
        )

        fun validateProviderConfig(imported: ProviderConfig?, config: ProviderConfig, @ProviderType type: String) {
            require(imported == null) { "Provider runtime already configured" }
            require(config.schemaVersion == SCHEMA_VERSION) { "Unsupported provider config version" }
            require(config.type == type) { "Unsupported provider config type" }
            require(config.capabilities.isNotEmpty()) { "Missing provider config capabilities" }
        }

        private val AUTHORITY_PREFIX = "^(org\\.mtransit\\.android\\.)".toRegex()

        @Suppress("SpellCheckingInspection")
        @Language("RegExp")
        private val PROVIDER_AUTHORITIES_SUFFIX = listOf(
            "(news\\.(rss|twitter|youtube|instagram))",

            "(gtfs(\\.realtime)?)",
            "(bike)",

            "(clever_devices)",
            "(nextbus)",
            "(oba)",

            "(transitlive_com)",
            "(rtcquebec)",
            "(stminfoapi)",
            "(winnipeg_transit)",
        )

        @Language("RegExp")
        private val PROVIDER_AUTHORITIES_SUFFIX_PREFIX = "(^|\\.)"

        private val AUTHORITY_DEBUG = "(debug\\.)".toRegex()
        private val AUTHORITY_SUFFIX = PROVIDER_AUTHORITIES_SUFFIX
            .joinToString(separator = "|", prefix = "$PROVIDER_AUTHORITIES_SUFFIX_PREFIX(", postfix = ")?$", limit = -1, truncated = "")
            .toRegex()

        private val AUTHORITY_CLEAN = "\\.".toRegex()

        fun authorityToStoragePrefix(authority: String) =
            authority
                .replaceFirst(AUTHORITY_PREFIX, "")
                .let {
                    if (Constants.IS_DEBUG_BUILD) {
                        it.replaceFirst(AUTHORITY_DEBUG, "")
                    } else {
                        it
                    }
                }
                .replaceFirst(AUTHORITY_SUFFIX, "")
                .replace(AUTHORITY_CLEAN, "_")

        fun String.toConfig() = sharedJson.decodeFromString<ProviderConfig>(this)
    }

    init {
        require(authority.isNotBlank()) { "Missing provider config authority" }
        require(type.isNotBlank()) { "Missing provider config type" }
        require(encSecrets.values.none { it.isBlank() }) { "Empty encoded provider config secret" }
        require(capabilities.isNotEmpty()) { "Missing provider config capabilities" }
        require(capabilityTargets.values.none { it.isBlank() }) { "Empty provider config capability target" }
    }

    fun toJson() = sharedJson.encodeToString(this)

    fun targetAuthorityFor(@ProviderCapability capability: String) = capabilityTargets[capability]
        ?: targetAuthority.takeIf { capabilities.contains(capability) }

    fun toCursor(): MatrixCursor = MatrixCursor(arrayOf(ProviderConfigContract.COLUMN_JSON), 1).apply {
        addRow(arrayOf(toJson()))
    }

    override fun toString() = "ProviderConfig(schemaVersion=$schemaVersion, type=$type, authority=$authority)"

    val authorityStoragePrefix by lazy { authorityToStoragePrefix(this.authority) }
}
