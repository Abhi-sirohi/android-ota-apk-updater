package io.selfupdate.core

/**
 * Converts a backend response to [UpdateInfo]. Implement this to use an existing API that does not
 * follow the standard JSON contract.
 *
 * Called on a background thread. Implementations must be thread-safe. Any exception is reported as
 * [UpdateErrorCode.INVALID_RESPONSE] unless it is an [UpdateParseException] with another code.
 */
public fun interface UpdateResponseParser {
    /** Parses the body of a successful (HTTP 2xx) response. */
    @Throws(UpdateParseException::class)
    public fun parse(responseBody: String): UpdateInfo
}

/** Thrown by an [UpdateResponseParser] that cannot interpret a response. */
public class UpdateParseException @JvmOverloads constructor(
    message: String,
    cause: Throwable? = null,
    /** Error code reported to the application. */
    public val code: UpdateErrorCode = UpdateErrorCode.INVALID_RESPONSE,
) : Exception(message, cause)
