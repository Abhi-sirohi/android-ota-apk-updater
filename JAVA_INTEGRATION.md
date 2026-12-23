# Java integration

No Kotlin or coroutine knowledge is needed. All callbacks arrive on the main thread.
[`sample-java`](sample-java) is a complete app using XML layouts.

## 1. Initialize

```java
public class MyApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        SelfUpdateConfig config = new SelfUpdateConfig.Builder()
                .setAppId("com.example.myapp")          // Optional; defaults to the package name.
                .setUpdateUrl("https://example.com/api/v1/releases/latest")
                .setCheckOnAppStart(true)               // At most once per hour by default.
                .setRequireChecksum(true)               // Recommended if your server sends sha256.
                .build();
        SelfUpdateKit.initialize(this, config);
    }
}
```

`build()` throws `IllegalArgumentException` for an invalid configuration, so mistakes show up at once.
After that, the SDK reports failures through callbacks and states and does not throw. If your app uses
several processes, initialize the SDK in the main process only.

## 2. Check

```java
SelfUpdateKit.checkForUpdates(new UpdateCallback() {
    @Override
    public void onUpdateAvailable(UpdateInfo update) {
        showUpdate(update.getVersionName(), update.getReleaseNotes(), update.isMandatory());
    }

    @Override
    public void onUpToDate() { }

    @Override
    public void onError(UpdateError error) {
        if (error.isRecoverable()) offerRetry();
    }
});
```

`isMandatory()` already includes the `minSupportedVersion` rule. For a mandatory update, block your own UI
until it is installed; the SDK never closes your app. For an optional one, "later" means doing nothing, and
"ignore" is `SelfUpdateKit.ignoreUpdate(update)`, which hides that version from automatic checks.

## 3. Download

```java
SelfUpdateKit.startDownload(new DownloadCallback() {
    @Override
    public void onProgress(long downloadedBytes, long totalBytes) {
        progressBar.setProgress(UpdateState.percentOf(downloadedBytes, totalBytes)); // -1 if unknown
    }

    @Override
    public void onCompleted() { install(); } // Downloaded and verified.

    @Override
    public void onFailed(UpdateError error) { }
});
```

`SelfUpdateKit.cancelDownload()` stops it; `onFailed` then receives `OPERATION_CANCELLED`.

## 4. Install

Call this while your app is visible, ideally from a button.

```java
private void install() {
    SelfUpdateKit.installUpdate(new InstallCallback() {
        @Override public void onInstallerLaunched() { }
        @Override public void onInstalled() { } // Rarely seen: Android stops the app first.

        @Override
        public void onFailed(UpdateError error) {
            if (error.getCode() == UpdateErrorCode.INSTALL_PERMISSION_REQUIRED) {
                startActivityForResult(
                        SelfUpdateKit.createInstallPermissionIntent(MainActivity.this), REQUEST_PERMISSION);
            }
        }
    });
}

@Override
protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    // The settings screen returns no result, so ask the system.
    if (requestCode == REQUEST_PERMISSION && SelfUpdateKit.canRequestPackageInstalls(this)) install();
}
```

## Building your own UI from states

Instead of combining callbacks, render one state. It also covers downloads that continue after your activity
or process was recreated.

```java
SelfUpdateKit.addStateListener(this, state -> { // Removed when the activity is destroyed.
    switch (state.getType()) {
        case UPDATE_AVAILABLE: showOffer(state.getUpdateInfo()); break;
        case DOWNLOADING:      showProgress(((UpdateState.Downloading) state).getProgressPercent()); break;
        case READY_TO_INSTALL: showInstallButton(); break;
        case FAILED:           showError(state.getError()); break;
        default:               hideUpdateUi();
    }
});
```

Keep a `default` branch, and one for unknown error codes: minor releases may add values.
See [`MainActivity.java`](sample-java/src/main/java/io/selfupdate/sample/java/MainActivity.java) and
[`activity_main.xml`](sample-java/src/main/res/layout/activity_main.xml) for a full XML screen.

## Configuration

| Builder method | Default | |
|---|---|---|
| `setCheckOnInitialize` | `false` | Check when the SDK starts |
| `setCheckOnAppStart` | `false` | Check when the app comes to the foreground |
| `setAutomaticCheckInterval` | 1 hour | Minimum time between automatic checks |
| `setVerifyChecksum` | `true` | Verify `sha256` when present |
| `setRequireChecksum` | `false` | Reject releases without `sha256` |
| `addHeader`, `setHeaderProvider` | none | Fixed headers, or short-lived tokens fetched per request |
| `setConnectTimeout`, `setReadTimeout` | 15 s, 30 s | |
| `setRetryPolicy` | 3 attempts | Exponential backoff for checks and downloads |
| `setResponseParser` | standard contract | See [CUSTOM_BACKEND.md](CUSTOM_BACKEND.md) |
| `setAllowMeteredDownload`, `setAllowRoamingDownload` | `true`, `false` | |
| `setNotificationTitle` | app label | Title of the system download notification |
| `setInstallMethod` | `PACKAGE_INSTALLER` | `INSTALLER_ACTIVITY` cannot report a precise outcome |
| `setCleanupPolicy` | `AFTER_INSTALL` | Or also delete the APK after a declined installation |
| `setAllowInsecureHttp` | `false` | Local testing only |

Use `SelfUpdateKit.setAutomaticChecksEnabled(false)` for a user-facing "check automatically" switch.
