package io.selfupdate.android.internal

import android.util.AtomicFile
import android.util.Log
import io.selfupdate.core.StandardResponseParser
import io.selfupdate.core.UpdateInfo
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Properties

/**
 * Small persistent state that outlives the process. Kept in `noBackupFilesDir`, because download IDs
 * and files are meaningless on another device. Every property may do disk I/O.
 */
internal class UpdateStore(file: File) {
    private val storage = AtomicFile(file)
    private val values: Properties by lazy(::load)

    var latest: UpdateInfo? by info("latest")

    /** Release whose verified APK is staged. */
    var verified: UpdateInfo? by info("verified")

    /** Active system download. */
    var download: Pair<Long, UpdateInfo>?
        get() {
            val id = get("downloadId")?.toLongOrNull() ?: return null
            return parse(get("downloadInfo"))?.let { id to it }
        }
        set(value) = put(
            "downloadId" to value?.first?.toString(),
            "downloadInfo" to value?.second?.let(StandardResponseParser::encode),
        )

    var ignoredVersion: Long
        get() = get("ignoredVersion")?.toLongOrNull() ?: 0
        set(value) = put("ignoredVersion" to value.toString())

    var lastCheckMillis: Long
        get() = get("lastCheck")?.toLongOrNull() ?: 0
        set(value) = put("lastCheck" to value.toString())

    var automaticChecksEnabled: Boolean
        get() = get("automaticChecks") != "false"
        set(value) = put("automaticChecks" to value.toString())

    private fun get(key: String): String? = synchronized(FILE_LOCK) { values.getProperty(key) }

    private fun put(vararg entries: Pair<String, String?>): Unit = synchronized(FILE_LOCK) {
        for ((key, value) in entries) if (value == null) values.remove(key) else values.setProperty(key, value)
        try {
            val output = storage.startWrite()
            try {
                values.store(output, null)
                storage.finishWrite(output)
            } catch (e: IOException) {
                storage.failWrite(output)
                throw e
            }
        } catch (e: IOException) {
            // Losing this file only costs a repeated check or download.
            Log.w(TAG, "Could not persist the update state", e)
        }
    }

    private fun load() = Properties().apply {
        try {
            storage.openRead().use(::load)
        } catch (_: FileNotFoundException) {
            // First run.
        } catch (e: Exception) {
            Log.w(TAG, "Discarding unreadable update state", e)
            clear()
        }
    }

    private fun parse(json: String?): UpdateInfo? = json?.let {
        runCatching { StandardResponseParser().parse(it) }.getOrNull()
    }

    private fun info(key: String) = object : kotlin.properties.ReadWriteProperty<UpdateStore, UpdateInfo?> {
        override fun getValue(thisRef: UpdateStore, property: kotlin.reflect.KProperty<*>) = parse(get(key))
        override fun setValue(thisRef: UpdateStore, property: kotlin.reflect.KProperty<*>, value: UpdateInfo?) =
            put(key to value?.let(StandardResponseParser::encode))
    }

    private companion object {
        /**
         * Shared by all instances: opening an [AtomicFile] deletes a write in progress, and two instances exist
         * for a moment when the SDK is initialized again.
         */
        val FILE_LOCK = Any()
    }
}

internal const val TAG = "SelfUpdateKit"
