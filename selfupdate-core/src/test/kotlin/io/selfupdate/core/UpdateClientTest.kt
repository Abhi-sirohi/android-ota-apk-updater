package io.selfupdate.core

import io.selfupdate.core.internal.UpdateClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UpdateClientTest {
    private val server = MockWebServer()
    private val cdn = MockWebServer()
    private val appId = "com.example.myapp"

    @Before fun start() { server.start(); cdn.start() }
    @After fun stop() { server.close(); cdn.close() }

    private fun client(configure: SelfUpdateConfig.Builder.() -> Unit = {}) = UpdateClient(
        SelfUpdateConfig.Builder()
            .setUpdateUrl(server.url("/latest").toString())
            .setAllowInsecureHttp(true)
            .setRetryPolicy(RetryPolicy(3, 1, 50))
            .apply(configure).build(),
    )

    private fun body(app: String = appId, url: String = "https://example.com/a.apk", extra: String = "") =
        """{"schemaVersion":1,"appId":"$app","versionCode":15,"versionName":"1.5","downloadUrl":"$url"$extra}"""

    private fun respond(code: Int = 200, body: String = "", vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(code).body(body).apply { headers.forEach { addHeader(it.first, it.second) } }.build()

    private fun fetch(client: UpdateClient = client()) = runBlocking { client.fetchLatest(appId) }

    private fun failure(block: suspend () -> Unit): UpdateError =
        assertThrows(UpdateException::class.java) { runBlocking { block() } }.error

    @Test fun `fetches a release`() {
        server.enqueue(respond(body = body()))
        assertEquals(15L, fetch().versionCode)
        assertEquals("application/json", server.takeRequest().headers["Accept"])
    }

    @Test fun `sends static and dynamic headers, refreshed per attempt`() {
        server.enqueue(respond(503))
        server.enqueue(respond(body = body()))
        val token = AtomicInteger()
        fetch(client {
            addHeader("X-Tenant", "a")
            addHeader("Authorization", "static")
            setHeaderProvider { mapOf("Authorization" to "Bearer ${token.incrementAndGet()}") }
        })
        val first = server.takeRequest()
        assertEquals("a", first.headers["X-Tenant"])
        assertEquals("Bearer 1", first.headers["Authorization"])
        assertEquals("Bearer 2", server.takeRequest().headers["Authorization"])
    }

    @Test fun `maps HTTP errors and reads the standard error body`() {
        val expected = mapOf(
            400 to UpdateErrorCode.HTTP_ERROR, 401 to UpdateErrorCode.UNAUTHORIZED,
            403 to UpdateErrorCode.UNAUTHORIZED, 404 to UpdateErrorCode.HTTP_ERROR,
        )
        for ((status, code) in expected) {
            server.enqueue(respond(status, """{"error":{"code":"SOME_CODE","message":"Nope"}}"""))
            val error = failure { client().fetchLatest(appId) }
            assertEquals(code, error.code)
            assertEquals(status, error.httpStatus)
            assertEquals("SOME_CODE", error.serverErrorCode)
            assertTrue(error.message.contains("Nope"))
        }
        assertEquals("client errors are not retried", 4, server.requestCount)
    }

    @Test fun `tolerates error bodies that are not JSON`() {
        server.enqueue(respond(404, "<html>"))
        val error = failure { client().fetchLatest(appId) }
        assertEquals(404, error.httpStatus)
        assertNull(error.serverErrorCode)
    }

    @Test fun `retries server errors up to the limit`() {
        repeat(3) { server.enqueue(respond(500)) }
        val error = failure { client().fetchLatest(appId) }
        assertEquals(500, error.httpStatus)
        assertTrue(error.isRecoverable)
        assertEquals(3, server.requestCount)
    }

    @Test fun `does not wait for a long Retry-After`() {
        server.enqueue(respond(429, "", "Retry-After" to "120"))
        val error = failure { client().fetchLatest(appId) }
        assertEquals(UpdateErrorCode.RATE_LIMITED, error.code)
        assertEquals(120_000L, error.retryAfterMillis)
        assertEquals(1, server.requestCount)
    }

    @Test fun `reports a slow server as a timeout`() {
        server.enqueue(MockResponse.Builder().body(body()).headersDelay(5, TimeUnit.SECONDS).build())
        val error = failure {
            client { setReadTimeout(200, TimeUnit.MILLISECONDS); setRetryPolicy(RetryPolicy.NONE) }.fetchLatest(appId)
        }
        assertEquals(UpdateErrorCode.REQUEST_TIMEOUT, error.code)
    }

    @Test fun `recovers from an interrupted response`() {
        server.enqueue(MockResponse.Builder().body(body()).onResponseBody(SocketEffect.ShutdownConnection).build())
        server.enqueue(respond(body = body()))
        assertEquals(15L, fetch().versionCode)
    }

    @Test fun `reports an unreachable server as a network error`() {
        val client = client()
        server.close()
        assertEquals(UpdateErrorCode.NETWORK_ERROR, failure { client.fetchLatest(appId) }.code)
    }

    @Test fun `rejects invalid content without retrying`() {
        server.enqueue(respond(body = "not json"))
        assertEquals(UpdateErrorCode.INVALID_RESPONSE, failure { client().fetchLatest(appId) }.code)
        server.enqueue(respond(body = "x".repeat(1024 * 1024 + 1)))
        assertEquals(UpdateErrorCode.INVALID_RESPONSE, failure { client().fetchLatest(appId) }.code)
        server.enqueue(respond(body = body(app = "com.other")))
        assertEquals(UpdateErrorCode.APP_ID_MISMATCH, failure { client().fetchLatest(appId) }.code)
        for (url in listOf("file:///sdcard/a.apk", "content://a/b", "ftp://e.com/a", "a.apk")) {
            server.enqueue(respond(body = body(url = url)))
            assertEquals(url, UpdateErrorCode.INVALID_DOWNLOAD_URL, failure { client().fetchLatest(appId) }.code)
        }
        assertEquals(7, server.requestCount)
    }

    @Test fun `can require a checksum`() {
        server.enqueue(respond(body = body()))
        assertEquals(
            UpdateErrorCode.CHECKSUM_MISMATCH,
            failure { client { setRequireChecksum(true) }.fetchLatest(appId) }.code,
        )
    }

    @Test fun `uses a custom parser and fills in the application ID`() {
        server.enqueue(respond(body = "16|2.0|https://example.com/b.apk"))
        val info = fetch(client {
            setResponseParser { text ->
                val (code, name, url) = text.split("|")
                UpdateInfo.Builder().setVersionCode(code.toLong()).setVersionName(name).setDownloadUrl(url).build()
            }
        })
        assertEquals(16L, info.versionCode)
        assertEquals(appId, info.appId)
    }

    @Test fun `contains exceptions thrown by foreign code`() {
        server.enqueue(respond(body = "{}"))
        val parserError = failure { client { setResponseParser { error("boom") } }.fetchLatest(appId) }
        assertEquals(UpdateErrorCode.INVALID_RESPONSE, parserError.code)
        val headerError = failure { client { setHeaderProvider { error("boom") } }.fetchLatest(appId) }
        assertEquals(UpdateErrorCode.UNKNOWN, headerError.code)
    }

    @Test fun `drops custom headers when redirected to another origin`() {
        server.enqueue(respond(302, "", "Location" to cdn.url("/file.apk?sig=1").toString()))
        cdn.enqueue(respond(206, "x"))
        val resolved = runBlocking {
            client { addHeader("Authorization", "Bearer t") }.resolveDownload(server.url("/download").toString())
        }
        assertEquals(cdn.url("/file.apk?sig=1").toString(), resolved.url)
        assertTrue(resolved.headers.isEmpty())
        assertEquals("Bearer t", server.takeRequest().headers["Authorization"])
        val atCdn = cdn.takeRequest()
        assertNull(atCdn.headers["Authorization"])
        assertEquals("bytes=0-0", atCdn.headers["Range"])
    }

    @Test fun `keeps custom headers for downloads on the same origin`() {
        server.enqueue(respond(206, "x"))
        val resolved = runBlocking {
            client { addHeader("Authorization", "Bearer t") }.resolveDownload(server.url("/a.apk").toString())
        }
        assertEquals(mapOf("Authorization" to "Bearer t"), resolved.headers)
    }

    @Test fun `rejects redirect loops and unsupported redirect targets`() {
        repeat(6) { server.enqueue(respond(302, "", "Location" to "/again")) }
        assertEquals(
            UpdateErrorCode.INVALID_DOWNLOAD_URL,
            failure { client().resolveDownload(server.url("/a").toString()) }.code,
        )
        server.enqueue(respond(302, "", "Location" to "file:///data/a.apk"))
        assertEquals(
            UpdateErrorCode.INVALID_DOWNLOAD_URL,
            failure { client().resolveDownload(server.url("/a").toString()) }.code,
        )
    }

    @Test fun `refuses plain HTTP downloads unless opted in`() {
        val strict = UpdateClient(SelfUpdateConfig.Builder().setUpdateUrl("https://example.com/latest").build())
        val error = failure { strict.resolveDownload(server.url("/a.apk").toString()) }
        assertEquals(UpdateErrorCode.INVALID_DOWNLOAD_URL, error.code)
        assertEquals(0, server.requestCount)
    }
}
