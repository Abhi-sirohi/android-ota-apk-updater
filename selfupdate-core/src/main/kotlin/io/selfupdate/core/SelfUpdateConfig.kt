package io.selfupdate.core

import io.selfupdate.core.internal.UrlRules
import java.util.concurrent.TimeUnit

/** Supplies HTTP headers for each request, for example short-lived access tokens. */
public fun interface HeaderProvider {
    /**
     * Returns the headers to add. Called on a background thread before every request, so it may
     * refresh a token synchronously.
     */
    public fun getHeaders(): Map<String, String>
}

/** How the verified APK is handed to Android. Both ask the user for confirmation. */
public enum class InstallMethod {
    /** `PackageInstaller` session. Reports cancellation and failure reasons. Recommended. */
    PACKAGE_INSTALLER,

    /** Installer activity opened with a `content://` URI. The outcome cannot be reported precisely. */
    INSTALLER_ACTIVITY,
}

/** When downloaded APKs are deleted. Rejected and superseded files are always deleted. */
public enum class CleanupPolicy {
    /** Delete once the update is installed; keep the APK if the user cancels, so they can retry. */
    AFTER_INSTALL,

    /** Additionally delete the APK when an installation is cancelled or fails. */
    AFTER_INSTALL_ATTEMPT,
}

/** SDK configuration. Immutable; create it with [Builder]. */
public class SelfUpdateConfig private constructor(builder: Builder) {
    /** Expected application ID, or `null` to use the host application's package name. */
    public val appId: String? = builder.appId

    /** Endpoint returning the latest release. */
    public val updateUrl: String = builder.updateUrl

    /** Whether to check as soon as the SDK is initialized. */
    public val isCheckOnInitialize: Boolean = builder.checkOnInitialize

    /** Whether to check when the app comes to the foreground. */
    public val isCheckOnAppStart: Boolean = builder.checkOnAppStart

    /** Minimum time between automatic checks. */
    public val automaticCheckIntervalMillis: Long = builder.automaticCheckIntervalMillis

    /** Whether the SHA-256 supplied by the server is verified. */
    public val isVerifyChecksum: Boolean = builder.verifyChecksum

    /** Whether releases without a SHA-256 are rejected. */
    public val isRequireChecksum: Boolean = builder.requireChecksum

    /** Whether `http://` URLs are accepted. */
    public val isAllowInsecureHttp: Boolean = builder.allowInsecureHttp

    /** Static headers. */
    public val headers: Map<String, String> = LinkedHashMap(builder.headers)

    /** Dynamic headers. */
    public val headerProvider: HeaderProvider? = builder.headerProvider

    /** Connection timeout. */
    public val connectTimeoutMillis: Long = builder.connectTimeoutMillis

    /** Maximum time between two received packets. */
    public val readTimeoutMillis: Long = builder.readTimeoutMillis

    /** Retry policy for metadata requests and downloads. */
    public val retryPolicy: RetryPolicy = builder.retryPolicy

    /** Response parser. */
    public val responseParser: UpdateResponseParser = builder.responseParser

    /** Whether downloads may use metered networks. */
    public val isAllowMeteredDownload: Boolean = builder.allowMeteredDownload

    /** Whether downloads may use roaming networks. */
    public val isAllowRoamingDownload: Boolean = builder.allowRoamingDownload

    /** Title of the system download notification, or `null` for the default. */
    public val notificationTitle: String? = builder.notificationTitle

    /** How the APK is handed to Android. */
    public val installMethod: InstallMethod = builder.installMethod

    /** When downloaded APKs are deleted. */
    public val cleanupPolicy: CleanupPolicy = builder.cleanupPolicy

    // Header values are secrets and must never be printed.
    override fun toString(): String =
        "SelfUpdateConfig(appId=$appId, headers=${headers.keys}, installMethod=$installMethod)"

    /** Builds [SelfUpdateConfig]. Only [setUpdateUrl] is required. */
    public class Builder {
        internal var appId: String? = null
        internal var updateUrl: String = ""
        internal var checkOnInitialize = false
        internal var checkOnAppStart = false
        internal var automaticCheckIntervalMillis = TimeUnit.HOURS.toMillis(1)
        internal var verifyChecksum = true
        internal var requireChecksum = false
        internal var allowInsecureHttp = false
        internal val headers = LinkedHashMap<String, String>()
        internal var headerProvider: HeaderProvider? = null
        internal var connectTimeoutMillis = 15_000L
        internal var readTimeoutMillis = 30_000L
        internal var retryPolicy = RetryPolicy.DEFAULT
        internal var responseParser: UpdateResponseParser = StandardResponseParser()
        internal var allowMeteredDownload = true
        internal var allowRoamingDownload = false
        internal var notificationTitle: String? = null
        internal var installMethod = InstallMethod.PACKAGE_INSTALLER
        internal var cleanupPolicy = CleanupPolicy.AFTER_INSTALL

        /** Sets the expected application ID. Defaults to the host application's package name. */
        public fun setAppId(appId: String): Builder = apply { this.appId = appId }

        /** Sets the URL returning the latest release. Required. */
        public fun setUpdateUrl(updateUrl: String): Builder = apply { this.updateUrl = updateUrl }

        /** Checks as soon as the SDK is initialized. Default `false`. */
        public fun setCheckOnInitialize(enabled: Boolean): Builder = apply { checkOnInitialize = enabled }

        /**
         * Checks whenever the app comes to the foreground, at most once per automatic check
         * interval. Default `false`.
         */
        public fun setCheckOnAppStart(enabled: Boolean): Builder = apply { checkOnAppStart = enabled }

        /** Sets the minimum time between automatic checks. Default one hour. */
        public fun setAutomaticCheckInterval(interval: Long, unit: TimeUnit): Builder =
            apply { automaticCheckIntervalMillis = unit.toMillis(interval) }

        /**
         * Verifies the SHA-256 when the server supplies one. Default `true`. Package identity and
         * signature are verified regardless.
         */
        public fun setVerifyChecksum(enabled: Boolean): Builder = apply { verifyChecksum = enabled }

        /** Rejects releases that have no SHA-256. Default `false`. Implies checksum verification. */
        public fun setRequireChecksum(required: Boolean): Builder = apply { requireChecksum = required }

        /**
         * Accepts `http://` URLs. Default `false`. For local testing only; Android's network
         * security configuration must permit cleartext traffic as well.
         */
        public fun setAllowInsecureHttp(allowed: Boolean): Builder = apply { allowInsecureHttp = allowed }

        /**
         * Adds a header to every request to the update URL's origin. Headers are also sent when the
         * APK is hosted on that origin, and never to another origin.
         */
        public fun addHeader(name: String, value: String): Builder = apply { headers[name] = value }

        /** Sets a provider evaluated before every request. Its values override static headers. */
        public fun setHeaderProvider(provider: HeaderProvider?): Builder = apply { headerProvider = provider }

        /** Sets the connection timeout. Default 15 seconds. */
        public fun setConnectTimeout(timeout: Long, unit: TimeUnit): Builder =
            apply { connectTimeoutMillis = unit.toMillis(timeout) }

        /** Sets the maximum time between two received packets. Default 30 seconds. */
        public fun setReadTimeout(timeout: Long, unit: TimeUnit): Builder =
            apply { readTimeoutMillis = unit.toMillis(timeout) }

        /** Sets the retry policy for metadata requests and downloads. */
        public fun setRetryPolicy(retryPolicy: RetryPolicy): Builder = apply { this.retryPolicy = retryPolicy }

        /** Sets a parser for backends that do not use the standard contract. */
        public fun setResponseParser(parser: UpdateResponseParser): Builder = apply { responseParser = parser }

        /** Allows downloads over metered networks. Default `true`. */
        public fun setAllowMeteredDownload(allowed: Boolean): Builder = apply { allowMeteredDownload = allowed }

        /** Allows downloads while roaming. Default `false`. */
        public fun setAllowRoamingDownload(allowed: Boolean): Builder = apply { allowRoamingDownload = allowed }

        /** Sets the title of the system download notification. Defaults to the app's label. */
        public fun setNotificationTitle(title: String?): Builder = apply { notificationTitle = title }

        /** Sets how the APK is handed to Android. */
        public fun setInstallMethod(method: InstallMethod): Builder = apply { installMethod = method }

        /** Sets when downloaded APKs are deleted. */
        public fun setCleanupPolicy(policy: CleanupPolicy): Builder = apply { cleanupPolicy = policy }

        /**
         * Validates and creates the configuration.
         *
         * @throws IllegalArgumentException if the update URL is missing, malformed or insecure, or
         * another value is invalid. These are programming errors, so they are reported immediately.
         */
        public fun build(): SelfUpdateConfig {
            require(updateUrl.isNotBlank()) { "updateUrl is required" }
            UrlRules.problemWith(updateUrl, allowInsecureHttp)?.let {
                throw IllegalArgumentException("Invalid updateUrl: $it")
            }
            require(appId == null || appId!!.isNotBlank()) { "appId must not be blank" }
            require(automaticCheckIntervalMillis >= 0) { "The automatic check interval must not be negative" }
            require(connectTimeoutMillis in 1..Int.MAX_VALUE && readTimeoutMillis in 1..Int.MAX_VALUE) {
                "Timeouts must be positive"
            }
            UrlRules.checkHeaders(headers)
            if (requireChecksum) verifyChecksum = true
            return SelfUpdateConfig(this)
        }
    }
}
