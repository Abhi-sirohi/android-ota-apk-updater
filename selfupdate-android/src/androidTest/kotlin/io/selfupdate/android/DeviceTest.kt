package io.selfupdate.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.selfupdate.android.internal.DownloadStatus
import io.selfupdate.android.internal.SystemDownloader
import io.selfupdate.android.internal.SystemPackageInspector
import io.selfupdate.android.internal.sha256
import io.selfupdate.core.RetryPolicy
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateResult
import io.selfupdate.core.UpdateState
import io.selfupdate.core.internal.ResolvedDownload
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import okio.buffer
import okio.source
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real DownloadManager and PackageManager. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val ownApk = File(context.applicationInfo.sourceDir)
    private val server = MockWebServer()
    private var bytesPerSecond = 0L
    private var hash = sha256(ownApk)

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.headers["Authorization"] != "Bearer t" -> MockResponse(code = 401)
                request.url.encodedPath == "/latest" -> MockResponse(body = metadata())
                request.url.encodedPath == "/redirect" ->
                    MockResponse.Builder().code(302).addHeader("Location", "/app.apk").build()
                request.url.encodedPath == "/app.apk" -> MockResponse.Builder()
                    .body(Buffer().apply { ownApk.source().buffer().use { writeAll(it) } })
                    .apply { if (bytesPerSecond > 0) throttleBody(bytesPerSecond, 1, TimeUnit.SECONDS) }
                    .build()
                else -> MockResponse(code = 404)
            }
        }
        server.start()
    }

    @After fun stop() {
        SelfUpdateKit.cancelDownload()
        server.close()
    }

    /** Offers the test APK itself under a version code it does not have. */
    private fun metadata() = """{"schemaVersion":1,"appId":"${context.packageName}","versionCode":7,
        "versionName":"7","downloadUrl":"${server.url("/redirect")}","sha256":"$hash"}"""

    private fun config() = SelfUpdateConfig.Builder()
        .setUpdateUrl(server.url("/latest").toString()).setAllowInsecureHttp(true)
        .setRetryPolicy(RetryPolicy.NONE).addHeader("Authorization", "Bearer t").build()

    private fun downloadUntil(type: UpdateState.Type): UpdateState = runBlocking {
        SelfUpdateKit.initialize(context, config())
        val result = SelfUpdateKit.checkForUpdates()
        assertTrue("$result", result is UpdateResult.Available)
        SelfUpdateKit.startDownload()
        withTimeout(30_000) { SelfUpdateKit.stateFlow.first { it.type == type } }
    }

    /** DownloadManager deletes files in the background, so they can outlive the call that removes them. */
    private fun assertDownloadsDeleted() {
        val directory = File(context.getExternalFilesDir(null), "selfupdate")
        val deadline = System.currentTimeMillis() + 10_000
        while (directory.listFiles().orEmpty().isNotEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(emptyList<File>(), directory.listFiles().orEmpty().toList())
    }

    @Test fun readsIdentityFromApkFiles() {
        val inspector = SystemPackageInspector(context)
        val installed = inspector.installed()
        val archive = inspector.archive(ownApk)!!
        assertEquals(installed.packageName, archive.packageName)
        assertEquals(installed.versionCode, archive.versionCode)
        assertTrue(installed.currentSigners.isNotEmpty())
        assertEquals(installed.currentSigners, archive.currentSigners)
    }

    @Test fun rejectsDamagedApkFiles() {
        val inspector = SystemPackageInspector(context)
        val file = File(context.cacheDir, "damaged.apk")
        file.writeText("not an apk")
        assertNull(inspector.archive(file))
        // Flip bytes in the middle, leaving the zip directory readable.
        val bytes = ownApk.readBytes()
        for (i in bytes.size / 2 until bytes.size / 2 + 64) bytes[i] = (bytes[i].toInt() xor 0xff).toByte()
        file.writeBytes(bytes)
        assertNull(inspector.archive(file))
        file.delete()
    }

    @Test fun downloadsThroughTheSystemAndVerifies() {
        val failed = downloadUntil(UpdateState.Type.FAILED)
        // Everything up to the version check passed: redirect, headers, transfer, checksum, signature.
        assertEquals("${failed.error}", UpdateErrorCode.VERSION_MISMATCH, failed.error?.code)
        assertDownloadsDeleted()
    }

    @Test fun rejectsTamperedDownloads() {
        hash = "0".repeat(64)
        assertEquals(UpdateErrorCode.CHECKSUM_MISMATCH, downloadUntil(UpdateState.Type.FAILED).error?.code)
    }

    @Test fun cancelsARunningDownload() {
        bytesPerSecond = 64 * 1024
        val running = downloadUntil(UpdateState.Type.DOWNLOADING) as UpdateState.Downloading
        assertNotNull(running.updateInfo)
        SelfUpdateKit.cancelDownload()
        runBlocking {
            withTimeout(10_000) { SelfUpdateKit.stateFlow.first { it.type == UpdateState.Type.CANCELLED } }
        }
        assertDownloadsDeleted()
    }

    @Test fun reportsHttpErrorsFromTheSystemDownloader() {
        val downloader = SystemDownloader(context, config())
        val id = downloader.enqueue(
            ResolvedDownload(server.url("/missing").toString(), mapOf("Authorization" to "Bearer t")),
        )
        var error: UpdateError? = null
        val deadline = System.currentTimeMillis() + 30_000
        while (error == null && System.currentTimeMillis() < deadline) {
            error = (downloader.status(id) as? DownloadStatus.Failed)?.error
            Thread.sleep(100)
        }
        downloader.remove(id)
        assertEquals(404, error?.httpStatus)
    }
}
