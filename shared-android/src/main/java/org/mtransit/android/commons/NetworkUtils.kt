package org.mtransit.android.commons

import android.content.Context
import com.chuckerteam.chucker.api.ChuckerInterceptor
import com.google.gson.GsonBuilder
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.URLConnection
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

@Suppress("MemberVisibilityCanBePrivate")
object NetworkUtils {

    const val CONNECT_TIMEOUT_IN_MS = 10_000
    const val READ_TIMEOUT_IN_MS = 15_000
    const val WRITE_TIMEOUT_IN_MS = 15_000
    const val CALL_TIMEOUT_IN_MS = 30_000

    const val CONNECT_TIMEOUT_LARGE_IN_MS = 15_000
    const val READ_TIMEOUT_LARGE_IN_MS = 30_000
    const val WRITE_TIMEOUT_LARGE_IN_MS = 30_000
    const val CALL_TIMEOUT_LARGE_IN_MS = 300_000 // 5 min

    const val HTTP_LOG_TAG = "HTTP"

    @JvmStatic
    @JvmOverloads
    fun setupUrlConnection(urlConnection: URLConnection, large: Boolean = false) {
        urlConnection.connectTimeout = if (large) CONNECT_TIMEOUT_LARGE_IN_MS else CONNECT_TIMEOUT_IN_MS
        urlConnection.readTimeout = if (large) READ_TIMEOUT_LARGE_IN_MS else READ_TIMEOUT_IN_MS
    }

    @JvmStatic
    fun setupDefaultInterceptors(okhttpBuild: OkHttpClient.Builder, context: Context?) = okhttpBuild.apply {
        addInterceptor(getHttpLoggingInterceptor())
        getHttpLoggingInterceptor(context)?.let { addInterceptor(it) }
    }

    @JvmStatic
    fun getHttpLoggingInterceptor() =
        HttpLoggingInterceptor(logger = { MTLogK.d(HTTP_LOG_TAG, it) }).apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
                // HttpLoggingInterceptor.Level.HEADERS
                // HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE // do NOT leak token in URLs
            }
        }

    @JvmStatic
    fun getHttpLoggingInterceptor(context: Context?) = context?.let {
        ChuckerInterceptor(it)
    }

    @JvmOverloads
    @JvmStatic
    fun makeNewOkHttpClientWithInterceptor(
        context: Context?,
        large: Boolean = false,
        sslSocketFactory: SSLSocketFactory? = null,
        trustManagerFactory: TrustManagerFactory? = null,
    ): OkHttpClient {
        return OkHttpClient().newBuilder()
            .setupTimeouts(large)
            .setupDefaultInterceptors(context)
            .apply {
                if (sslSocketFactory != null && trustManagerFactory != null) {
                    trustManagerFactory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()?.let {
                        sslSocketFactory(sslSocketFactory, it)
                    }
                }
            }
            .build()
    }

    @JvmStatic
    @JvmOverloads
    fun makeNewRetrofitWithGson(
        baseHostUrl: String,
        context: Context? = null,
        large: Boolean = false,
        okHttpClient: OkHttpClient = makeNewOkHttpClientWithInterceptor(context, large),
        dateFormat: String? = null,
        gsonBuilder: GsonBuilder = GsonBuilder().apply {
            dateFormat?.let { this.setDateFormat(it) }
        },
    ): Retrofit = Retrofit.Builder()
        .client(okHttpClient)
        .baseUrl(baseHostUrl)
        .addConverterFactory(
            GsonConverterFactory.create(gsonBuilder.create())
        )
        .build()

    @JvmStatic
    fun setupTimeouts(okhttpBuild: OkHttpClient.Builder, large: Boolean = false) = okhttpBuild.apply {
        connectTimeout((if (large) CONNECT_TIMEOUT_LARGE_IN_MS else CONNECT_TIMEOUT_IN_MS).toLong(), TimeUnit.MILLISECONDS)
        readTimeout((if (large) READ_TIMEOUT_LARGE_IN_MS else READ_TIMEOUT_IN_MS).toLong(), TimeUnit.MILLISECONDS)
        writeTimeout((if (large) WRITE_TIMEOUT_LARGE_IN_MS else WRITE_TIMEOUT_IN_MS).toLong(), TimeUnit.MILLISECONDS)
        callTimeout((if (large) CALL_TIMEOUT_LARGE_IN_MS else CALL_TIMEOUT_IN_MS).toLong(), TimeUnit.MILLISECONDS)
    }
}

fun OkHttpClient.Builder.setupTimeouts(large: Boolean = false) = NetworkUtils.setupTimeouts(this, large)

fun OkHttpClient.Builder.setupDefaultInterceptors(context: Context?): OkHttpClient.Builder = NetworkUtils.setupDefaultInterceptors(this, context)
