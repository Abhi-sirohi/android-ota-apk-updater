package io.selfupdate.android.internal

import io.selfupdate.core.UpdateInfo
import io.selfupdate.core.internal.ResolvedDownload
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred

internal const val APP_ID = "com.example.app"

internal fun release(code: Long): UpdateInfo.Builder = UpdateInfo.Builder()
    .setAppId(APP_ID).setVersionCode(code).setVersionName("$code.0").setDownloadUrl("https://example.com/$code.apk")

internal fun facts(
    name: String = APP_ID,
    code: Long = 2,
    signers: Set<String> = setOf("a"),
    history: Set<String> = signers,
) = PackageFacts(name, code, signers, history)

internal class FakeInspector(
    @Volatile var installed: PackageFacts,
    @Volatile var archive: PackageFacts?,
) : PackageInspector {
    override fun installed() = installed
    override fun archive(file: File) = archive
}

internal class FakeDownloader : ApkDownloader {
    private val ids = AtomicLong()
    val statuses = ConcurrentHashMap<Long, DownloadStatus>()
    val enqueued = CopyOnWriteArrayList<ResolvedDownload>()
    val removed = CopyOnWriteArrayList<Long>()

    @Volatile var initialStatus: (Long) -> DownloadStatus = { DownloadStatus.Pending }
    @Volatile var content = "apk"

    override fun enqueue(download: ResolvedDownload): Long {
        enqueued += download
        return ids.incrementAndGet().also { statuses[it] = initialStatus(it) }
    }

    override fun status(id: Long) = statuses[id] ?: DownloadStatus.Missing
    override fun open(id: Long): InputStream = content.byteInputStream()
    override fun remove(id: Long) {
        removed += id
        statuses.remove(id)
    }
}

internal class FakeInstaller : ApkInstaller {
    val requests = CopyOnWriteArrayList<CompletableDeferred<InstallOutcome>>()

    override suspend fun install(apk: File, onLaunched: () -> Unit): InstallOutcome {
        check(apk.exists())
        val result = CompletableDeferred<InstallOutcome>()
        requests += result
        onLaunched()
        return result.await()
    }
}
