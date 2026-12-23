"""Release metadata in SQLite and APK files on disk."""

import sqlite3
from collections.abc import Iterator
from contextlib import closing, contextmanager
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Release:
    app_id: str
    version_code: int
    version_name: str
    sha256: str
    file_size: int
    release_notes: str
    mandatory: bool
    min_supported_version: int | None
    published_at: str


class DuplicateRelease(Exception):
    pass


class ReleaseStore:
    def __init__(self, directory: Path) -> None:
        self._apks = directory / "apks"
        self._apks.mkdir(parents=True, exist_ok=True)
        self._database = directory / "releases.db"
        with self._connect() as db:
            db.execute(
                """CREATE TABLE IF NOT EXISTS releases (
                    app_id TEXT NOT NULL,
                    version_code INTEGER NOT NULL,
                    version_name TEXT NOT NULL,
                    sha256 TEXT NOT NULL,
                    file_size INTEGER NOT NULL,
                    release_notes TEXT NOT NULL,
                    mandatory INTEGER NOT NULL,
                    min_supported_version INTEGER,
                    published_at TEXT NOT NULL,
                    PRIMARY KEY (app_id, version_code))"""
            )

    @contextmanager
    def _connect(self) -> Iterator[sqlite3.Connection]:
        with closing(sqlite3.connect(self._database)) as db:
            db.row_factory = sqlite3.Row
            with db:  # Commits, or rolls back on an exception.
                yield db

    @property
    def upload_directory(self) -> Path:
        return self._apks

    def apk_path(self, release: Release) -> Path:
        return self._apks / f"{release.app_id}-{release.version_code}.apk"

    def add(self, release: Release, uploaded: Path) -> None:
        """Publishes a release; the metadata only becomes visible together with its file."""
        with self._connect() as db:
            try:
                db.execute(
                    "INSERT INTO releases VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    (
                        release.app_id, release.version_code, release.version_name, release.sha256,
                        release.file_size, release.release_notes, release.mandatory,
                        release.min_supported_version, release.published_at,
                    ),
                )
            except sqlite3.IntegrityError as error:
                raise DuplicateRelease from error
            uploaded.replace(self.apk_path(release))

    def update(self, release: Release) -> None:
        with self._connect() as db:
            db.execute(
                """UPDATE releases SET release_notes = ?, mandatory = ?, min_supported_version = ?
                   WHERE app_id = ? AND version_code = ?""",
                (
                    release.release_notes, release.mandatory, release.min_supported_version,
                    release.app_id, release.version_code,
                ),
            )

    def delete(self, release: Release) -> None:
        with self._connect() as db:
            db.execute(
                "DELETE FROM releases WHERE app_id = ? AND version_code = ?",
                (release.app_id, release.version_code),
            )
        self.apk_path(release).unlink(missing_ok=True)

    def app_ids(self) -> list[str]:
        with self._connect() as db:
            return [row[0] for row in db.execute("SELECT DISTINCT app_id FROM releases LIMIT 2")]

    def latest(self, app_id: str) -> Release | None:
        return self._one("app_id = ? ORDER BY version_code DESC LIMIT 1", app_id)

    def get(self, app_id: str, version_code: int) -> Release | None:
        return self._one("app_id = ? AND version_code = ?", app_id, version_code)

    def _one(self, condition: str, *values: object) -> Release | None:
        with self._connect() as db:
            row = db.execute(f"SELECT * FROM releases WHERE {condition}", values).fetchone()
        return Release(**{**dict(row), "mandatory": bool(row["mandatory"])}) if row else None
