package com.example.consumer

import io.selfupdate.android.SelfUpdateKit
import io.selfupdate.core.UpdateResult

suspend fun describeUpdate(): String = when (val result = SelfUpdateKit.checkForUpdates()) {
    is UpdateResult.Available -> result.updateInfo.versionName
    is UpdateResult.UpToDate -> "up to date"
    is UpdateResult.Error -> result.error.message
}
