package org.mtransit.android.commons.provider.common

interface ConfigurableProvider : ProviderConfigContract {

    fun configureProviderConfig(config: ProviderConfig)

    fun closeConfiguredRuntime()
}
