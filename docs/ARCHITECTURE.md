# Architecture

## Modules

| Module | Type | Responsibility |
|---|---|---|
| `selfupdate-core` | JVM library | Models, configuration, JSON contract, version policy, state machine, HTTP client |
| `selfupdate-android` | Android library | `SelfUpdateKit`, engine, downloads, verification, installation. **What apps depend on** |
| `selfupdate-compose` | Android library | Optional Compose UI |
| `sample-java`, `sample-kotlin` | Apps | Integration with XML views and with Compose |
| `sample-backend` | FastAPI | Reference server; nothing depends on it |
| `consumer-test` | Separate build | Uses the published artifacts like an external project |

`selfupdate-core` has no Android dependency, which keeps it testable in milliseconds and makes accidental UI or
platform coupling impossible. Declarations shared between modules but not meant for apps are marked
`@InternalSelfUpdateApi`, which is a compiler error to use without opting in.

## Overview

```mermaid
flowchart TB
    subgraph Host app
        UI[Your UI]
        Prompt["selfupdate-compose (optional)"]
    end
    subgraph selfupdate-android
        Kit[SelfUpdateKit] --> Engine[Update engine]
        Engine --> DM[DownloadManager]
        Engine --> Verify[APK verifier]
        Engine --> Install[PackageInstaller]
    end
    subgraph selfupdate-core
        Client[HTTP client and parsers]
        Policy[Version policy and state machine]
    end
    UI --> Kit
    Prompt --> Kit
    Engine --> Client
    Engine --> Policy
    Client --> Server[(Your backend)]
```

## Flow

1. `UpdateClient` requests the metadata, following and checking redirects itself.
2. `UpdatePolicy` compares version codes and determines whether the update is mandatory.
3. `UpdateClient` resolves the redirects of the download URL. `DownloadManager` gets the final URL.
4. The engine polls the download twice a second while the process lives. The download itself runs in a
   system process and continues without it; its ID is stored and picked up on the next start.
5. The file is copied to the app's private cache, checked for size, SHA-256, package, version and signer, and
   the system's copy is deleted.
6. On `installUpdate`, the private copy is verified again and streamed to a `PackageInstaller` session.
7. On the next start, the engine sees the new version, deletes leftovers and reports `Completed`.

## States

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Checking
    Checking --> UpToDate
    Checking --> UpdateAvailable
    UpdateAvailable --> DownloadQueued
    DownloadQueued --> Downloading
    Downloading --> Verifying
    Verifying --> ReadyToInstall
    ReadyToInstall --> Installing
    Installing --> Completed
```

Checks can also end in `Failed`; downloads and installations in `Failed` or `Cancelled`. Both can be retried.

## Decisions

**Private copy.** `DownloadManager` can only write to external storage, which other apps can modify on older
Android versions. Verifying a file there leaves a window in which it can be swapped. The price is that the APK
temporarily needs its size twice.

**Own redirect handling.** `DownloadManager` follows redirects itself and sends the custom headers to every
target, which would leak tokens to a CDN. Resolving first allows each hop to be checked and headers to be dropped
when the origin changes. It costs one extra request.

**`PackageInstaller` sessions by default.** The older installer activity never reports what happened. It
remains available as `InstallMethod.INSTALLER_ACTIVITY` for devices with a faulty session implementation, using a
`content://` URI.

**One task at a time.** All engine state is confined to a dispatcher that runs one coroutine at a time. The state
machine rejects impossible transitions, so checking while downloading, for example, fails with
`OPERATION_IN_PROGRESS` instead of corrupting anything. Repeated checks and downloads join the running one.

**Suspending functions as synthetic members.** `checkForUpdates()` works in Kotlin without an extra import, while
Java does not see it. A test enforces that no coroutine type is visible to Java.

**Hand-written JSON mapping.** Using the JSON tree instead of generated serializers gives precise messages for
missing and mistyped fields and needs no compiler plugin.

**No WorkManager, `lifecycle-process`, Retrofit or logging framework.** `DownloadManager` provides the background
work, and one small `ActivityLifecycleCallbacks` class detects the app coming to the foreground.

**Conservative dependency versions.** The versions a library declares are minimums for every user. The SDK is
built with current tools, but targets Kotlin language and standard library 2.2, `compileSdk` 36, and the newest
library versions that work with both. `consumer-test` guards this.

## Deprecated Android APIs

`PackageInfo.signatures`, `PackageInfo.versionCode` and `GET_SIGNATURES` are used below API 28, where nothing else
exists. `GET_SIGNATURES` is also set on newer versions, because API 28 only reads the certificates of an APK *file*
when it is. All signers are compared, which avoids the known weakness of checking only the first.

## Signature rule

An APK is accepted if its set of signers equals the installed app's, or if both have a single signer and the
installed certificate is part of the APK's key rotation history. This mirrors Android's own rule, which the system
applies again. It is slightly stricter: returning to a key that was rotated away is refused. Rotation history is
only available from API 28.

## Managed devices

Device owners, profile owners and apps with privileged system permissions can install packages without
confirmation. Since Android 12, some apps may also update themselves without a prompt if they installed
themselves and hold `UPDATE_PACKAGES_WITHOUT_USER_ACTION`. The SDK deliberately implements neither and always lets
Android ask. Organizations that manage devices should distribute updates through their device management.

## Testing

| What | Where |
|---|---|
| Parsing, policy, states, networking | `selfupdate-core` unit tests with MockWebServer |
| Engine: races, cancellation, process death, retries | `UpdateEngineTest`, with a fake downloader and installer |
| Android adapters | Robolectric tests |
| Real `DownloadManager` and `PackageManager` | `DeviceTest`, on a device or emulator |
| Java compatibility | `JavaCoreApiTest`, `JavaAndroidApiTest`, `sample-java` |
| Published artifacts | `consumer-test` |

The system's installation dialog is not automated in this repository. The release checklist contains a manual run.
