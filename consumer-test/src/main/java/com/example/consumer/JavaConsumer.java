package com.example.consumer;

import android.content.Context;
import io.selfupdate.android.SelfUpdateKit;
import io.selfupdate.core.SelfUpdateConfig;
import io.selfupdate.core.UpdateCallback;
import io.selfupdate.core.UpdateError;
import io.selfupdate.core.UpdateInfo;

public final class JavaConsumer {
    public static void start(Context context) {
        SelfUpdateKit.initialize(context, new SelfUpdateConfig.Builder()
                .setUpdateUrl("https://example.com/api/v1/releases/latest").build());
        SelfUpdateKit.checkForUpdates(new UpdateCallback() {
            @Override
            public void onUpdateAvailable(UpdateInfo updateInfo) {
                SelfUpdateKit.startDownload();
            }

            @Override
            public void onUpToDate() {
            }

            @Override
            public void onError(UpdateError error) {
            }
        });
    }
}
