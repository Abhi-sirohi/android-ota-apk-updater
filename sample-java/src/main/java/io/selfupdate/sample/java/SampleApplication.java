package io.selfupdate.sample.java;

import android.app.Application;
import io.selfupdate.android.SelfUpdateKit;
import io.selfupdate.core.SelfUpdateConfig;

public class SampleApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        SelfUpdateConfig config = new SelfUpdateConfig.Builder()
                .setAppId(BuildConfig.APPLICATION_ID)
                .setUpdateUrl(BuildConfig.UPDATE_URL)
                .setCheckOnAppStart(true)
                .setAllowInsecureHttp(true) // Only for the local sample backend.
                .build();
        SelfUpdateKit.initialize(this, config);
    }
}
