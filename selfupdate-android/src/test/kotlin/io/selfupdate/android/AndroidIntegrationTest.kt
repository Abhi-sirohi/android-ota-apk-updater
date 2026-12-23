package io.selfupdate.android

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.selfupdate.android.internal.DownloadStatus
import io.selfupdate.android.internal.SessionInstaller
import io.selfupdate.android.internal.SystemDownloader
import io.selfupdate.android.internal.SystemPackageInspector
import io.selfupdate.core.SelfUpdateConfig
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateResult
import io.selfupdate.core.UpdateState
import io.selfupdate.core.internal.ResolvedDownload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AndroidIntegrationTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val config = SelfUpdateConfig.Builder().setUpdateUrl("https://example.invalid/latest")
        .setNotificationTitle("Updating").setAllowMeteredDownload(false).build()

    @Test fun `detects the installed version`() {
        val info = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
        info.longVersionCode = 5_000_000_000
        @Suppress("DEPRECATION")
        info.signatures = arrayOf(android.content.pm.Signature("aa"))
        assertEquals(5_000_000_000, SelfUpdateKit.getInstalledVersionCode(app))
        assertEquals(1, SystemPackageInspector(app).installed().currentSigners.size)
    }

    @Test fun `configures the system download`() {
        val downloader = SystemDownloader(app, config)
        val id = downloader.enqueue(ResolvedDownload("https://example.com/a.apk", mapOf("Authorization" to "t")))
        val manager = shadowOf(app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager)
        val request = shadowOf(manager.getRequest(id))
        assertEquals(Uri.parse("https://example.com/a.apk"), request.uri)
        assertEquals("Updating", request.title)
        assertFalse(request.allowedOverMetered)
        assertFalse(request.allowedOverRoaming)
        assertEquals("Authorization" to "t", request.requestHeaders.single().let { it.first to it.second })
        assertEquals(DownloadManager.Request.VISIBILITY_VISIBLE, request.notificationVisibility)

        request.setStatus(DownloadManager.STATUS_FAILED)
        assertTrue(downloader.status(id) is DownloadStatus.Failed)
        request.setStatus(DownloadManager.STATUS_SUCCESSFUL)
        assertEquals(DownloadStatus.Succeeded, downloader.status(id))
        downloader.remove(id)
        assertEquals(DownloadStatus.Missing, downloader.status(id))
    }

    @Test fun `maps download failure reasons`() {
        fun code(reason: Int) = SystemDownloader.downloadError(reason).code
        assertEquals(UpdateErrorCode.STORAGE_ERROR, code(DownloadManager.ERROR_INSUFFICIENT_SPACE))
        assertEquals(UpdateErrorCode.UNAUTHORIZED, code(403))
        assertEquals(UpdateErrorCode.DOWNLOAD_FAILED, code(DownloadManager.ERROR_CANNOT_RESUME))
        assertFalse(SystemDownloader.downloadError(404).isRecoverable)
        assertTrue(SystemDownloader.downloadError(503).isRecoverable)
    }

    @Test fun `maps installer results`() {
        fun code(status: Int) = SessionInstaller.statusError(status, "detail").code
        assertEquals(UpdateErrorCode.OPERATION_CANCELLED, code(PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals(UpdateErrorCode.STORAGE_ERROR, code(PackageInstaller.STATUS_FAILURE_STORAGE))
        assertEquals(UpdateErrorCode.INVALID_APK, code(PackageInstaller.STATUS_FAILURE_INVALID))
        assertEquals(UpdateErrorCode.INSTALLATION_FAILED, code(PackageInstaller.STATUS_FAILURE_CONFLICT))
        // A result for a session of a previous process must be harmless.
        SessionInstaller.onStatus(app, Intent().putExtra(PackageInstaller.EXTRA_SESSION_ID, 99))
    }

    @Test fun `install permission follows the system setting`() {
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        assertFalse(SelfUpdateKit.canRequestPackageInstalls(app))
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        assertTrue(SelfUpdateKit.canRequestPackageInstalls(app))
        val intent = SelfUpdateKit.createInstallPermissionIntent(app)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:${app.packageName}", intent.dataString)
    }

    @Test @Config(sdk = [24])
    fun `old Android versions have no per-app permission`() {
        assertTrue(SelfUpdateKit.canRequestPackageInstalls(app))
        assertEquals(Settings.ACTION_SECURITY_SETTINGS, SelfUpdateKit.createInstallPermissionIntent(app).action)
    }

    @Test fun `a - calls before initialization report an error instead of throwing`() {
        // Runs first by name: the SDK object lives as long as the test class loader.
        if (SelfUpdateKit.isInitialized()) return
        val result = runBlocking { SelfUpdateKit.checkForUpdates() }
        assertEquals(UpdateErrorCode.NOT_INITIALIZED, (result as UpdateResult.Error).error.code)
        SelfUpdateKit.startDownload()
        SelfUpdateKit.cancelDownload()
        SelfUpdateKit.installUpdate()
        assertNull(SelfUpdateKit.getLatestUpdate())
        assertEquals(UpdateState.Type.IDLE, SelfUpdateKit.getState().type)
    }

    @Test fun `state listeners get the current state and can be removed`() {
        SelfUpdateKit.initialize(app, config)
        assertTrue(SelfUpdateKit.isInitialized())
        val seen = mutableListOf<UpdateState.Type>()
        val listener = UpdateStateListener { seen += it.type }
        SelfUpdateKit.addStateListener(listener)
        SelfUpdateKit.addStateListener(listener)
        ShadowLooper.idleMainLooper()
        assertEquals("registered once", listOf(UpdateState.Type.IDLE), seen)
        SelfUpdateKit.removeStateListener(listener)
    }
}
