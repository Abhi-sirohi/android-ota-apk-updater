package io.selfupdate.core

/** Stable, machine-readable reasons an operation can fail. New values may be added in minor releases. */
public enum class UpdateErrorCode {
    /** The server could not be reached or the connection was lost. */
    NETWORK_ERROR,

    /** The server did not answer within the configured timeout. */
    REQUEST_TIMEOUT,

    /** The server answered with an HTTP error. See [UpdateError.httpStatus]. */
    HTTP_ERROR,

    /** The server answered with HTTP 401 or 403. */
    UNAUTHORIZED,

    /** The server answered with HTTP 429. See [UpdateError.retryAfterMillis]. */
    RATE_LIMITED,

    /** The response was not valid JSON, or a field was missing or malformed. */
    INVALID_RESPONSE,

    /** The response uses a `schemaVersion` this SDK version does not understand. */
    UNSUPPORTED_SCHEMA,

    /** The metadata, the configuration or the downloaded APK belongs to a different application. */
    APP_ID_MISMATCH,

    /** A URL was malformed, used a forbidden scheme, or redirected to one that did. */
    INVALID_DOWNLOAD_URL,

    /** A download or installation was requested but no update is available. */
    NO_UPDATE_AVAILABLE,

    /** The APK could not be downloaded. */
    DOWNLOAD_FAILED,

    /** The APK's SHA-256 does not match the metadata, or a required checksum is missing. */
    CHECKSUM_MISMATCH,

    /** The downloaded file is not a valid APK. */
    INVALID_APK,

    /** The APK's version code differs from the metadata. */
    VERSION_MISMATCH,

    /** The APK is signed by a different identity than the installed application. */
    SIGNATURE_MISMATCH,

    /** The user has not allowed this app to install packages. */
    INSTALL_PERMISSION_REQUIRED,

    /** The system installer rejected or could not complete the installation. */
    INSTALLATION_FAILED,

    /** The user or the host application cancelled the operation. */
    OPERATION_CANCELLED,

    /** A conflicting operation is already running. */
    OPERATION_IN_PROGRESS,

    /** There is not enough storage, or storage is unavailable. */
    STORAGE_ERROR,

    /** The SDK was used before it was initialized. */
    NOT_INITIALIZED,

    /** An unexpected failure. See [UpdateError.cause]. */
    UNKNOWN,
}

/**
 * A structured failure.
 *
 * @property code stable error code to branch on.
 * @property message human-readable English description intended for logs, not for end users.
 * @property cause underlying exception, if any.
 * @property isRecoverable whether retrying the same operation later, or after user action, can succeed.
 * @property httpStatus HTTP status, or `null` if the failure was not an HTTP response.
 * @property serverErrorCode `error.code` from the standard error body, if the server supplied one.
 * @property retryAfterMillis delay requested by the server through `Retry-After`, if any.
 */
public class UpdateError @JvmOverloads constructor(
    public val code: UpdateErrorCode,
    public val message: String,
    public val cause: Throwable? = null,
    public val isRecoverable: Boolean = code.recoverableByDefault,
    public val httpStatus: Int? = null,
    public val serverErrorCode: String? = null,
    public val retryAfterMillis: Long? = null,
) {
    override fun toString(): String = buildString {
        append("UpdateError(").append(code)
        httpStatus?.let { append(", http=").append(it) }
        serverErrorCode?.let { append(", serverCode=").append(it) }
        append(", recoverable=").append(isRecoverable).append("): ").append(message)
    }
}

private val UpdateErrorCode.recoverableByDefault: Boolean
    get() = when (this) {
        UpdateErrorCode.NETWORK_ERROR,
        UpdateErrorCode.REQUEST_TIMEOUT,
        UpdateErrorCode.RATE_LIMITED,
        UpdateErrorCode.DOWNLOAD_FAILED,
        UpdateErrorCode.CHECKSUM_MISMATCH,
        UpdateErrorCode.INSTALL_PERMISSION_REQUIRED,
        UpdateErrorCode.OPERATION_CANCELLED,
        UpdateErrorCode.OPERATION_IN_PROGRESS,
        UpdateErrorCode.STORAGE_ERROR,
        -> true

        else -> false
    }

/** Carries an [UpdateError] through code that signals failure by throwing. */
public class UpdateException(public val error: UpdateError) : Exception(error.message, error.cause)
