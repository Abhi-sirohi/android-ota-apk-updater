package io.selfupdate.android.internal

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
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

    @Suppress("DEPRECATION") // The replacements do not exist on API 24-27.
    private fun facts(info: PackageInfo): PackageFacts? {
        val signing = if (Build.VERSION.SDK_INT >= 28) info.signingInfo else null
        val current: Array<Signature>?
        val history: Array<Signature>?
        if (Build.VERSION.SDK_INT >= 28 && signing != null) {
            current = signing.apkContentsSigners
            history = if (signing.hasMultipleSigners()) current else signing.signingCertificateHistory
        } else {
            current = info.signatures
            history = current
        }
        if (current.isNullOrEmpty()) return null
        val currentDigests = current.mapTo(HashSet()) { sha256(it.toByteArray()) }
        return PackageFacts(
            packageName = info.packageName,
            versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong(),
            currentSigners = currentDigests,
            signerHistory = currentDigests + history.orEmpty().map { sha256(it.toByteArray()) },
        )
    }

    private companion object {
        /**
         * GET_SIGNATURES is needed below API 28, and also on API 28 itself, where
         * getPackageArchiveInfo only collects certificates when it is set.
         */
        @Suppress("DEPRECATION")
        @SuppressLint("PackageManagerGetSignatures") // All signers are compared, not just the first.
        val SIGNING_FLAGS: Int =
            PackageManager.GET_SIGNATURES or
                (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0)
    }
}
