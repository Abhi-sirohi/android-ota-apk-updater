package io.selfupdate.core

/** Decides whether a release should be offered. Only version codes are compared, never names. */
public object UpdatePolicy {

    /** Returns whether [updateInfo] is newer than [installedVersionCode]. */
    @JvmStatic
    public fun isUpdateAvailable(installedVersionCode: Long, updateInfo: UpdateInfo): Boolean {
        require(installedVersionCode >= 0) { "installedVersionCode must not be negative" }
        return updateInfo.versionCode > installedVersionCode
    }

    /**
     * Returns whether installing [updateInfo] is compulsory: an update is available and it is either
     * flagged mandatory or the installed version is below `minSupportedVersion`.
     */
    @JvmStatic
    public fun isMandatory(installedVersionCode: Long, updateInfo: UpdateInfo): Boolean =
        isUpdateAvailable(installedVersionCode, updateInfo) &&
            (updateInfo.isMandatory || installedVersionCode < (updateInfo.minSupportedVersion ?: 0))

    /** Evaluates both rules and returns the result with the effective mandatory flag applied. */
    @JvmStatic
    public fun evaluate(installedVersionCode: Long, updateInfo: UpdateInfo): UpdateResult =
        if (isUpdateAvailable(installedVersionCode, updateInfo)) {
            val mandatory = isMandatory(installedVersionCode, updateInfo)
            UpdateResult.Available(updateInfo.toBuilder().setMandatory(mandatory).build())
        } else {
            UpdateResult.UpToDate
        }
}
