# Kotlin integration

[`sample-kotlin`](sample-kotlin) is a complete Compose app. Configuration options are listed in
[JAVA_INTEGRATION.md](JAVA_INTEGRATION.md#configuration).

## Initialize

```kotlin
class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SelfUpdateKit.initialize(
            this,
            SelfUpdateConfig.Builder()
                .setUpdateUrl("https://example.com/api/v1/releases/latest")
                .setCheckOnAppStart(true)
                .setHeaderProvider { mapOf("Authorization" to "Bearer ${tokens.current()}") }
                .build(),
        )
    }
}
```

The header provider runs on a background thread before every request and may refresh a token synchronously.

## Check

```kotlin
lifecycleScope.launch {
    when (val result = SelfUpdateKit.checkForUpdates()) {
        is UpdateResult.Available -> show(result.updateInfo)
        is UpdateResult.UpToDate -> Unit
        is UpdateResult.Error -> if (result.error.isRecoverable) offerRetry()
    }
}
```

## Observe

`stateFlow` always holds the current state, including downloads resumed from a previous process.

```kotlin
lifecycleScope.launch {
    repeatOnLifecycle(Lifecycle.State.STARTED) {
        SelfUpdateKit.stateFlow.collect { state ->
            when (state) {
                is UpdateState.UpdateAvailable -> showOffer(state.updateInfo)
                is UpdateState.Downloading -> showProgress(state.progressPercent) // -1 if unknown
                is UpdateState.ReadyToInstall -> showInstallButton()
                is UpdateState.Failed -> showError(state.error)
                else -> hideUpdateUi()
            }
        }
    }
}
```

Start the steps with `SelfUpdateKit.startDownload()` and `SelfUpdateKit.installUpdate()`; both accept the
optional callbacks described in the Java guide. To handle a missing permission:

```kotlin
if (SelfUpdateKit.canRequestPackageInstalls(context)) {
    SelfUpdateKit.installUpdate()
} else {
    permissionLauncher.launch(SelfUpdateKit.createInstallPermissionIntent(context))
}
```

## Compose UI

Add `selfupdate-compose` and place `UpdatePrompt()` next to your content, inside your theme. It covers the
offer, progress, permission, installation and retry, and cannot be dismissed for mandatory updates.

To control the flow yourself, use the stateless `UpdateDialog(state, actions)`. All texts are string
resources named `selfupdate_*`; override or translate them in your app.

The module uses Compose `collectAsState`. The rest of the SDK does not depend on Compose.
