package io.selfupdate.android.internal

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File

/** What verification needs to know about an installed package or an APK file. */
internal class PackageFacts(
    val packageName: String,
    val versionCode: Long,
    /** SHA-256 digests of the certificates that sign the package now. */
    val currentSigners: Set<String>,
    /** [currentSigners] plus the certificates they were rotated from. */
    val signerHistory: Set<String>,
)

internal interface PackageInspector {
    fun installed(): PackageFacts

    /** Reads an APK file, or returns `null` if it is not a valid, signed APK. */
    fun archive(file: File): PackageFacts?
}

internal class SystemPackageInspector(private val context: Context) : PackageInspector {

    override fun installed(): PackageFacts =
        checkNotNull(facts(context.packageManager.getPackageInfo(context.packageName, SIGNING_FLAGS))) {
            "The installed application has no readable signature"
        }

    override fun archive(file: File): PackageFacts? =
        context.packageManager.getPackageArchiveInfo(file.path, SIGNING_FLAGS)?.let(::facts)

    private fun facts(info: PackageInfo): PackageFacts? {
        val signing = info.signingInfo
        // Robolectric does not provide signingInfo, and apps use the SDK in their own unit tests.
        @Suppress("DEPRECATION")
        val current = if (signing != null) signing.apkContentsSigners else info.signatures
        val history = if (signing == null || signing.hasMultipleSigners()) current else signing.signingCertificateHistory
        if (current.isNullOrEmpty()) return null
        val currentDigests = current.mapTo(HashSet()) { sha256(it.toByteArray()) }
        return PackageFacts(
            packageName = info.packageName,
            versionCode = info.longVersionCode,
            currentSigners = currentDigests,
            signerHistory = currentDigests + history.orEmpty().map { sha256(it.toByteArray()) },
        )
    }

    private companion object {
        /** On API 28, getPackageArchiveInfo only collects certificates when GET_SIGNATURES is set. */
        @Suppress("DEPRECATION")
        @SuppressLint("PackageManagerGetSignatures") // All signers are compared, not just the first.
        const val SIGNING_FLAGS: Int = PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES
    }
}
