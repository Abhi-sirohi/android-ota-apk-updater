import hashlib
import io
import struct
import zipfile

import pytest
from fastapi.testclient import TestClient

from app.main import Settings, create_app

AUTH = {"Authorization": "Bearer test-token"}
RELEASES = "/api/v1/releases"


def binary_manifest(app_id: str, version_code: int, version_name: str) -> bytes:
    """Encodes <manifest package=… android:versionCode=… android:versionName=…>."""
    strings = ["versionCode", "versionName", "package", "manifest", app_id, version_name]
    encoded, offsets = b"", []
    for text in strings:
        offsets.append(len(encoded))
        encoded += struct.pack("<H", len(text)) + text.encode("utf-16-le") + b"\0\0"
    encoded += b"\0" * (-len(encoded) % 4)
    start = 28 + 4 * len(strings)
    pool = struct.pack("<HHI5I", 1, 28, start + len(encoded), len(strings), 0, 0, start, 0)
    pool += struct.pack(f"<{len(strings)}I", *offsets) + encoded
    resources = struct.pack("<HHI2I", 0x0180, 8, 16, 0x0101021B, 0x0101021C)
    none = 0xFFFFFFFF
    attributes = [(0, none, 0x10, version_code), (1, 5, 0x03, 5), (2, 4, 0x03, 4)]
    body = struct.pack("<IIHHHHHH", none, 3, 20, 20, len(attributes), 0, 0, 0)
    for key, raw, kind, value in attributes:
        body += struct.pack("<IIIHBBI", none, key, raw, 8, 0, kind, value)
    element = struct.pack("<HHIII", 0x0102, 16, 16 + len(body), 1, none) + body
    content = pool + resources + element
    return struct.pack("<HHI", 3, 8, 8 + len(content)) + content


def apk(app_id: str = "com.example.app", version_code: int = 1, version_name: str = "1.0") -> bytes:
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w") as archive:
        archive.writestr("AndroidManifest.xml", binary_manifest(app_id, version_code, version_name))
    return output.getvalue()


@pytest.fixture
def client(tmp_path):
    settings = Settings(data_directory=tmp_path, upload_token="test-token", max_apk_bytes=100_000)
    return TestClient(create_app(settings), raise_server_exceptions=False)


def upload(client, content: bytes, headers=AUTH, **fields):
    return client.post(RELEASES, files={"file": ("app.apk", content)}, data=fields, headers=headers)


def assert_error(response, status: int, code: str):
    assert response.status_code == status, response.text
    assert response.json()["error"]["code"] == code
    assert response.json()["error"]["message"]


def test_publish_and_fetch(client):
    content = apk(version_code=15, version_name="1.5.0")
    response = upload(client, content, releaseNotes="Fixes", mandatory="true", minSupportedVersion="10")
    assert response.status_code == 201, response.text
    latest = client.get(f"{RELEASES}/latest").json()
    assert latest == response.json()
    published_at = latest.pop("publishedAt")
    assert published_at.endswith("Z")
    assert latest == {
        "schemaVersion": 1,
        "appId": "com.example.app",
        "versionCode": 15,
        "versionName": "1.5.0",
        "downloadUrl": "http://testserver/api/v1/releases/15/download?appId=com.example.app",
        "sha256": hashlib.sha256(content).hexdigest(),
        "fileSize": len(content),
        "releaseNotes": "Fixes",
        "mandatory": True,
        "minSupportedVersion": 10,
    }
    download = client.get(latest["downloadUrl"])
    assert download.content == content
    assert download.headers["content-type"] == "application/vnd.android.package-archive"
    partial = client.get(latest["downloadUrl"], headers={"Range": "bytes=0-0"})
    assert (partial.status_code, len(partial.content)) == (206, 1)


def test_latest_is_the_highest_version_code(client):
    for code in (9, 10, 2):
        assert upload(client, apk(version_code=code)).status_code == 201
    assert client.get(f"{RELEASES}/latest").json()["versionCode"] == 10
    assert client.get(f"{RELEASES}/2").json()["versionCode"] == 2


def test_apps_are_separate(client):
    assert_error(client.get(f"{RELEASES}/latest"), 404, "RELEASE_NOT_FOUND")
    upload(client, apk("com.a.app", 1))
    upload(client, apk("com.b.app", 2))
    assert_error(client.get(f"{RELEASES}/latest"), 400, "APP_ID_REQUIRED")
    assert client.get(f"{RELEASES}/latest?appId=com.a.app").json()["versionCode"] == 1
    assert_error(client.get(f"{RELEASES}/latest?appId=com.c.app"), 404, "RELEASE_NOT_FOUND")


def test_management_requires_the_token(client, tmp_path):
    for headers in ({}, {"Authorization": "Bearer wrong"}, {"Authorization": "Basic test-token"}):
        assert_error(upload(client, apk(), headers), 401, "UNAUTHORIZED")
        assert_error(client.delete(f"{RELEASES}/1", headers=headers), 401, "UNAUTHORIZED")
        assert_error(client.patch(f"{RELEASES}/1", json={}, headers=headers), 401, "UNAUTHORIZED")
    closed = TestClient(create_app(Settings(tmp_path / "x", upload_token=None)))
    assert_error(upload(closed, apk(), {"Authorization": "Bearer "}), 403, "UPLOADS_DISABLED")


def test_rejects_bad_uploads(client, tmp_path):
    not_an_apk = io.BytesIO()
    with zipfile.ZipFile(not_an_apk, "w") as archive:
        archive.writestr("readme.txt", "hi")
    broken_manifest = io.BytesIO()
    with zipfile.ZipFile(broken_manifest, "w") as archive:
        archive.writestr("AndroidManifest.xml", binary_manifest("com.a.b", 1, "1")[:90])
    for content in (
        b"text", not_an_apk.getvalue(), broken_manifest.getvalue(),
        apk(version_code=0), apk("../../etc/passwd"), apk("nodots"),
    ):
        assert_error(upload(client, content), 400, "INVALID_APK")
    assert_error(upload(client, b"x" * 100_001), 413, "APK_TOO_LARGE")
    assert_error(upload(client, apk(version_code=2), minSupportedVersion="3"), 400, "INVALID_REQUEST")
    assert_error(upload(client, apk(), minSupportedVersion="-1"), 400, "INVALID_REQUEST")
    assert list((tmp_path / "apks").iterdir()) == []


def test_rejects_a_duplicate_version_and_keeps_the_original(client):
    original = apk(version_name="original")
    upload(client, original)
    assert_error(upload(client, apk(version_name="other")), 409, "VERSION_EXISTS")
    assert client.get(f"{RELEASES}/1/download").content == original


def test_edit_and_delete(client):
    upload(client, apk(version_code=3), minSupportedVersion="1")
    changed = client.patch(f"{RELEASES}/3", json={"mandatory": True, "minSupportedVersion": None}, headers=AUTH)
    assert changed.json()["mandatory"] is True
    assert changed.json()["minSupportedVersion"] is None
    assert client.get(f"{RELEASES}/3").json() == changed.json()
    assert_error(client.patch(f"{RELEASES}/3", json={"mandatory": None}, headers=AUTH), 400, "INVALID_REQUEST")
    assert client.delete(f"{RELEASES}/3", headers=AUTH).status_code == 204
    assert_error(client.get(f"{RELEASES}/3/download"), 404, "RELEASE_NOT_FOUND")


def test_errors_use_the_standard_structure(client):
    assert_error(client.get("/nowhere"), 404, "NOT_FOUND")
    assert_error(client.get(f"{RELEASES}/abc"), 400, "INVALID_REQUEST")
    assert_error(client.get(f"{RELEASES}/{2**70}"), 400, "INVALID_REQUEST")
    assert_error(client.put(f"{RELEASES}/latest"), 405, "HTTP_ERROR")
