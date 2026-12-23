# Troubleshooting

Start with `error.toString()`, which contains no secrets, and logcat lines tagged `SelfUpdateKit`.

## Checking

**`NOT_INITIALIZED`** – Call `SelfUpdateKit.initialize()` in `Application.onCreate`, and register the class
with `android:name` in the manifest.

**`NETWORK_ERROR` with an `http://` URL** – Android blocks cleartext traffic by default. Besides
`setAllowInsecureHttp(true)`, a test build needs a network security configuration; see
[the sample's](sample-java/src/main/res/xml/network_security_config.xml).

**`NETWORK_ERROR` for a server on the local network** – Android 17 restricts local network access for apps
targeting API 37, which then need a runtime permission. This does not affect servers on the internet.

**`APP_ID_MISMATCH`** – The response or configuration names another application ID. Check
`applicationIdSuffix` in debug builds.

**Automatic checks do not run** – They run at most once per interval (one hour by default), and not after
`setAutomaticChecksEnabled(false)`. Failures of automatic checks are silent by design. Ignored versions are
only reported by manual checks.

## Downloading

**The state stays `DOWNLOAD_QUEUED`** – The system is waiting for a suitable network; check
`setAllowMeteredDownload` and roaming, battery saver and data saver.

**`UNAUTHORIZED` although the check works** – Custom headers are only sent to the origin of the update URL.
For files on another host use pre-signed URLs. These may also have expired; check again before downloading.

**`DOWNLOAD_FAILED`: "The system download service failed"** – The system app "Download Manager" is disabled.
Enable it in the system settings.

**`CHECKSUM_MISMATCH`** – The served file is not the one that was hashed. Compare
`curl -sL "$URL" | shasum -a 256` with the metadata, and look for a stale CDN cache.

**`SIGNATURE_MISMATCH`** – The update is signed with another key. A frequent cause is a debug build updating to
a release build. Compare `apksigner verify --print-certs old.apk` and `new.apk`.

**`VERSION_MISMATCH`** – `versionCode` in the metadata differs from the APK. Per-ABI builds often change it.

## Installing

**`INSTALL_PERMISSION_REQUIRED`** – Open `createInstallPermissionIntent()`. If the switch is disabled, a work
profile or device administrator forbids it.

**No confirmation appears** – Android suppresses it when the app is in the background. Call `installUpdate()`
while an activity is visible. It is safe to call again.

**Google Play Protect asks to scan the app** – This is normal for apps it has not seen. The state stays
`INSTALLING` until the user decides; if the user declines, the result is a cancellation or failure.

**Installation is blocked on newer devices** – Google is introducing developer verification, under which
certified devices only install apps from registered developers, region by region. See
<https://developer.android.com/developer-verification> for the current status.

**`onInstalled` is never called** – Android stops the app while replacing it. Look for `COMPLETED` on the next
launch.

**The manifest merger reports a conflict** – The SDK uses its own provider class and the authority
`${applicationId}.selfupdate.files`, so it does not clash with a `FileProvider` in your app. Check whether
another entry uses this authority.
