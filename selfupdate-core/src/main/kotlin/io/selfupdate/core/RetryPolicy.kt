package io.selfupdate.core

/**
 * Exponential backoff for transient failures (connection errors, timeouts, HTTP 429 and 5xx).
 *
 * @property maxAttempts total number of attempts, including the first one.
 * @property initialDelayMillis delay before the second attempt; doubled for each further attempt.
 * @property maxDelayMillis upper bound for a single delay. A server `Retry-After` longer than this is
 * not waited for; the error is reported instead.
 */
public class RetryPolicy @JvmOverloads constructor(
    public val maxAttempts: Int,
    public val initialDelayMillis: Long = 1_000,
    public val maxDelayMillis: Long = 30_000,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(initialDelayMillis >= 0) { "initialDelayMillis must not be negative" }
        require(maxDelayMillis >= initialDelayMillis) { "maxDelayMillis must be >= initialDelayMillis" }
    }

    /** Returns the delay after failed attempt number [attempt], which is 1-based. */
    public fun delayAfterAttempt(attempt: Int): Long {
        val factor = 1L shl (attempt - 1).coerceIn(0, 30)
        return if (initialDelayMillis > maxDelayMillis / factor) maxDelayMillis else initialDelayMillis * factor
    }

    public companion object {
        /** Three attempts with delays of one and two seconds. */
        @JvmField
        public val DEFAULT: RetryPolicy = RetryPolicy(maxAttempts = 3)

        /** A single attempt. */
        @JvmField
        public val NONE: RetryPolicy = RetryPolicy(maxAttempts = 1)
    }
}
