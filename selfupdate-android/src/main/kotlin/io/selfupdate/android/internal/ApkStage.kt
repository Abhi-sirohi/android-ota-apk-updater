package io.selfupdate.android.internal

import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.UpdateInfo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * App-private directory holding the APK that is verified and installed.
 *
 * DownloadManager can only write to external storage, where other apps can modify files on older
 * Android versions. Copying first guarantees that the verified bytes are the installed bytes.
 */
internal class ApkStage(private val directory: File) {

    fun file(info: UpdateInfo): File = File(directory, "update-${info.versionCode}.apk")

    /** Replaces the staged APK with [input]. Throws [UpdateException]. */
    fun write(input: InputStream, info: UpdateInfo) {
        clear()
        val partial = File(directory, "download.part")
        try {
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
            val size = FileOutputStream(partial).use { output ->
                input.copyTo(output).also { output.fd.sync() }
            }
            val expected = info.fileSize
            if (expected != null && size != expected) {
                throw UpdateException(
                    UpdateError(
                        UpdateErrorCode.DOWNLOAD_FAILED,
                        "Downloaded $size bytes but the metadata says $expected",
                    ),
                )
            }
            if (!partial.renameTo(file(info))) throw IOException("Cannot rename $partial")
        } catch (e: IOException) {
            throw UpdateException(
                UpdateError(UpdateErrorCode.STORAGE_ERROR, "Could not store the APK; is the device full?", e),
            )
        } finally {
            partial.delete()
        }
    }

    fun clear() {
        directory.listFiles()?.forEach { it.delete() }
    }
}

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHex()
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
