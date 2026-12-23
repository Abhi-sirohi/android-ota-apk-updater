# Android OTA APK Updater

[![CI](https://github.com/Abhi-sirohi/android-ota-apk-updater/actions/workflows/ci.yml/badge.svg)](https://github.com/Abhi-sirohi/android-ota-apk-updater/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.abhi-sirohi/selfupdate-android)](https://central.sonatype.com/artifact/io.github.abhi-sirohi/selfupdate-android)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84.svg)

In-app updates for Android apps distributed outside Google Play. Host an APK and a small JSON file, and
your app can update itself.
The SDK's main class is `SelfUpdateKit`.

![The update dialog: update available, downloading, ready to install](docs/images/update-dialog.png)

- **Works with any server**, even a static file host
- **Java and Kotlin**, with callbacks, coroutines and `StateFlow`
- **Secure**: checks the SHA-256 and signing certificate before installing
- **Reliable**: downloads continue in the background, even if the app is closed
- **Your UI or ours**: build your own, or use the optional Compose dialog
- **Optional and mandatory updates**

> [!IMPORTANT]
> Google Play does not allow apps to update themselves this way. Use this only for apps you distribute yourself.

## Install

```kotlin
dependencies {
    implementation("io.github.abhi-sirohi:selfupdate-android:1.0.0")
    implementation("io.github.abhi-sirohi:selfupdate-compose:1.0.0") // Optional UI
}
```

Requires Android 9 (`minSdk` 28) or later and `compileSdk` 36. Permissions are added to your manifest automatically.

## Quick start

**1. Put a JSON file on your server**

```json
{
  "schemaVersion": 1,
  "appId": "com.example.myapp",
  "versionCode": 15,
  "versionName": "1.5.0",
  "downloadUrl": "https://example.com/app-1.5.0.apk",
  "sha256": "64-character SHA-256 of the APK",
  "releaseNotes": "Bug fixes and performance improvements"
}
```

[All fields](UPDATE_API_SPEC.md) · [Use your existing API](CUSTOM_BACKEND.md) · [Sample FastAPI server](FASTAPI_BACKEND.md)

**2. Initialize in your `Application`**

```kotlin
val config = SelfUpdateConfig.Builder()
    .setUpdateUrl("https://example.com/latest.json")
    .setCheckOnAppStart(true)
    .build()

SelfUpdateKit.initialize(this, config)
```

**3. Show the update**

With Compose, one line handles everything:

```kotlin
setContent {
    MyApp()
    UpdatePrompt()
}
```

Or build your own UI. In Java:

```java
SelfUpdateKit.checkForUpdates(new UpdateCallback() {
    @Override public void onUpdateAvailable(UpdateInfo update) {
        SelfUpdateKit.startDownload(); // Then call SelfUpdateKit.installUpdate()
    }
    @Override public void onUpToDate() { }
    @Override public void onError(UpdateError error) { }
});
```

Full guides: [Java](JAVA_INTEGRATION.md) · [Kotlin](KOTLIN_INTEGRATION.md). Complete apps:
[`sample-java`](sample-java) · [`sample-kotlin`](sample-kotlin).

## Good to know

- Android always asks the user to confirm an update. Silent installation is not possible for normal apps.
- Updates must be signed with the same key as the installed app.
- Only universal APKs are supported, not split APKs or app bundles.
- The SHA-256 shows that the file matches your JSON. The signing certificate is what protects users if your
  server is compromised, so never store your signing key there. [More on security](SECURITY.md)

## Documentation

[API specification](UPDATE_API_SPEC.md) ·
[Troubleshooting](TROUBLESHOOTING.md) ·
[Architecture](docs/ARCHITECTURE.md) ·
[Changelog](CHANGELOG.md) ·
[Publishing](MAVEN_CENTRAL_PUBLISHING.md)

## Contributing

Issues and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[MIT](LICENSE)
