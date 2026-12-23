package io.selfupdate.core.internal

import io.selfupdate.core.InternalSelfUpdateApi
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.UpdateInfo
import io.selfupdate.core.UpdateParseException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Final download location after redirects, with the headers that may be sent to it. */
@InternalSelfUpdateApi
public class ResolvedDownload(public val url: String, public val headers: Map<String, String>)

/**
 * Talks to the update backend.
 *
 * Redirects are followed manually so that each hop is checked against the URL rules and custom
 * headers never leave the update URL's origin.
 */
@InternalSelfUpdateApi
public class UpdateClient(private val config: SelfUpdateConfig) {

    private val origin: HttpUrl = config.updateUrl.toHttpUrl()

    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .connectTimeout(config.connectTimeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        .writeTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        // Bounds a server that keeps the connection alive by trickling bytes.
        .callTimeout(
            config.connectTimeoutMillis + config.readTimeoutMillis * CALL_TIMEOUT_FACTOR,
            TimeUnit.MILLISECONDS,
        )
        .build()

    /** Fetches and validates the latest release. Throws [UpdateException] on failure. */
    public suspend fun fetchLatest(expectedAppId: String): UpdateInfo = withRetries {
        val body = request(origin, probe = false) { response, _ -> readBody(response) }
        val info = parse(body)
        if (info.appId != null && info.appId != expectedAppId) {
            fail(
                UpdateErrorCode.APP_ID_MISMATCH,
                "The server returned a release for '${info.appId}', expected '$expectedAppId'",
            )
        }
        UrlRules.problemWith(info.downloadUrl, config.isAllowInsecureHttp)?.let {
            fail(UpdateErrorCode.INVALID_DOWNLOAD_URL, "Invalid downloadUrl: $it")
        }
        if (config.isRequireChecksum && info.sha256 == null) {
            fail(UpdateErrorCode.CHECKSUM_MISMATCH, "The release has no sha256 but one is required")
        }
        info.toBuilder().setAppId(expectedAppId).build()
    }

    /**
     * Follows and validates the redirects of [downloadUrl] without downloading the file, so that the
     * system downloader, whose redirect handling cannot be controlled, gets the final URL.
     */
    public suspend fun resolveDownload(downloadUrl: String): ResolvedDownload = withRetries {
        val start = downloadUrl.toHttpUrlOrNull()
            ?: fail(UpdateErrorCode.INVALID_DOWNLOAD_URL, "Invalid downloadUrl")
        request(start, probe = true) { response, headers ->
            ResolvedDownload(response.request.url.toString(), headers)
        }
    }

    private suspend fun <T> withRetries(block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            try {
                return withContext(Dispatchers.IO) { block() }
            } catch (e: UpdateException) {
                val wait = maxOf(
                    config.retryPolicy.delayAfterAttempt(attempt),
                    e.error.retryAfterMillis ?: 0,
                )
                if (!e.error.isTransient || attempt >= config.retryPolicy.maxAttempts ||
                    wait > config.retryPolicy.maxDelayMillis
                ) {
                    throw e
                }
                delay(wait)
                attempt++
            }
        }
    }

    private val UpdateError.isTransient: Boolean
        get() = code == UpdateErrorCode.NETWORK_ERROR ||
            code == UpdateErrorCode.REQUEST_TIMEOUT ||
            code == UpdateErrorCode.RATE_LIMITED ||
            (code == UpdateErrorCode.HTTP_ERROR && (httpStatus ?: 0) >= 500)

    private suspend fun <T> request(
        start: HttpUrl,
        probe: Boolean,
        onSuccess: (Response, Map<String, String>) -> T,
    ): T {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            UrlRules.problemWith(url, config.isAllowInsecureHttp)?.let {
                fail(UpdateErrorCode.INVALID_DOWNLOAD_URL, "Refusing to open URL: $it")
            }
            val headers = if (UrlRules.sameOrigin(url, origin)) customHeaders() else emptyMap()
            val request = Request.Builder().url(url).apply {
                header("User-Agent", USER_AGENT)
                header("Accept", if (probe) "*/*" else "application/json")
                // A ranged GET, because pre-signed URLs are usually not valid for HEAD.
                if (probe) header("Range", "bytes=0-0")
                headers.forEach { (name, value) -> header(name, value) }
            }.build()

            val next = try {
                http.newCall(request).await().use { response ->
                    when {
                        response.isSuccessful -> return onSuccess(response, headers)
                        response.isRedirect -> response.header("Location")?.let(url::resolve)
                            ?: fail(UpdateErrorCode.INVALID_DOWNLOAD_URL, "Redirect to an unsupported URL")
                        else -> throw UpdateException(httpError(response))
                    }
                }
            } catch (e: InterruptedIOException) {
                fail(UpdateErrorCode.REQUEST_TIMEOUT, "The server did not respond in time", e)
            } catch (e: IOException) {
                fail(UpdateErrorCode.NETWORK_ERROR, "Could not reach the server", e)
            }
            url = next
        }
        fail(UpdateErrorCode.INVALID_DOWNLOAD_URL, "Too many redirects")
    }

    private fun customHeaders(): Map<String, String> = try {
        val headers = config.headers + config.headerProvider?.getHeaders().orEmpty()
        UrlRules.checkHeaders(headers)
        headers
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fail(UpdateErrorCode.UNKNOWN, "The header provider failed", e)
    }

    private fun readBody(response: Response): String {
        val source = response.body.source()
        if (source.request(MAX_BODY_BYTES + 1)) {
            fail(UpdateErrorCode.INVALID_RESPONSE, "The response is larger than $MAX_BODY_BYTES bytes")
        }
        return response.body.string()
    }

    private fun parse(body: String): UpdateInfo = try {
        config.responseParser.parse(body)
    } catch (e: UpdateParseException) {
        fail(e.code, e.message ?: "The response could not be parsed", e)
    } catch (e: Exception) {
        // Custom parsers are foreign code; whatever they throw must not escape.
        fail(UpdateErrorCode.INVALID_RESPONSE, "The response parser failed: ${e.message}", e)
    }

    private fun httpError(response: Response): UpdateError {
        val status = response.code
        val detail = parseErrorBody(response)
        val code = when (status) {
            401, 403 -> UpdateErrorCode.UNAUTHORIZED
            429 -> UpdateErrorCode.RATE_LIMITED
            else -> UpdateErrorCode.HTTP_ERROR
        }
        val retryAfterSeconds = response.header("Retry-After")?.trim()?.toLongOrNull()
        return UpdateError(
            code = code,
            message = "HTTP $status" + detail?.second?.let { ": $it" }.orEmpty(),
            isRecoverable = status == 429 || status == 408 || status >= 500,
            httpStatus = status,
            serverErrorCode = detail?.first,
            retryAfterMillis = retryAfterSeconds?.takeIf { it in 0..MAX_RETRY_AFTER_SECONDS }?.times(1_000),
        )
    }

    /** Reads the standard error body; servers that do not use it still get a status-based error. */
    private fun parseErrorBody(response: Response): Pair<String?, String?>? = try {
        val text = response.peekBody(MAX_ERROR_BYTES).string()
        val error = (Json.parseToJsonElement(text) as? JsonObject)?.get("error") as? JsonObject
        fun field(name: String) = (error?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.take(200)
        field("code") to field("message")
    } catch (_: Exception) {
        null
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) =
                continuation.resume(response) { _, value, _ -> value.close() }
        })
    }

    private fun fail(code: UpdateErrorCode, message: String, cause: Throwable? = null): Nothing =
        throw UpdateException(UpdateError(code, message, cause))

    private companion object {
        const val USER_AGENT = "SelfUpdateKit"
        const val MAX_REDIRECTS = 5
        const val MAX_BODY_BYTES = 1024L * 1024
        const val MAX_ERROR_BYTES = 16L * 1024
        const val MAX_RETRY_AFTER_SECONDS = 7L * 24 * 3600
        const val CALL_TIMEOUT_FACTOR = 2
    }
}
