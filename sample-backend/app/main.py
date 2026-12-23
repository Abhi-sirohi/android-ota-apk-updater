"""Reference backend for the Android OTA APK Updater API. See FASTAPI_BACKEND.md."""

import hashlib
import hmac
import os
import re
import tempfile
from dataclasses import dataclass, replace
from datetime import datetime, timezone
from pathlib import Path
from typing import Annotated

from fastapi import Depends, FastAPI, File, Form, Header, Query, Request, UploadFile
from fastapi import Path as PathParameter
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel
from starlette.exceptions import HTTPException

from .apk import InvalidApk, read_apk
from .store import DuplicateRelease, Release, ReleaseStore

APK_MEDIA_TYPE = "application/vnd.android.package-archive"
APP_ID = re.compile(r"[A-Za-z]\w*(\.[A-Za-z]\w*)+", re.ASCII)
MAX_SQLITE_INTEGER = 2**63 - 1


@dataclass(frozen=True)
class Settings:
    data_directory: Path
    upload_token: str | None
    base_url: str | None = None
    max_apk_bytes: int = 500 * 1024 * 1024

    @staticmethod
    def from_environment() -> "Settings":
        return Settings(
            data_directory=Path(os.environ.get("SELFUPDATE_DATA_DIR", "data")),
            upload_token=os.environ.get("SELFUPDATE_UPLOAD_TOKEN") or None,
            base_url=os.environ.get("SELFUPDATE_BASE_URL") or None,
        )


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str) -> None:
        self.status, self.code, self.message = status, code, message


class ApiModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class ReleaseResponse(ApiModel):
    schema_version: int = 1
    app_id: str
    version_code: int
    version_name: str
    download_url: str
    sha256: str
    file_size: int
    release_notes: str
    mandatory: bool
    min_supported_version: int | None
    published_at: str


class ReleaseChanges(ApiModel):
    release_notes: str | None = None
    mandatory: bool | None = None
    min_supported_version: int | None = Field(default=None, ge=0, le=MAX_SQLITE_INTEGER)


AppIdQuery = Annotated[str | None, Query(alias="appId")]
VersionCode = Annotated[int, PathParameter(alias="versionCode", ge=1, le=MAX_SQLITE_INTEGER)]


def error_response(status: int, code: str, message: str, headers: dict[str, str] | None = None) -> JSONResponse:
    return JSONResponse({"error": {"code": code, "message": message}}, status, headers)


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_environment()
    store = ReleaseStore(settings.data_directory)
    app = FastAPI(title="Android OTA APK Updater sample backend", version="1.0.0")

    @app.exception_handler(ApiError)
    async def on_api_error(_: Request, error: ApiError) -> JSONResponse:
        headers = {"WWW-Authenticate": "Bearer"} if error.status == 401 else None
        return error_response(error.status, error.code, error.message, headers)

    @app.exception_handler(RequestValidationError)
    async def on_invalid_request(_: Request, error: RequestValidationError) -> JSONResponse:
        first = error.errors()[0]
        field = ".".join(str(part) for part in first["loc"])
        return error_response(400, "INVALID_REQUEST", f"{field}: {first['msg']}")

    @app.exception_handler(HTTPException)
    async def on_http_error(_: Request, error: HTTPException) -> JSONResponse:
        code = "NOT_FOUND" if error.status_code == 404 else "HTTP_ERROR"
        return error_response(error.status_code, code, str(error.detail))

    @app.exception_handler(Exception)
    async def on_unexpected_error(_: Request, __: Exception) -> JSONResponse:
        return error_response(500, "INTERNAL_ERROR", "Unexpected server error")

    def require_uploader(authorization: Annotated[str | None, Header()] = None) -> None:
        if settings.upload_token is None:
            raise ApiError(403, "UPLOADS_DISABLED", "Set SELFUPDATE_UPLOAD_TOKEN to manage releases")
        scheme, _, token = (authorization or "").partition(" ")
        if scheme.lower() != "bearer" or not hmac.compare_digest(
            token.encode(), settings.upload_token.encode()
        ):
            raise ApiError(401, "UNAUTHORIZED", "A valid bearer token is required")

    def resolve_app(app_id: str | None) -> str:
        if app_id is not None:
            return app_id
        known = store.app_ids()
        if len(known) > 1:
            raise ApiError(400, "APP_ID_REQUIRED", "This server hosts several apps; pass ?appId=")
        if not known:
            raise ApiError(404, "RELEASE_NOT_FOUND", "No release available")
        return known[0]

    def find(app_id: str | None, version_code: int | None) -> Release:
        resolved = resolve_app(app_id)
        release = store.latest(resolved) if version_code is None else store.get(resolved, version_code)
        if release is None:
            raise ApiError(404, "RELEASE_NOT_FOUND", "No release available for this application")
        return release

    def describe(release: Release, request: Request) -> ReleaseResponse:
        base = (settings.base_url or str(request.base_url)).rstrip("/")
        url = f"{base}/api/v1/releases/{release.version_code}/download?appId={release.app_id}"
        return ReleaseResponse(download_url=url, **vars(release))

    @app.get("/api/v1/releases/latest")
    def latest_release(request: Request, app_id: AppIdQuery = None) -> ReleaseResponse:
        return describe(find(app_id, None), request)

    @app.get("/api/v1/releases/{versionCode}")
    def get_release(request: Request, version_code: VersionCode, app_id: AppIdQuery = None) -> ReleaseResponse:
        return describe(find(app_id, version_code), request)

    @app.get("/api/v1/releases/{versionCode}/download")
    def download_release(version_code: VersionCode, app_id: AppIdQuery = None) -> FileResponse:
        release = find(app_id, version_code)
        return FileResponse(
            store.apk_path(release),
            media_type=APK_MEDIA_TYPE,
            filename=f"{release.app_id}-{release.version_code}.apk",
        )

    @app.post("/api/v1/releases", status_code=201, dependencies=[Depends(require_uploader)])
    def upload_release(
        request: Request,
        file: Annotated[UploadFile, File()],
        release_notes: Annotated[str, Form(alias="releaseNotes", max_length=20_000)] = "",
        mandatory: Annotated[bool, Form()] = False,
        min_supported_version: Annotated[
            int | None, Form(alias="minSupportedVersion", ge=0, le=MAX_SQLITE_INTEGER)
        ] = None,
    ) -> ReleaseResponse:
        # Written next to its destination so that publishing it is an atomic rename.
        with tempfile.NamedTemporaryFile(dir=store.upload_directory, suffix=".part", delete=False) as target:
            uploaded = Path(target.name)
            try:
                digest, size = hashlib.sha256(), 0
                while chunk := file.file.read(1024 * 1024):
                    size += len(chunk)
                    if size > settings.max_apk_bytes:
                        raise ApiError(413, "APK_TOO_LARGE", "The APK exceeds the size limit")
                    digest.update(chunk)
                    target.write(chunk)
                target.flush()
                apk = read_apk(uploaded)
                if not APP_ID.fullmatch(apk.app_id):
                    raise InvalidApk("The application ID is invalid")
                if min_supported_version is not None and min_supported_version > apk.version_code:
                    raise ApiError(400, "INVALID_REQUEST", "minSupportedVersion is above the release's versionCode")
                release = Release(
                    app_id=apk.app_id,
                    version_code=apk.version_code,
                    version_name=apk.version_name,
                    sha256=digest.hexdigest(),
                    file_size=size,
                    release_notes=release_notes,
                    mandatory=mandatory,
                    min_supported_version=min_supported_version,
                    published_at=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                )
                store.add(release, uploaded)
            except InvalidApk as error:
                raise ApiError(400, "INVALID_APK", str(error)) from error
            except DuplicateRelease as error:
                raise ApiError(409, "VERSION_EXISTS", "This versionCode is already published") from error
            finally:
                uploaded.unlink(missing_ok=True)
        return describe(release, request)

    @app.patch("/api/v1/releases/{versionCode}", dependencies=[Depends(require_uploader)])
    def edit_release(
        request: Request, version_code: VersionCode, changes: ReleaseChanges, app_id: AppIdQuery = None
    ) -> ReleaseResponse:
        given = changes.model_dump(exclude_unset=True)
        if given.get("release_notes", "") is None or given.get("mandatory", False) is None:
            raise ApiError(400, "INVALID_REQUEST", "releaseNotes and mandatory cannot be null")
        release = replace(find(app_id, version_code), **given)
        store.update(release)
        return describe(release, request)

    @app.delete("/api/v1/releases/{versionCode}", status_code=204, dependencies=[Depends(require_uploader)])
    def delete_release(version_code: VersionCode, app_id: AppIdQuery = None) -> None:
        store.delete(find(app_id, version_code))

    return app
