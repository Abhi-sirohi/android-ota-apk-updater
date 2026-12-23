# Contributing

Thank you for helping. For larger changes, please open an issue first to agree on the direction. By
participating you accept the [code of conduct](CODE_OF_CONDUCT.md).

## Setup

You need JDK 21 and the Android SDK with API 37. Open the project in Android Studio or use the command line.

| Task | Command |
|---|---|
| Everything CI runs on the JVM | `./gradlew check assemble` |
| Tests on a device or emulator | `./gradlew :selfupdate-android:connectedDebugAndroidTest` |
| Backend tests | `cd sample-backend && pytest` |
| Test the published artifacts | `./gradlew publishToMavenLocal -Dmaven.repo.local=/tmp/m2`, then `./gradlew -p consumer-test assembleRelease checkNoCompose -PsdkRepository=/tmp/m2` |

## Guidelines

- Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) first.
- Add a test that fails without your change.
- Public API must be usable from Java without Kotlin types; extend `JavaCoreApiTest` or `JavaAndroidApiTest`.
  Mark coroutine-only members `@JvmSynthetic`.
- After an intended change to the public API of `selfupdate-core`, run
  `./gradlew :selfupdate-core:updateKotlinAbi` and commit the result. From 1.0 on, removing or changing public
  API needs a major version. The other modules are not covered by this check, so review them by hand.
- Each dependency version of a published module is a minimum forced on every user. Do not raise one without
  a reason.
- Never log URLs, headers or response bodies.
- Update the documentation and `CHANGELOG.md`.
