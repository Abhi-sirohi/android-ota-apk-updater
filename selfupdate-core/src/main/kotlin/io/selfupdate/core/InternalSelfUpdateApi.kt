package io.selfupdate.core

/**
 * Marks declarations shared between SelfUpdateKit modules. They are not part of the public API and
 * may change in any release.
 */
@RequiresOptIn(
    message = "Internal to SelfUpdateKit; may change without notice.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class InternalSelfUpdateApi
