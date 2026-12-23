package io.selfupdate.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import androidx.test.core.app.ApplicationProvider;
import io.selfupdate.core.SelfUpdateConfig;
import io.selfupdate.core.UpdateCallback;
import io.selfupdate.core.UpdateError;
import io.selfupdate.core.UpdateErrorCode;
import io.selfupdate.core.UpdateInfo;
import io.selfupdate.core.UpdateState;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;

/** Compiles and runs the documented Java usage of the Android API. */
@RunWith(RobolectricTestRunner.class)
public class JavaAndroidApiTest {

    @Test
    public void wholeApiIsUsableFromJava() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SelfUpdateConfig config = new SelfUpdateConfig.Builder()
                .setAppId("com.example.not.this.app")
                .setUpdateUrl("https://example.invalid/api/v1/releases/latest")
                .build();
        SelfUpdateKit.initialize(context, config);

        AtomicReference<UpdateError> failure = new AtomicReference<>();
        SelfUpdateKit.checkForUpdates(new UpdateCallback() {
            @Override
            public void onUpdateAvailable(UpdateInfo updateInfo) {
                SelfUpdateKit.ignoreUpdate(updateInfo);
            }

            @Override
            public void onUpToDate() {
            }

            @Override
            public void onError(UpdateError error) {
                failure.set(error);
            }
        });
        long deadline = System.currentTimeMillis() + 5_000;
        while (failure.get() == null && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper();
            Thread.sleep(5);
        }
        assertNotNull("onError was not called", failure.get());
        assertEquals(UpdateErrorCode.APP_ID_MISMATCH, failure.get().getCode());
        assertEquals(UpdateState.Type.FAILED, SelfUpdateKit.getState().getType());

        SelfUpdateKit.startDownload(new DownloadCallback() {
            @Override
            public void onProgress(long downloadedBytes, long totalBytes) {
            }

            @Override
            public void onCompleted() {
            }

            @Override
            public void onFailed(UpdateError error) {
            }
        });
        SelfUpdateKit.cancelDownload();
        SelfUpdateKit.installUpdate(new InstallCallback() {
            @Override
            public void onInstallerLaunched() {
            }

            @Override
            public void onInstalled() {
            }

            @Override
            public void onFailed(UpdateError error) {
            }
        });
        SelfUpdateKit.setAutomaticChecksEnabled(true);
        if (!SelfUpdateKit.canRequestPackageInstalls(context)) {
            Intent intent = SelfUpdateKit.createInstallPermissionIntent(context);
            assertNotNull(intent);
        }

        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        SelfUpdateKit.addStateListener(activity, state -> { });
    }

    /** javac ignores synthetic members, so coroutine types must only appear on those. */
    @Test
    public void kotlinOnlyMembersAreHiddenFromJava() {
        for (Method method : SelfUpdateKit.class.getMethods()) {
            if (method.toGenericString().contains("kotlinx.coroutines")
                    || method.toGenericString().contains("kotlin.coroutines")) {
                assertFalse(method + " is visible from Java", !method.isSynthetic());
            }
        }
    }
}
