package io.selfupdate.android.internal

import io.selfupdate.android.DownloadCallback
import io.selfupdate.android.InstallCallback
import io.selfupdate.core.CleanupPolicy
import io.selfupdate.core.RetryPolicy
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.StandardResponseParser
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.UpdateInfo
import io.selfupdate.core.UpdateResult
import io.selfupdate.core.UpdateState
import io.selfupdate.core.UpdateState.Type
import io.selfupdate.core.internal.UpdateStateMachine
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateEngineTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val inspector = FakeInspector(facts(code = 1), facts(code = 2))
    private val downloader = FakeDownloader()
    private val installer = FakeInstaller()
    private var canInstall = true
    private var time = 10_000_000L
    private val engines = mutableListOf<UpdateEngine>()
    private lateinit var states: UpdateStateMachine

    /** Everything callbacks reported, in order. */
    private val events = CopyOnWriteArrayList<String>()

    private val downloadCallback = object : DownloadCallback {
        override fun onProgress(downloadedBytes: Long, totalBytes: Long) { events += "progress $downloadedBytes/$totalBytes" }
        override fun onCompleted() { events += "downloaded" }
        override fun onFailed(error: UpdateError) { events += "download failed ${error.code}" }
    }
    private val installCallback = object : InstallCallback {
        override fun onInstallerLaunched() { events += "launched" }
        override fun onInstalled() { events += "installed" }
        override fun onFailed(error: UpdateError) { events += "install failed ${error.code}" }
    }

    @Before fun start() = server.start()

    @After fun stop() {
        engines.forEach(UpdateEngine::close)
        server.close()
    }

    /** Creates an engine over the same files, like a new process would. */
    private fun engine(configure: SelfUpdateConfig.Builder.() -> Unit = {}): UpdateEngine {
        engines.lastOrNull()?.close()
        states = UpdateStateMachine()
        val config = SelfUpdateConfig.Builder().setUpdateUrl(server.url("/latest").toString())
            .setAllowInsecureHttp(true).setRetryPolicy(RetryPolicy(2, 1, 10)).apply(configure).build()
        return UpdateEngine(
            config, states,
            EngineDependencies(
                packageName = APP_ID, inspector = inspector, downloader = downloader, installer = installer,
                stage = ApkStage(File(folder.root, "stage")), store = store(),
                canInstall = { canInstall }, deliver = { it() }, now = { time }, pollIntervalMillis = 2,
            ),
        ).also(engines::add)
    }

    private fun store() = UpdateStore(File(folder.root, "state"))

    private fun serve(info: UpdateInfo) {
        server.enqueue(MockResponse(body = StandardResponseParser.encode(info)))
    }

    private fun apk(code: Long = 2) = release(code).setDownloadUrl(server.url("/$code.apk").toString())

    private fun serveProbe() = server.enqueue(MockResponse(code = 206, body = "x"))

    private fun check(engine: UpdateEngine) = runBlocking { engine.check() }

    private fun eventually(what: String, condition: () -> Boolean) = runBlocking {
        withTimeoutOrNull(5_000) { while (!condition()) delay(2) }
            ?: throw AssertionError("Timed out waiting for $what; state=${states.state.value}, events=$events")
    }

    private fun awaitState(type: Type) = eventually("$type") { states.state.value.type == type }

    /** Gives the engine time to do something it should not do. */
    private fun settle() = Thread.sleep(80)

    private fun downloaded(info: UpdateInfo = apk().build(), configure: SelfUpdateConfig.Builder.() -> Unit = {}): UpdateEngine {
        val engine = engine(configure)
        serve(info)
        check(engine)
        serveProbe()
        downloader.initialStatus = { DownloadStatus.Succeeded }
        engine.download(null)
        awaitState(Type.READY_TO_INSTALL)
        return engine
    }

    @Test fun `check reports availability and state`() {
        val engine = engine()
        serve(apk().setMinSupportedVersion(2).build())
        val result = check(engine) as UpdateResult.Available
        assertTrue("effective mandatory flag", result.updateInfo.isMandatory)
        assertEquals(Type.UPDATE_AVAILABLE, states.state.value.type)
        assertEquals(2L, engine.latest?.versionCode)

        serve(apk(1).build())
        assertEquals(UpdateResult.UpToDate, check(engine))
        assertEquals(Type.UP_TO_DATE, states.state.value.type)
        assertNull(engine.latest)
    }

    @Test fun `concurrent checks share one request`() {
        val engine = engine()
        server.enqueue(
            MockResponse.Builder().body(StandardResponseParser.encode(apk().build()))
                .headersDelay(100, TimeUnit.MILLISECONDS).build(),
        )
        val results = runBlocking { List(5) { async { engine.check() } }.awaitAll() }
        assertTrue(results.all { it is UpdateResult.Available })
        assertEquals(1, server.requestCount)
    }

    @Test fun `failed manual check is visible and keeps the known release`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        server.enqueue(MockResponse(code = 404))
        assertEquals(404, (check(engine) as UpdateResult.Error).error.httpStatus)
        assertEquals(Type.FAILED, states.state.value.type)
        assertEquals(2L, engine.latest?.versionCode)
    }

    @Test fun `rejects a configuration for another application`() {
        val result = check(engine { setAppId("com.other") }) as UpdateResult.Error
        assertEquals(UpdateErrorCode.APP_ID_MISMATCH, result.error.code)
        assertEquals(0, server.requestCount)
    }

    @Test fun `downloads, reports progress and verifies`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        serveProbe()
        downloader.initialStatus = { DownloadStatus.Running(5, 10) }
        engine.download(downloadCallback)
        awaitState(Type.DOWNLOADING)
        assertEquals(50, (states.state.value as UpdateState.Downloading).progressPercent)
        eventually("progress") { "progress 5/10" in events }
        downloader.statuses[1] = DownloadStatus.Succeeded
        awaitState(Type.READY_TO_INSTALL)
        eventually("callback") { events.last() == "downloaded" }
        assertEquals("the system copy is deleted", listOf(1L), downloader.removed.toList())
    }

    @Test fun `duplicate download requests share one download`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        serveProbe()
        repeat(3) { engine.download(downloadCallback) }
        eventually("enqueue") { downloader.enqueued.size == 1 }
        settle()
        downloader.statuses[1] = DownloadStatus.Succeeded
        eventually("callbacks") { events.count { it == "downloaded" } == 3 }
        engine.download(downloadCallback)
        eventually("a finished download completes at once") { events.count { it == "downloaded" } == 4 }
        assertEquals(1, downloader.enqueued.size)
    }

    @Test fun `download without a known update fails cleanly`() {
        engine().download(downloadCallback)
        eventually("callback") { "download failed NO_UPDATE_AVAILABLE" in events }
        assertEquals(Type.IDLE, states.state.value.type)
    }

    @Test fun `cancelling removes the download and allows another one`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        serveProbe()
        engine.download(downloadCallback)
        eventually("enqueue") { downloader.enqueued.size == 1 }
        engine.cancelDownload()
        awaitState(Type.CANCELLED)
        eventually("callback") { "download failed OPERATION_CANCELLED" in events }
        assertEquals(listOf(1L), downloader.removed.toList())
        assertNull(store().download)

        serveProbe()
        downloader.initialStatus = { DownloadStatus.Succeeded }
        engine.download(downloadCallback)
        awaitState(Type.READY_TO_INSTALL)
    }

    @Test fun `cancelling immediately after starting still reports the outcome`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        engine.download(downloadCallback)
        engine.cancelDownload()
        eventually("callback") { "download failed OPERATION_CANCELLED" in events }
        assertEquals(Type.CANCELLED, states.state.value.type)
    }

    @Test fun `a check during a download is refused without disturbing it`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        serveProbe()
        downloader.initialStatus = { DownloadStatus.Running(1, 2) }
        engine.download(null)
        awaitState(Type.DOWNLOADING)
        assertEquals(UpdateErrorCode.OPERATION_IN_PROGRESS, (check(engine) as UpdateResult.Error).error.code)
        assertEquals(Type.DOWNLOADING, states.state.value.type)
    }

    @Test fun `retries failed downloads, then gives up`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        repeat(2) { serveProbe() }
        downloader.initialStatus = { DownloadStatus.Failed(SystemDownloader.downloadError(1008)) }
        engine.download(downloadCallback)
        awaitState(Type.FAILED)
        assertEquals(2, downloader.enqueued.size)
        eventually("callback") { "download failed DOWNLOAD_FAILED" in events }
        assertNull(store().download)
    }

    @Test fun `reports an unauthorized download before starting it`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        server.enqueue(MockResponse(code = 401))
        engine.download(downloadCallback)
        eventually("callback") { "download failed UNAUTHORIZED" in events }
        assertTrue(downloader.enqueued.isEmpty())
    }

    @Test fun `deletes a download that fails verification`() {
        val engine = engine()
        serve(apk().setSha256("0".repeat(64)).build())
        check(engine)
        serveProbe()
        downloader.initialStatus = { DownloadStatus.Succeeded }
        engine.download(downloadCallback)
        eventually("callback") { "download failed CHECKSUM_MISMATCH" in events }
        assertEquals(Type.FAILED, states.state.value.type)
        assertTrue(File(folder.root, "stage").listFiles().isNullOrEmpty())
        engine.install(installCallback)
        eventually("nothing to install") { "install failed NO_UPDATE_AVAILABLE" in events }
    }

    @Test fun `a download removed by the user counts as cancelled`() {
        val engine = engine()
        serve(apk().build())
        check(engine)
        serveProbe()
        engine.download(downloadCallback)
        eventually("enqueue") { downloader.enqueued.size == 1 }
        downloader.statuses.clear()
        awaitState(Type.CANCELLED)
    }

    @Test fun `resumes a download after process death`() {
        val first = engine()
        serve(apk().build())
        check(first)
        serveProbe()
        first.download(null)
        eventually("persisted") { store().download != null }

        val second = engine()
        awaitState(Type.DOWNLOAD_QUEUED)
        assertEquals(2L, second.latest?.versionCode)
        assertTrue("re-initializing must not cancel", downloader.removed.isEmpty())
        downloader.statuses[1] = DownloadStatus.Succeeded
        awaitState(Type.READY_TO_INSTALL)
        assertEquals(1, downloader.enqueued.size)
    }

    @Test fun `restores a verified APK after process death, then reports completion`() {
        downloaded()
        engine()
        awaitState(Type.READY_TO_INSTALL)

        inspector.installed = facts(code = 2)
        engine()
        awaitState(Type.COMPLETED)
        assertTrue(File(folder.root, "stage").listFiles().isNullOrEmpty())
        engine()
        settle()
        assertEquals("completion is reported once", Type.IDLE, states.state.value.type)
    }

    @Test fun `a newer release replaces a downloaded one`() {
        val engine = downloaded()
        serve(apk(2).setReleaseNotes("edited").build())
        check(engine)
        assertEquals("same APK", Type.READY_TO_INSTALL, states.state.value.type)
        serve(apk(3).build())
        check(engine)
        assertEquals(Type.UPDATE_AVAILABLE, states.state.value.type)
        assertTrue(File(folder.root, "stage").listFiles().isNullOrEmpty())
    }

    @Test fun `install needs permission and can be retried`() {
        val engine = downloaded()
        canInstall = false
        engine.install(installCallback)
        eventually("callback") { "install failed INSTALL_PERMISSION_REQUIRED" in events }
        assertEquals(Type.READY_TO_INSTALL, states.state.value.type)
        canInstall = true
        engine.install(installCallback)
        eventually("launch") { "launched" in events }
        awaitState(Type.INSTALLING)
        installer.requests.single().complete(InstallOutcome.INSTALLED)
        awaitState(Type.COMPLETED)
        eventually("callback") { events.last() == "installed" }
    }

    @Test fun `a declined installation keeps the APK for another try`() {
        val engine = downloaded()
        engine.install(installCallback)
        eventually("request") { installer.requests.size == 1 }
        installer.requests[0].completeExceptionally(UpdateException(SessionInstaller.statusError(3, null)))
        awaitState(Type.CANCELLED)
        engine.install(installCallback)
        eventually("second request") { installer.requests.size == 2 }
    }

    @Test fun `cleanup policy can delete the APK after a declined installation`() {
        val engine = downloaded { setCleanupPolicy(CleanupPolicy.AFTER_INSTALL_ATTEMPT) }
        engine.install(null)
        eventually("request") { installer.requests.size == 1 }
        installer.requests[0].completeExceptionally(UpdateException(SessionInstaller.statusError(3, null)))
        awaitState(Type.CANCELLED)
        assertTrue(File(folder.root, "stage").listFiles().isNullOrEmpty())
    }

    @Test fun `verifies again right before installing`() {
        val engine = downloaded(apk().setSha256(sha256("apk".toByteArray())).build())
        File(folder.root, "stage").listFiles()!!.single().writeText("tampered")
        engine.install(installCallback)
        eventually("callback") { "install failed CHECKSUM_MISMATCH" in events }
        assertTrue(installer.requests.isEmpty())
    }

    @Test fun `a second install request replaces an abandoned confirmation`() {
        val engine = downloaded()
        engine.install(installCallback)
        eventually("request") { installer.requests.size == 1 }
        engine.install(installCallback)
        eventually("replacement") { installer.requests.size == 2 }
        eventually("callback") { "install failed OPERATION_CANCELLED" in events }
        assertEquals(Type.INSTALLING, states.state.value.type)
    }

    @Test fun `returning from an installer activity counts as cancelled`() {
        val engine = downloaded()
        engine.install(null)
        eventually("request") { installer.requests.size == 1 }
        engine.onActivityResumed()
        settle()
        assertEquals("a running session decides itself", Type.INSTALLING, states.state.value.type)
        installer.requests[0].complete(InstallOutcome.HANDED_OVER)
        eventually("cancelled") { engine.onActivityResumed(); states.state.value.type == Type.CANCELLED }
    }

    @Test fun `automatic checks are throttled, optional and silent on failure`() {
        server.enqueue(MockResponse(code = 404))
        engine { setCheckOnInitialize(true) }
        eventually("request") { server.requestCount == 1 }
        settle()
        assertEquals(Type.IDLE, states.state.value.type)

        serve(apk().build())
        val engine = engine { setCheckOnInitialize(true); setCheckOnAppStart(true) }
        awaitState(Type.UPDATE_AVAILABLE)
        engine.onAppForegrounded()
        settle()
        assertEquals("throttled", 2, server.requestCount)

        engine.setAutomaticChecksEnabled(false)
        time += TimeUnit.HOURS.toMillis(2)
        engine.onAppForegrounded()
        settle()
        assertEquals("disabled", 2, server.requestCount)

        serve(apk().build())
        engine.setAutomaticChecksEnabled(true)
        engine.onAppForegrounded()
        eventually("request") { server.requestCount == 3 }
    }

    @Test fun `ignored updates are hidden from automatic checks only`() {
        val engine = engine { setCheckOnAppStart(true); setAutomaticCheckInterval(0, TimeUnit.SECONDS) }
        serve(apk().build())
        val info = (check(engine) as UpdateResult.Available).updateInfo
        engine.ignore(info)
        awaitState(Type.IDLE)
        serve(apk().build())
        engine.onAppForegrounded()
        eventually("request") { server.requestCount == 2 }
        settle()
        assertEquals(Type.IDLE, states.state.value.type)

        serve(apk().build())
        check(engine)
        assertEquals(Type.UPDATE_AVAILABLE, states.state.value.type)
        serve(apk().setMandatory(true).build())
        engine.onAppForegrounded()
        eventually("mandatory") { states.state.value.updateInfo?.isMandatory == true }
    }

    @Test fun `known update is offered after a restart without a request`() {
        serve(apk().setMandatory(true).build())
        check(engine())
        val restarted = engine()
        awaitState(Type.UPDATE_AVAILABLE)
        assertTrue(restarted.latest!!.isMandatory)
        assertEquals(1, server.requestCount)
    }

    @Test fun `re-initialization ends a pending check with an error`() {
        val engine = engine()
        server.enqueue(MockResponse.Builder().headersDelay(5, TimeUnit.SECONDS).build())
        val result = runBlocking {
            val pending = async(kotlinx.coroutines.Dispatchers.IO) { engine.check() }
            eventually("checking") { states.state.value.type == Type.CHECKING }
            engine.close()
            pending.await()
        }
        assertEquals(UpdateErrorCode.OPERATION_CANCELLED, (result as UpdateResult.Error).error.code)
    }

    @Test fun `unreadable state is discarded`() {
        File(folder.root, "state").writeText("latest={broken\ndownloadId=x\nverified=\\u00zz")
        engine()
        settle()
        assertEquals(Type.IDLE, states.state.value.type)
        assertFalse(events.any())
    }
}
