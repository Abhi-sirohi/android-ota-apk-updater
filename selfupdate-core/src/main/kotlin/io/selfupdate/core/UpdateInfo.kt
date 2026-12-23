package io.selfupdate.core

/**
 * Metadata describing one release. Every backend response, standard or custom, is converted to this
 * model.
 *
 * Instances are immutable; create them with [Builder].
 */
public class UpdateInfo private constructor(builder: Builder) {

    /** Android application ID, or `null` if a custom parser did not supply one. */
    public val appId: String? = builder.appId

    /** Numeric version, always positive. The only value used to compare versions. */
    public val versionCode: Long = builder.versionCode

    /** Human-readable version, for display only. */
    public val versionName: String = builder.versionName

    /** Absolute APK URL. */
    public val downloadUrl: String = builder.downloadUrl

    /** Lowercase hexadecimal SHA-256 of the APK, or `null` if the server did not supply it. */
    public val sha256: String? = builder.sha256?.lowercase()

    /** APK size in bytes, or `null` if unknown. */
    public val fileSize: Long? = builder.fileSize

    /** Release notes; empty if none were supplied. */
    public val releaseNotes: String = builder.releaseNotes

    /**
     * Whether the update is compulsory. On instances delivered by the SDK this is the *effective*
     * value: it is also `true` when the installed version is below [minSupportedVersion].
     */
    public val isMandatory: Boolean = builder.mandatory

    /** Oldest version code still supported, or `null` if the server declares none. */
    public val minSupportedVersion: Long? = builder.minSupportedVersion

    /** Publication timestamp exactly as sent by the server (ISO 8601 in the standard contract). */
    public val publishedAt: String? = builder.publishedAt

    /** Returns a builder pre-filled with this instance's values. */
    public fun toBuilder(): Builder = Builder()
        .setAppId(appId)
        .setVersionCode(versionCode)
        .setVersionName(versionName)
        .setDownloadUrl(downloadUrl)
        .setSha256(sha256)
        .setFileSize(fileSize)
        .setReleaseNotes(releaseNotes)
        .setMandatory(isMandatory)
        .setMinSupportedVersion(minSupportedVersion)
        .setPublishedAt(publishedAt)

    private fun fields(): List<Any?> = listOf(
        appId, versionCode, versionName, downloadUrl, sha256,
        fileSize, releaseNotes, isMandatory, minSupportedVersion, publishedAt,
    )

    override fun equals(other: Any?): Boolean =
        this === other || (other is UpdateInfo && fields() == other.fields())

    override fun hashCode(): Int = fields().hashCode()

    // The download URL is omitted because pre-signed URLs carry credentials in the query string.
    override fun toString(): String =
        "UpdateInfo(appId=$appId, versionCode=$versionCode, versionName=$versionName, mandatory=$isMandatory)"

    /** Builds [UpdateInfo]. [versionCode], [versionName] and [downloadUrl] are required. */
    public class Builder {
        internal var appId: String? = null
        internal var versionCode: Long = 0
        internal var versionName: String = ""
        internal var downloadUrl: String = ""
        internal var sha256: String? = null
        internal var fileSize: Long? = null
        internal var releaseNotes: String = ""
        internal var mandatory: Boolean = false
        internal var minSupportedVersion: Long? = null
        internal var publishedAt: String? = null

        /** Sets the application ID. If omitted, the configured application ID is assumed. */
        public fun setAppId(appId: String?): Builder = apply { this.appId = appId }

        /** Sets the numeric version; must be positive. */
        public fun setVersionCode(versionCode: Long): Builder = apply { this.versionCode = versionCode }

        /** Sets the display version; must not be blank. */
        public fun setVersionName(versionName: String): Builder = apply { this.versionName = versionName }

        /** Sets the absolute APK URL. */
        public fun setDownloadUrl(downloadUrl: String): Builder = apply { this.downloadUrl = downloadUrl }

        /** Sets the SHA-256 as 64 hexadecimal characters. */
        public fun setSha256(sha256: String?): Builder = apply { this.sha256 = sha256 }

        /** Sets the APK size in bytes; must be positive when present. */
        public fun setFileSize(fileSize: Long?): Builder = apply { this.fileSize = fileSize }

        /** Sets the release notes; `null` means none. */
        public fun setReleaseNotes(releaseNotes: String?): Builder =
            apply { this.releaseNotes = releaseNotes.orEmpty() }

        /** Sets whether the update is compulsory. */
        public fun setMandatory(mandatory: Boolean): Builder = apply { this.mandatory = mandatory }

        /** Sets the oldest supported version code; must not be negative when present. */
        public fun setMinSupportedVersion(minSupportedVersion: Long?): Builder =
            apply { this.minSupportedVersion = minSupportedVersion }

        /** Sets the publication timestamp. */
        public fun setPublishedAt(publishedAt: String?): Builder = apply { this.publishedAt = publishedAt }

        /**
         * Validates and creates the instance.
         *
         * @throws IllegalArgumentException if a required value is missing or a value is malformed.
         */
        public fun build(): UpdateInfo {
            require(appId == null || appId!!.isNotBlank()) { "appId must not be blank" }
            require(versionCode > 0) { "versionCode must be a positive number" }
            require(versionName.isNotBlank()) { "versionName must not be blank" }
            require(downloadUrl.isNotBlank()) { "downloadUrl must not be blank" }
            require(sha256?.matches(SHA256) != false) { "sha256 must be 64 hexadecimal characters" }
            require(fileSize.let { it == null || it > 0 }) { "fileSize must be a positive number" }
            require(minSupportedVersion.let { it == null || it >= 0 }) {
                "minSupportedVersion must not be negative"
            }
            return UpdateInfo(this)
        }
    }

    private companion object {
        val SHA256 = Regex("[0-9a-fA-F]{64}")
    }
}
