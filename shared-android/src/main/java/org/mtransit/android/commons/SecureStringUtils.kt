package org.mtransit.android.commons

import android.util.Base64

object SecureStringUtils {

    private val LOG_TAG: String = SecureStringUtils::class.java.simpleName

    @JvmStatic
    fun enc(clearString: String?) = runCatching {
        clearString?.takeIf { it.isNotBlank() }?.let {
            Base64.encode(it.toByteArray(Charsets.UTF_8), Base64.DEFAULT)
        }?.toString(Charsets.UTF_8)
    }.onFailure {
        MTLogK.w(LOG_TAG, "Error while encoding string!", it)
    }.getOrNull()

    @JvmStatic
    fun dec(encString: String?) = runCatching {
        encString?.takeIf { it.isNotBlank() }?.let {
            Base64.decode(it, Base64.DEFAULT)
        }?.toString(Charsets.UTF_8)
    }.onFailure {
        MTLogK.w(LOG_TAG, "Error while decoding string!", it)
    }.getOrNull()
}
