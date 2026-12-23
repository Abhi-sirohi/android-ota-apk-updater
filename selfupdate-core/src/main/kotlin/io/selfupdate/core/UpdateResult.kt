package io.selfupdate.core

/** Outcome of an update check. */
public sealed class UpdateResult {

    /** A newer version exists. [UpdateInfo.isMandatory] holds the effective update policy. */
    public class Available(public val updateInfo: UpdateInfo) : UpdateResult() {
        override fun toString(): String = "Available($updateInfo)"
    }

    /** The installed version is the latest one. */
    public object UpToDate : UpdateResult() {
        override fun toString(): String = "UpToDate"
    }

    /** The check failed. */
    public class Error(public val error: UpdateError) : UpdateResult() {
        override fun toString(): String = "Error($error)"
    }
}

/** Receives the outcome of an update check. Exactly one method is called, on the main thread. */
public interface UpdateCallback {
    /** A newer version exists. [UpdateInfo.isMandatory] holds the effective update policy. */
    public fun onUpdateAvailable(updateInfo: UpdateInfo)

    /** The installed version is the latest one. */
    public fun onUpToDate()

    /** The check failed. */
    public fun onError(error: UpdateError)
}
