package io.selfupdate.sample.kotlin

import android.app.Application
import io.selfupdate.android.SelfUpdateKit
import io.selfupdate.core.SelfUpdateConfig

class SampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val config = SelfUpdateConfig.Builder()
            .setUpdateUrl(BuildConfig.UPDATE_URL)
            .setCheckOnAppStart(true)
            .setAllowInsecureHttp(true) // Only for the local sample backend.
            .build()
        SelfUpdateKit.initialize(this, config)
    }
}
