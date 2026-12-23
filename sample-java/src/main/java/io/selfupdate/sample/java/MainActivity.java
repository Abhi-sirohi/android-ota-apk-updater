package io.selfupdate.sample.java;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import io.selfupdate.android.InstallCallback;
import io.selfupdate.android.SelfUpdateKit;
import io.selfupdate.core.UpdateCallback;
import io.selfupdate.core.UpdateError;
import io.selfupdate.core.UpdateErrorCode;
import io.selfupdate.core.UpdateInfo;
import io.selfupdate.core.UpdateState;

/** A custom update screen built with XML layouts, driven by the SDK's state. */
public class MainActivity extends Activity {
    private static final int REQUEST_INSTALL_PERMISSION = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        this.<TextView>findViewById(R.id.version).setText(getString(R.string.installed_version,
                BuildConfig.VERSION_NAME, SelfUpdateKit.getInstalledVersionCode(this)));

        findViewById(R.id.check).setOnClickListener(v -> check());
        findViewById(R.id.download).setOnClickListener(v -> SelfUpdateKit.startDownload());
        findViewById(R.id.cancel).setOnClickListener(v -> SelfUpdateKit.cancelDownload());
        findViewById(R.id.install).setOnClickListener(v -> install());
        findViewById(R.id.ignore).setOnClickListener(v -> {
            UpdateInfo update = SelfUpdateKit.getLatestUpdate();
            if (update != null) {
                SelfUpdateKit.ignoreUpdate(update);
            }
        });
        // Unregistered automatically when the activity is destroyed.
        SelfUpdateKit.addStateListener(this, this::render);
    }

    private void check() {
        SelfUpdateKit.checkForUpdates(new UpdateCallback() {
            @Override
            public void onUpdateAvailable(UpdateInfo updateInfo) {
                toast("Found " + updateInfo.getVersionName());
            }

            @Override
            public void onUpToDate() {
                toast("Up to date");
            }

            @Override
            public void onError(UpdateError error) {
                toast(error.getCode().name());
            }
        });
    }

    private void install() {
        SelfUpdateKit.installUpdate(new InstallCallback() {
            @Override
            public void onInstallerLaunched() {
            }

            @Override
            public void onInstalled() {
            }

            @Override
            public void onFailed(UpdateError error) {
                if (error.getCode() == UpdateErrorCode.INSTALL_PERMISSION_REQUIRED) {
                    startActivityForResult(
                            SelfUpdateKit.createInstallPermissionIntent(MainActivity.this),
                            REQUEST_INSTALL_PERMISSION);
                }
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_INSTALL_PERMISSION && SelfUpdateKit.canRequestPackageInstalls(this)) {
            install();
        }
    }

    private void render(UpdateState state) {
        UpdateState.Type type = state.getType();
        UpdateInfo update = state.getUpdateInfo();
        UpdateError error = state.getError();
        this.<TextView>findViewById(R.id.state).setText(getString(R.string.state, type.name()));

        String details = "";
        if (error != null) {
            details = getString(R.string.error, error.getCode().name(), error.getMessage());
        } else if (update != null) {
            details = getString(update.isMandatory() ? R.string.required : R.string.available,
                    update.getVersionName(), update.getReleaseNotes());
        }
        this.<TextView>findViewById(R.id.details).setText(details);

        boolean downloading = type == UpdateState.Type.DOWNLOADING || type == UpdateState.Type.DOWNLOAD_QUEUED;
        ProgressBar progress = findViewById(R.id.progress);
        progress.setVisibility(downloading ? View.VISIBLE : View.GONE);
        if (state instanceof UpdateState.Downloading) {
            int percent = ((UpdateState.Downloading) state).getProgressPercent();
            progress.setIndeterminate(percent < 0);
            progress.setProgress(Math.max(percent, 0));
        } else {
            progress.setIndeterminate(true);
        }

        boolean canDownload = type == UpdateState.Type.UPDATE_AVAILABLE
                || ((type == UpdateState.Type.FAILED || type == UpdateState.Type.CANCELLED) && update != null);
        show(R.id.download, canDownload);
        show(R.id.cancel, downloading);
        show(R.id.install, type == UpdateState.Type.READY_TO_INSTALL || type == UpdateState.Type.INSTALLING);
        show(R.id.ignore, type == UpdateState.Type.UPDATE_AVAILABLE && !update.isMandatory());
    }

    private void show(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
