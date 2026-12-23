package io.selfupdate.android.internal

import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateException
import io.selfupdate.core.UpdateInfo
import java.io.File

/** Checks that an APK is a genuine update of the installed application. */
internal class ApkVerifier(
    private val inspector: PackageInspector,
    private val verifyChecksum: Boolean,
) {
    /** Throws [UpdateException] unless [file] is exactly the release described by [info]. */
    fun verify(file: File, info: UpdateInfo) {
        val expected = info.sha256
        if (verifyChecksum && expected != null && sha256(file) != expected) {
            fail(UpdateErrorCode.CHECKSUM_MISMATCH, "The APK's SHA-256 does not match the release metadata")
        }
        val apk = inspector.archive(file)
            ?: fail(UpdateErrorCode.INVALID_APK, "The downloaded file is not a valid signed APK")
        val installed = inspector.installed()
        if (apk.packageName != installed.packageName) {
            fail(
                UpdateErrorCode.APP_ID_MISMATCH,
                "The APK is for '${apk.packageName}', expected '${installed.packageName}'",
            )
        }
        if (apk.versionCode != info.versionCode) {
            fail(
                UpdateErrorCode.VERSION_MISMATCH,
                "The APK has versionCode ${apk.versionCode}, the metadata says ${info.versionCode}",
            )
        }
        if (!isCompatible(installed, apk)) {
            fail(
                UpdateErrorCode.SIGNATURE_MISMATCH,
                "The APK is signed with a different certificate than the installed application",
            )
        }
    }

    /**
     * Mirrors Android's update rule: the same signer set, or, for a single signer, a certificate
     * whose rotation lineage contains the installed one. The system repeats the authoritative check.
     */
    private fun isCompatible(installed: PackageFacts, apk: PackageFacts): Boolean =
        installed.currentSigners == apk.currentSigners ||
            (
                installed.currentSigners.size == 1 && apk.currentSigners.size == 1 &&
                    installed.currentSigners.single() in apk.signerHistory
                )

    private fun fail(code: UpdateErrorCode, message: String): Nothing =
        throw UpdateException(UpdateError(code, message))
}
