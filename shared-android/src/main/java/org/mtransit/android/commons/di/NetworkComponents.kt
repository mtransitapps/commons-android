package org.mtransit.android.commons.di

import android.content.Context
import okhttp3.OkHttpClient
import org.mtransit.android.commons.setupDefaultInterceptors
import org.mtransit.android.commons.setupTimeouts

object NetworkComponents {

    private var _okHttpClient: OkHttpClient? = null
    private var _okHttpClientLarge: OkHttpClient? = null

    fun getOkHttpClient(context: Context, large: Boolean = false): OkHttpClient {
        return if (large) {
            _okHttpClientLarge ?: makeOkHttpClient(context, large).also { _okHttpClientLarge = it }
        } else {
            _okHttpClient ?: makeOkHttpClient(context, large).also { _okHttpClient = it }
        }
    }

    private fun makeOkHttpClient(context: Context, large: Boolean = false) =
        OkHttpClient.Builder()
            .setupTimeouts(large)
            .setupDefaultInterceptors(context)
            .build()
}
