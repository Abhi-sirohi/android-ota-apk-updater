# Update API specification

Contract version: **1**. Only the *latest release* endpoint is required by the SDK. All responses are
UTF-8 JSON.

## Latest release

`GET /api/v1/releases/latest` → `200 OK`. The path is a recommendation; apps configure the full URL, which
may contain a query string such as `?appId=com.example.myapp`.

```json
{
  "schemaVersion": 1,
  "appId": "com.example.myapp",
  "versionCode": 15,
  "versionName": "1.5.0",
  "downloadUrl": "https://example.com/releases/app-1.5.0.apk",
  "sha256": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
  "fileSize": 25400000,
  "releaseNotes": "Bug fixes and performance improvements",
  "mandatory": false,
  "minSupportedVersion": 10,
  "publishedAt": "2026-12-23T10:00:00Z"
}
```

| Field | Type | Required | Default | Rules |
|---|---|---|---|---|
| `schemaVersion` | integer | yes | | Must be `1` |
| `appId` | string | yes | | Must equal the app's application ID |
| `versionCode` | integer | yes | | 1 to 2⁶³−1; the APK must have the same value |
| `versionName` | string | yes | | Not blank; display only |
| `downloadUrl` | string | yes | | Absolute `https://` URL without embedded credentials |
| `sha256` | string | recommended | none | 64 hexadecimal characters, any case |
| `fileSize` | integer | no | unknown | Positive; must match the APK exactly |
| `releaseNotes` | string | no | empty | Plain text |
| `mandatory` | boolean | no | `false` | |
| `minSupportedVersion` | integer | no | none | Zero or more |
| `publishedAt` | string | no | none | ISO 8601; passed through without validation |

- An optional field that is `null` counts as absent. Unknown fields are ignored.
- Types are strict: `"15"` is not a valid `versionCode`.
- A field that breaks a rule invalidates the whole response, including an optional one. A malformed
  `sha256` is never treated as a missing one.
- The response may be at most 1 MiB.

### How the SDK decides

An update is offered only if `versionCode` is **greater than** the installed version code. `versionName` is
never compared. The update is mandatory if `mandatory` is `true` or the installed version code is below
`minSupportedVersion`. Return the latest release even to clients that already have it; there is no separate
"no update" response.

## Errors

Use a matching HTTP status and this body. The SDK works without the body, but then has no `serverErrorCode`.

```json
{ "error": { "code": "RELEASE_NOT_FOUND", "message": "No release available for this application" } }
```

| Situation | `UpdateErrorCode` | Retried automatically |
|---|---|---|
| 400, 404, other 4xx | `HTTP_ERROR` | no |
| 401, 403 | `UNAUTHORIZED` | no |
| 429 | `RATE_LIMITED` | yes, honoring `Retry-After` in seconds |
| 5xx | `HTTP_ERROR` | yes |
| Timeout | `REQUEST_TIMEOUT` | yes |
| No connection | `NETWORK_ERROR` | yes |
| Invalid JSON, missing or malformed field | `INVALID_RESPONSE` | no |
| Other `schemaVersion` | `UNSUPPORTED_SCHEMA` | no |
| Other `appId` | `APP_ID_MISMATCH` | no |
| Forbidden URL or redirect | `INVALID_DOWNLOAD_URL` | no |

A `Retry-After` longer than the maximum retry delay (30 seconds by default) is reported instead of waited for.

## APK download

`downloadUrl` may point anywhere, including a CDN or a pre-signed URL.

- Before downloading, the SDK sends `GET` with `Range: bytes=0-0` to follow and check up to five redirects.
  Servers that ignore `Range` work too. The URL must therefore be usable **at least twice**.
- Custom headers are sent only while the origin (scheme, host and port) equals that of the update URL.
- Send `Content-Length` for progress, plus `ETag` and range support so that interrupted downloads can resume.
- Use the media type `application/vnd.android.package-archive`.

## Optional endpoints

Not called by the SDK; useful for tools and implemented by the reference backend.

- `GET /api/v1/releases/{versionCode}` returns one release in the same format.
- `GET /api/v1/releases/{versionCode}/download` returns the APK.

## Versioning

Adding optional fields does not change `schemaVersion`. Any change that would mislead an older SDK does.
Because installed apps cannot be changed, a server must keep serving version 1 at the URL they use.
