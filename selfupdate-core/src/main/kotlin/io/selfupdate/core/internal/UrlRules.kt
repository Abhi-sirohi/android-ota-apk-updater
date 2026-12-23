package io.selfupdate.core.internal

import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object UrlRules {

    /** Describes why [url] must not be used, or returns `null` if it is acceptable. */
    fun problemWith(url: String, allowInsecureHttp: Boolean): String? {
        val parsed = url.toHttpUrlOrNull() ?: return "not an absolute http(s) URL"
        return problemWith(parsed, allowInsecureHttp)
    }

    fun problemWith(url: HttpUrl, allowInsecureHttp: Boolean): String? = when {
        !url.isHttps && !allowInsecureHttp -> "HTTPS is required"
        url.username.isNotEmpty() || url.password.isNotEmpty() -> "credentials in URLs are not allowed"
        else -> null
    }

    fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    /** Throws [IllegalArgumentException], without echoing any value, if a header is malformed. */
    fun checkHeaders(headers: Map<String, String>) {
        for ((name, value) in headers) {
            try {
                Headers.Builder().add(name, value)
            } catch (_: IllegalArgumentException) {
                throw IllegalArgumentException("Header '$name' has an invalid name or value")
            }
        }
    }
}
