"""Reads the application ID and version from an APK using only the standard library.

An APK stores its manifest as binary XML: a string pool followed by a stream of elements. Only the
attributes of the root <manifest> element are needed here.
"""

import struct
import zipfile
from dataclasses import dataclass
from pathlib import Path

MAX_MANIFEST_BYTES = 10 * 1024 * 1024

_STRING_POOL = 0x0001
_XML = 0x0003
_RESOURCE_MAP = 0x0180
_START_ELEMENT = 0x0102
_UTF8_FLAG = 1 << 8
_TYPE_STRING = 0x03
# Attributes from the android: namespace are identified by resource ID, not by name.
_VERSION_CODE = 0x0101021B
_VERSION_NAME = 0x0101021C
_VERSION_CODE_MAJOR = 0x01010576


class InvalidApk(ValueError):
    """The file is not an APK this backend can serve."""


@dataclass(frozen=True)
class ApkInfo:
    app_id: str
    version_code: int
    version_name: str


def read_apk(path: Path) -> ApkInfo:
    try:
        with zipfile.ZipFile(path) as archive:
            entry = archive.getinfo("AndroidManifest.xml")
            if entry.file_size > MAX_MANIFEST_BYTES:
                raise InvalidApk("The manifest is too large")
            manifest = archive.read(entry)
    except (zipfile.BadZipFile, KeyError, NotImplementedError, RuntimeError, OSError) as error:
        raise InvalidApk("The file is not an APK") from error
    try:
        return _read_manifest(manifest)
    except (struct.error, IndexError, UnicodeDecodeError) as error:
        raise InvalidApk("The manifest is malformed") from error


def _read_manifest(data: bytes) -> ApkInfo:
    if struct.unpack_from("<H", data)[0] != _XML:
        raise InvalidApk("The manifest is not binary XML")
    strings: list[str] = []
    resource_ids: tuple[int, ...] = ()
    offset = 8
    while offset < len(data):
        kind, header_size, size = struct.unpack_from("<HHI", data, offset)
        if size < 8:
            raise InvalidApk("The manifest is malformed")
        if kind == _STRING_POOL:
            strings = _read_strings(data, offset, header_size)
        elif kind == _RESOURCE_MAP:
            resource_ids = struct.unpack_from(f"<{(size - header_size) // 4}I", data, offset + header_size)
        elif kind == _START_ELEMENT:
            return _read_root(data, offset + header_size, strings, resource_ids)
        offset += size
    raise InvalidApk("The manifest is empty")


def _read_strings(data: bytes, offset: int, header_size: int) -> list[str]:
    count, _, flags, strings_start, _ = struct.unpack_from("<5I", data, offset + 8)
    positions = struct.unpack_from(f"<{count}I", data, offset + header_size)
    return [_read_string(data, offset + strings_start + p, bool(flags & _UTF8_FLAG)) for p in positions]


def _read_string(data: bytes, at: int, utf8: bool) -> str:
    if utf8:
        at += 2 if data[at] & 0x80 else 1  # Skip the length in UTF-16 units.
        length = data[at]
        at += 1
        if length & 0x80:
            length = (length & 0x7F) << 8 | data[at]
            at += 1
        return data[at : at + length].decode("utf-8")
    (length,) = struct.unpack_from("<H", data, at)
    at += 2
    if length & 0x8000:
        length = (length & 0x7FFF) << 16 | struct.unpack_from("<H", data, at)[0]
        at += 2
    return data[at : at + length * 2].decode("utf-16-le")


def _read_root(data: bytes, at: int, strings: list[str], resource_ids: tuple[int, ...]) -> ApkInfo:
    _, name, start, size, count = struct.unpack_from("<IIHHH", data, at)
    if strings[name] != "manifest":
        raise InvalidApk("The manifest has an unexpected root element")
    values: dict[int | str, int | str] = {}
    for i in range(count):
        _, key, _, _, _, kind, value = struct.unpack_from("<IIIHBBI", data, at + start + i * size)
        name_or_id = resource_ids[key] if key < len(resource_ids) else strings[key]
        values[name_or_id] = strings[value] if kind == _TYPE_STRING else value

    app_id = values.get("package")
    version_code = values.get(_VERSION_CODE, 0)
    major = values.get(_VERSION_CODE_MAJOR, 0)
    if not isinstance(app_id, str) or not isinstance(version_code, int) or not isinstance(major, int):
        raise InvalidApk("The manifest has no usable package or versionCode")
    long_version = major << 32 | version_code
    if long_version <= 0:
        raise InvalidApk("versionCode must be positive")
    version_name = values.get(_VERSION_NAME)
    return ApkInfo(app_id, long_version, version_name if isinstance(version_name, str) else str(long_version))
