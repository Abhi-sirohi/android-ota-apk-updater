# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[semantic versioning](https://semver.org/).

## [Unreleased]

## [1.0.0] - 2026-12-23

First version. Requires Android 9 (API 28) or later.

### Added

- `selfupdate-core`: standard JSON contract, custom parsers, version policy, HTTP client with safe redirects.
- `selfupdate-android`: checks, `DownloadManager` downloads, checksum, identity and signature verification,
  `PackageInstaller` installation, state restoration, Java and Kotlin APIs.
- `selfupdate-compose`: optional `UpdatePrompt` and `UpdateDialog`.
- Java and Kotlin sample apps and a FastAPI reference backend.
