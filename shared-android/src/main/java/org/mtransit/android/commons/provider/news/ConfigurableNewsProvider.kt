package org.mtransit.android.commons.provider.news

import android.content.UriMatcher
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.collection.ArrayMap
import org.mtransit.android.commons.provider.common.ContentProviderConstants
import org.mtransit.android.commons.provider.common.ProviderConfig
import org.mtransit.android.commons.provider.common.ProviderConfigContract
import org.mtransit.commons.FeatureFlags

abstract class ConfigurableNewsProvider : NewsProvider() {

    @Volatile
    protected var importedProviderConfig: ProviderConfig? = null
        private set

    private val uriMatcher: UriMatcher by lazy {
        val imported = importedProviderConfig
        val newUriMatcher = if (imported == null) {
            getNewUriMatcher(authority)
        } else {
            getNewImportedUriMatcher(authority, imported)
        }
        @Suppress("SimplifyBooleanWithConstants")
        if (FeatureFlags.F_EXPORT_PROVIDER_CONFIG || imported != null) {
            ProviderConfigContract.append(newUriMatcher, authority)
        }
        newUriMatcher
    }

    private fun getNewImportedUriMatcher(authority: String, config: ProviderConfig) =
        UriMatcher(UriMatcher.NO_MATCH).apply {
            if (ProviderConfig.CAPABILITY_NEWS in config.capabilities) {
                append(this, authority)
            }
        }

    override val URI_MATCHER: UriMatcher get() = uriMatcher

    override val newsProjectionMap: ArrayMap<String, String> get() = getNewNewsProjectionMap(authority)

    final override fun configureProviderConfig(config: ProviderConfig) {
        ProviderConfig.validateProviderConfig(this.importedProviderConfig, config, this.type)
        require(config.capabilities.contains(ProviderConfig.CAPABILITY_NEWS)) { "Missing news config capability" }
        requireNotNull(config.targetAuthorityFor(ProviderConfig.CAPABILITY_NEWS)) { "Missing news config target authority" }
        configureNewsConfig(config)
        importedProviderConfig = config
    }

    protected abstract fun configureNewsConfig(config: ProviderConfig)

    private var dbHelper: NewsDbHelper? = null

    fun getDBHelper() = dbHelper ?: getNewDbHelper(requireContextCompat()).also { dbHelper = it }

    override val readDB: SQLiteDatabase get() = getDBHelper().readableDatabase

    override val writeDB: SQLiteDatabase get() = getDBHelper().writableDatabase

    override fun closeConfiguredRuntime() {
        dbHelper?.close()
        dbHelper = null
    }

    override fun queryMT(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        if (URI_MATCHER.match(uri) == ContentProviderConstants.CONFIG) {
            return getProviderConfig().toCursor()
        }
        return super.queryMT(uri, projection, selection, selectionArgs, sortOrder)
    }

    override fun getTypeMT(uri: Uri): String? {
        if (URI_MATCHER.match(uri) == ContentProviderConstants.CONFIG) {
            return ProviderConfigContract.MIME_TYPE
        }
        return super.getTypeMT(uri)
    }
}
