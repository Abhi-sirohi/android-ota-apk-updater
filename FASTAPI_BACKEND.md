# FastAPI reference backend

[`sample-backend`](sample-backend) implements the [update API](UPDATE_API_SPEC.md) with SQLite and local
files. It is an example, not part of the SDK, which works with any server.

## Run

Python 3.11 or newer:

```bash
cd sample-backend
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
export SELFUPDATE_UPLOAD_TOKEN="$(openssl rand -hex 32)"
.venv/bin/uvicorn --factory app.main:create_app --port 8000
```

| Variable | Default | |
|---|---|---|
| `SELFUPDATE_UPLOAD_TOKEN` | none | Required for uploads and changes, which are disabled without it |
| `SELFUPDATE_DATA_DIR` | `data` | Database and APK files |
| `SELFUPDATE_BASE_URL` | from the request | Public URL used in `downloadUrl`; set it behind a proxy |

Interactive API documentation is at `http://localhost:8000/docs`.

## Publish a release

```bash
curl -H "Authorization: Bearer $SELFUPDATE_UPLOAD_TOKEN" \
     -F "file=@app-release.apk" \
     -F "releaseNotes=Bug fixes" \
     -F "mandatory=false" \
     -F "minSupportedVersion=10" \
     http://localhost:8000/api/v1/releases
```

The server reads the application ID and version **from the APK itself** and computes the size and SHA-256.

| Endpoint | Token | |
|---|---|---|
| `GET /api/v1/releases/latest` | no | Highest version code |
| `GET /api/v1/releases/{versionCode}` | no | One release |
| `GET /api/v1/releases/{versionCode}/download` | no | The APK, with range support |
| `POST /api/v1/releases` | yes | Upload |
| `PATCH /api/v1/releases/{versionCode}` | yes | Change `releaseNotes`, `mandatory`, `minSupportedVersion` |
| `DELETE /api/v1/releases/{versionCode}` | yes | Withdraw a release |

Add `?appId=com.example.myapp` when the server hosts several apps. Error codes: `RELEASE_NOT_FOUND`,
`APP_ID_REQUIRED`, `INVALID_REQUEST`, `INVALID_APK`, `APK_TOO_LARGE`, `VERSION_EXISTS`, `UNAUTHORIZED`,
`UPLOADS_DISABLED`, `NOT_FOUND`, `HTTP_ERROR`, `INTERNAL_ERROR`.

## Try it with the sample apps

With the server running and an emulator started, build an "update", upload it, then install the old version:

```bash
SELFUPDATE_BASE_URL=http://10.0.2.2:8000 .venv/bin/uvicorn --factory app.main:create_app --port 8000
```

```bash
./gradlew :sample-java:assembleDebug -PsampleVersion=2
```

```bash
curl -H "Authorization: Bearer $SELFUPDATE_UPLOAD_TOKEN" -F "file=@sample-java/build/outputs/apk/debug/sample-java-debug.apk" http://localhost:8000/api/v1/releases
```

```bash
./gradlew :sample-java:installDebug
```

`10.0.2.2` is your computer as seen from the emulator. For another address use `-PsampleServer=https://…`.

## Before production use

- Serve it over HTTPS behind a reverse proxy that limits request sizes and rates.
- Downloads are public here. Add authentication, or short-lived signed URLs, if your APKs are not.
- The APK's **signature is not checked** on upload. Run `apksigner verify --print-certs` in your release
  pipeline and compare the certificate. Devices reject APKs signed with another key in any case.
- Keep the app signing key away from this server.

## Test

```bash
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/pytest
```
