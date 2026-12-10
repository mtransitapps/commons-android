package org.mtransit.android.commons.provider.common

import org.mtransit.android.commons.provider.common.ProviderConfig.Companion.ProviderType

interface ConfigurableProvider : ProviderConfigContract {

    @ProviderType
    val type: String

    fun configureProviderConfig(config: ProviderConfig)

    fun closeConfiguredRuntime()
}
