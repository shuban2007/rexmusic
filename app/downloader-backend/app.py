from __future__ import annotations

import asyncio
import base64
import importlib.util
import json
import os
import re
import secrets
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from contextlib import asynccontextmanager, closing
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple

from dotenv import load_dotenv
from fastapi import Depends, FastAPI, Header, HTTPException, WebSocket, WebSocketDisconnect, status
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, StreamingResponse
from pydantic import BaseModel, Field

load_dotenv()

API_TOKEN = os.getenv("REXMUSIC_API_TOKEN", "").strip()
DOWNLOAD_DIR = Path(os.getenv("REXMUSIC_DOWNLOAD_DIR", "./downloads")).resolve()
DB_PATH = Path(os.getenv("REXMUSIC_DB_PATH", "./rexmusic_jobs.db")).resolve()
MAX_CONCURRENT_JOBS = max(1, min(4, int(os.getenv("REXMUSIC_MAX_CONCURRENT_JOBS", "2"))))
DEFAULT_SPOTIFY_CLIENT_ID = os.getenv("REXMUSIC_SPOTIFY_CLIENT_ID", "").strip()
DEFAULT_SPOTIFY_CLIENT_SECRET = os.getenv("REXMUSIC_SPOTIFY_CLIENT_SECRET", "").strip()
COOKIES_FILE = os.getenv("REXMUSIC_COOKIES_FILE", "").strip()
ALLOWED_FORMATS = {"mp3", "flac", "ogg", "opus", "m4a", "wav"}

DOWNLOAD_DIR.mkdir(parents=True, exist_ok=True)
DB_PATH.parent.mkdir(parents=True, exist_ok=True)

SPOTIFY_URL_RE = re.compile(
    r"(?:https?://open\.spotify\.com/(?:intl-[a-z-]+/)?|spotify:)(track|album|playlist)[/:]([A-Za-z0-9]{10,})",
    re.IGNORECASE,
)
SPOTIFY_BASE62_ID_RE = re.compile(r"^[A-Za-z0-9]{15,30}$")


def _backend_root() -> Path:
    return Path(__file__).resolve().parent


def find_spotdl_runner() -> Optional[List[str]]:
    env_py = os.getenv("REXMUSIC_SPOTDL_PYTHON", "").strip()
    candidate_pythons: List[Path] = []
    if env_py:
        candidate_pythons.append(Path(env_py))

    root = _backend_root()
    for base in (
        root / ".venv",
        root.parent / "SPDL" / ".venv",
        root.parent.parent / "SPDL" / ".venv",
        Path.home() / "Desktop" / "SPDL" / ".venv",
    ):
        candidate_pythons.append(base / "Scripts" / "python.exe")
        candidate_pythons.append(base / "bin" / "python")

    for py in candidate_pythons:
        if py.is_file():
            return [str(py), "-m", "spotdl"]

    if importlib.util.find_spec("spotdl") is not None:
        return [sys.executable, "-m", "spotdl"]

    exe = shutil.which("spotdl")
    if exe:
        return [exe]

    return None


def find_ffmpeg_path() -> Optional[str]:
    env_ff = os.getenv("REXMUSIC_FFMPEG_PATH", "").strip()
    if env_ff and Path(env_ff).is_file():
        return env_ff
    found = shutil.which("ffmpeg")
    if found:
        return found
    spotdl_home = Path.home() / ".spotdl"
    for name in ("ffmpeg.exe", "ffmpeg"):
        cand = spotdl_home / name
        if cand.is_file():
            return str(cand)
    return None


def find_deno_path() -> Optional[str]:
    env_deno = os.getenv("REXMUSIC_DENO_PATH", "").strip()
    if env_deno and Path(env_deno).is_file():
        return env_deno
    found = shutil.which("deno")
    if found:
        return found
    spotdl_home = Path.home() / ".spotdl"
    for name in ("deno.exe", "deno"):
        cand = spotdl_home / name
        if cand.is_file():
            return str(cand)
    return None


def build_subprocess_env() -> Dict[str, str]:
    env = os.environ.copy()
    extra_dirs: List[str] = []
    spotdl_home = Path.home() / ".spotdl"
    if spotdl_home.is_dir():
        extra_dirs.append(str(spotdl_home))
    ff = find_ffmpeg_path()
    if ff:
        extra_dirs.append(str(Path(ff).parent))
    if extra_dirs:
        env["PATH"] = os.pathsep.join(extra_dirs) + os.pathsep + env.get("PATH", "")
    return env


def parse_spotify_url(raw_url: str) -> Optional[Tuple[str, str, str]]:
    match = SPOTIFY_URL_RE.search(raw_url.strip())
    if not match:
        return None
    kind = match.group(1).lower()
    sid = match.group(2)
    return kind, sid, f"https://open.spotify.com/{kind}/{sid}"


async def resolve_redirects_for_spotify_url(raw_url: str) -> str:
    cleaned = raw_url.strip()
    if parse_spotify_url(cleaned):
        return cleaned
    lower = cleaned.lower()
    if "spotify.link/" not in lower and "spoti.fi/" not in lower and "spotify.app.link/" not in lower:
        return cleaned

    def _follow() -> str:
        req = urllib.request.Request(cleaned, headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(req, timeout=12.0) as resp:
            return resp.geturl()

    try:
        return await asyncio.to_thread(_follow)
    except Exception:
        return cleaned


def resolve_spotify_track_url(
    spotify_url: Optional[str], spotify_track_id: Optional[str]
) -> Optional[str]:
    if spotify_url:
        parsed = parse_spotify_url(spotify_url)
        if parsed:
            return parsed[2]
    if spotify_track_id and SPOTIFY_BASE62_ID_RE.match(spotify_track_id.strip()):
        return f"https://open.spotify.com/track/{spotify_track_id.strip()}"
    return None


class CreateDownloadRequest(BaseModel):
    title: str = Field(min_length=1, max_length=256)
    artist: str = Field(min_length=1, max_length=256)
    album: str = Field(default="", max_length=256)
    query: str = Field(default="", max_length=512)
    format: str = Field(default="flac", max_length=16)
    spotify_track_id: Optional[str] = Field(default=None, max_length=128)
    playlist_id: Optional[str] = Field(default=None, max_length=128)
    artwork_url: Optional[str] = Field(default=None, max_length=1024)
    spotify_url: Optional[str] = Field(default=None, max_length=512)
    spotify_client_id: Optional[str] = Field(default=None, max_length=128)
    spotify_access_token: Optional[str] = Field(default=None, max_length=2048)


class CreateSpotifyLinkRequest(BaseModel):
    url: str = Field(min_length=8, max_length=1024)
    format: str = Field(default="flac", max_length=16)
    spotify_client_id: Optional[str] = Field(default=None, max_length=128)
    spotify_client_secret: Optional[str] = Field(default=None, max_length=256)
    spotify_access_token: Optional[str] = Field(default=None, max_length=2048)
    tracks: Optional[List[CreateDownloadRequest]] = None


class DownloadJobOut(BaseModel):
    id: str
    title: str
    artist: str
    album: str = ""
    query: str
    format: str
    status: str
    progress: float = 0.0
    message: str = ""
    error_message: Optional[str] = None
    file_name: Optional[str] = None
    mime_type: Optional[str] = None
    spotify_track_id: Optional[str] = None
    playlist_id: Optional[str] = None
    artwork_url: Optional[str] = None
    spotify_url: Optional[str] = None
    created_at: float
    updated_at: float


class HealthOut(BaseModel):
    status: str = "ok"
    service: str = "RexMusic spotDL Backend"
    spotdl_version: Optional[str] = None
    ffmpeg_available: bool
    deno_available: bool
    active_jobs: int
    queued_jobs: int


class JobStore:
    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path
        self._init_db()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        return conn

    def _init_db(self) -> None:
        with closing(self._connect()) as conn:
            with conn:
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS jobs (
                        id TEXT PRIMARY KEY,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        query TEXT NOT NULL,
                        format TEXT NOT NULL,
                        status TEXT NOT NULL,
                        progress REAL NOT NULL,
                        message TEXT NOT NULL,
                        error_message TEXT,
                        file_name TEXT,
                        mime_type TEXT,
                        spotify_track_id TEXT,
                        playlist_id TEXT,
                        artwork_url TEXT,
                        spotify_url TEXT,
                        spotify_client_id TEXT,
                        spotify_access_token TEXT,
                        created_at REAL NOT NULL,
                        updated_at REAL NOT NULL
                    )
                    """
                )
                existing_cols = {
                    row[1]
                    for row in conn.execute("PRAGMA table_info(jobs)").fetchall()
                }
                for col, sql_type in (
                    ("spotify_url", "TEXT"),
                    ("spotify_client_id", "TEXT"),
                    ("spotify_access_token", "TEXT"),
                ):
                    if col not in existing_cols:
                        conn.execute(f"ALTER TABLE jobs ADD COLUMN {col} {sql_type}")

    def create(
        self,
        job: DownloadJobOut,
        spotify_client_id: Optional[str] = None,
        spotify_access_token: Optional[str] = None,
    ) -> DownloadJobOut:
        with closing(self._connect()) as conn:
            with conn:
                conn.execute(
                    """
                    INSERT INTO jobs (
                        id, title, artist, album, query, format, status, progress, message,
                        error_message, file_name, mime_type, spotify_track_id, playlist_id,
                        artwork_url, spotify_url, spotify_client_id, spotify_access_token,
                        created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        job.id,
                        job.title,
                        job.artist,
                        job.album,
                        job.query,
                        job.format,
                        job.status,
                        job.progress,
                        job.message,
                        job.error_message,
                        job.file_name,
                        job.mime_type,
                        job.spotify_track_id,
                        job.playlist_id,
                        job.artwork_url,
                        job.spotify_url,
                        spotify_client_id,
                        spotify_access_token,
                        job.created_at,
                        job.updated_at,
                    ),
                )
        return job

    def update(self, job_id: str, **fields: Any) -> Optional[DownloadJobOut]:
        if not fields:
            return self.get(job_id)
        fields["updated_at"] = time.time()
        cols = ", ".join(f"{k} = ?" for k in fields.keys())
        vals = list(fields.values()) + [job_id]
        with closing(self._connect()) as conn:
            with conn:
                conn.execute(f"UPDATE jobs SET {cols} WHERE id = ?", vals)
        return self.get(job_id)

    def get(self, job_id: str) -> Optional[DownloadJobOut]:
        with closing(self._connect()) as conn:
            row = conn.execute("SELECT * FROM jobs WHERE id = ?", (job_id,)).fetchone()
            return self._row_to_job(row) if row else None

    def get_auth_context(self, job_id: str) -> Tuple[Optional[str], Optional[str]]:
        with closing(self._connect()) as conn:
            row = conn.execute(
                "SELECT spotify_client_id, spotify_access_token FROM jobs WHERE id = ?",
                (job_id,),
            ).fetchone()
            if not row:
                return None, None
            return row["spotify_client_id"], row["spotify_access_token"]

    def list_all(self) -> List[DownloadJobOut]:
        with closing(self._connect()) as conn:
            rows = conn.execute("SELECT * FROM jobs ORDER BY created_at DESC").fetchall()
            return [self._row_to_job(r) for r in rows]

    def delete(self, job_id: str) -> bool:
        with closing(self._connect()) as conn:
            with conn:
                cur = conn.execute("DELETE FROM jobs WHERE id = ?", (job_id,))
                return cur.rowcount > 0

    def counts(self) -> Dict[str, int]:
        with closing(self._connect()) as conn:
            active = conn.execute(
                "SELECT COUNT(*) FROM jobs WHERE status IN ('MATCHING', 'DOWNLOADING', 'PROCESSING')"
            ).fetchone()[0]
            queued = conn.execute("SELECT COUNT(*) FROM jobs WHERE status = 'QUEUED'").fetchone()[0]
            return {"active": int(active), "queued": int(queued)}

    @staticmethod
    def _row_to_job(row: sqlite3.Row) -> DownloadJobOut:
        data = dict(row)
        data.pop("spotify_client_id", None)
        data.pop("spotify_access_token", None)
        return DownloadJobOut(**data)


store = JobStore(DB_PATH)
job_queue: asyncio.Queue[str] = asyncio.Queue()
sse_subscribers: Set[asyncio.Queue[str]] = set()
ws_subscribers: Set[WebSocket] = set()
active_tasks: Dict[str, asyncio.Task] = {}


async def broadcast_job(job: Optional[DownloadJobOut]) -> None:
    if job is None:
        return
    payload = job.model_dump_json()
    for q in list(sse_subscribers):
        try:
            q.put_nowait(payload)
        except asyncio.QueueFull:
            pass
    for ws in list(ws_subscribers):
        try:
            await ws.send_text(payload)
        except Exception:
            ws_subscribers.discard(ws)


def detect_spotdl_version() -> Optional[str]:
    runner = find_spotdl_runner()
    if not runner:
        return None
    try:
        out = subprocess.check_output(
            [*runner, "--version"],
            text=True,
            timeout=10,
            stderr=subprocess.STDOUT,
            env=build_subprocess_env(),
        )
        return out.strip().splitlines()[-1] if out.strip() else "available"
    except Exception:
        return "installed"


def mime_for_format(fmt: str) -> str:
    return {
        "mp3": "audio/mpeg",
        "flac": "audio/flac",
        "m4a": "audio/mp4",
        "opus": "audio/opus",
        "ogg": "audio/ogg",
        "wav": "audio/wav",
    }.get(fmt, "audio/mpeg")


def _sync_http_json(
    method: str,
    url: str,
    headers: Optional[Dict[str, str]] = None,
    data: Optional[Dict[str, str]] = None,
) -> Tuple[int, Optional[Dict[str, Any]]]:
    encoded_data = urllib.parse.urlencode(data).encode("utf-8") if data is not None else None
    req = urllib.request.Request(url, data=encoded_data, headers=headers or {}, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20.0) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return resp.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as err:
        return err.code, None
    except Exception:
        return 0, None


async def _fetch_client_credentials_token(client_id: str, client_secret: str) -> Optional[str]:
    if not client_id or not client_secret:
        return None
    basic = base64.b64encode(f"{client_id}:{client_secret}".encode("utf-8")).decode("ascii")
    status_code, body = await asyncio.to_thread(
        _sync_http_json,
        "POST",
        "https://accounts.spotify.com/api/token",
        {"Authorization": f"Basic {basic}", "Content-Type": "application/x-www-form-urlencoded"},
        {"grant_type": "client_credentials"},
    )
    if status_code == 200 and body:
        return body.get("access_token")
    return None


async def _resolve_via_spotify_web_api(
    kind: str, sid: str, access_token: str
) -> Optional[List[Dict[str, Any]]]:
    headers = {"Authorization": f"Bearer {access_token}"}
    tracks: List[Dict[str, Any]] = []
    if kind == "track":
        code, t = await asyncio.to_thread(
            _sync_http_json, "GET", f"https://api.spotify.com/v1/tracks/{sid}", headers
        )
        if code != 200 or not t:
            return None
        art = ((t.get("album") or {}).get("images") or [{}])[0].get("url")
        tracks.append(
            {
                "title": t.get("name", "Unknown Track"),
                "artist": ", ".join(a.get("name", "") for a in t.get("artists", [])) or "Unknown Artist",
                "album": (t.get("album") or {}).get("name", ""),
                "spotify_track_id": t.get("id") or sid,
                "playlist_id": None,
                "artwork_url": art,
                "spotify_url": f"https://open.spotify.com/track/{t.get('id') or sid}",
            }
        )
        return tracks

    if kind == "album":
        code, album_data = await asyncio.to_thread(
            _sync_http_json, "GET", f"https://api.spotify.com/v1/albums/{sid}", headers
        )
        if code != 200 or not album_data:
            return None
        album_name = album_data.get("name", "")
        album_art = (album_data.get("images") or [{}])[0].get("url")
        next_url: Optional[str] = f"https://api.spotify.com/v1/albums/{sid}/tracks?limit=50"
        while next_url:
            pcode, page = await asyncio.to_thread(_sync_http_json, "GET", next_url, headers)
            if pcode != 200 or not page:
                break
            for t in page.get("items", []):
                tid = t.get("id")
                if not tid or not t.get("name"):
                    continue
                tracks.append(
                    {
                        "title": t["name"],
                        "artist": ", ".join(a.get("name", "") for a in t.get("artists", [])) or "Unknown Artist",
                        "album": album_name,
                        "spotify_track_id": tid,
                        "playlist_id": f"album_{sid}",
                        "artwork_url": album_art,
                        "spotify_url": f"https://open.spotify.com/track/{tid}",
                    }
                )
            next_url = page.get("next")
        return tracks or None

    if kind == "playlist":
        for suffix in ("items", "tracks"):
            tracks.clear()
            next_url = f"https://api.spotify.com/v1/playlists/{sid}/{suffix}?limit=50"
            while next_url:
                pcode, page = await asyncio.to_thread(_sync_http_json, "GET", next_url, headers)
                if pcode != 200 or not page:
                    break
                for entry in page.get("items", []):
                    t = entry.get("item") or entry.get("track")
                    if not t or t.get("is_local") or not t.get("name"):
                        continue
                    tid = t.get("id")
                    art = ((t.get("album") or {}).get("images") or [{}])[0].get("url")
                    tracks.append(
                        {
                            "title": t["name"],
                            "artist": ", ".join(a.get("name", "") for a in t.get("artists", [])) or "Unknown Artist",
                            "album": (t.get("album") or {}).get("name", ""),
                            "spotify_track_id": tid,
                            "playlist_id": sid,
                            "artwork_url": art,
                            "spotify_url": f"https://open.spotify.com/track/{tid}" if tid else None,
                        }
                    )
                next_url = page.get("next")
            if tracks:
                return tracks
    return None


async def _resolve_via_spotify_embed(kind: str, sid: str) -> Optional[List[Dict[str, Any]]]:
    url = f"https://open.spotify.com/embed/{kind}/{sid}"
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
        },
    )
    try:
        def _fetch_html() -> str:
            with urllib.request.urlopen(req, timeout=15.0) as resp:
                return resp.read().decode("utf-8", errors="replace")

        html = await asyncio.to_thread(_fetch_html)
        m = re.search(r'<script\s+id="__NEXT_DATA__"[^>]*>(.*?)</script>', html, re.DOTALL | re.IGNORECASE)
        if not m:
            return None
        data = json.loads(m.group(1))
        entity = (
            data.get("props", {})
            .get("pageProps", {})
            .get("state", {})
            .get("data", {})
            .get("entity", {})
        )
        if not entity:
            return None
        collection_name = entity.get("name") or entity.get("title") or ""
        album_name = collection_name if kind == "album" else ""
        cover_sources = (
            ((entity.get("coverArt") or {}).get("sources") or [])
            or (((entity.get("visualIdentity") or {}).get("image") or []))
        )
        art_url = cover_sources[0].get("url") if cover_sources and isinstance(cover_sources[0], dict) else None
        raw_tracks = entity.get("trackList") or ([entity] if kind == "track" else [])
        playlist_id = sid if kind == "playlist" else (f"album_{sid}" if kind == "album" else None)
        results: List[Dict[str, Any]] = []
        for entry in raw_tracks:
            title = (entry.get("title") or "").strip()
            if not title:
                continue
            artist = (entry.get("subtitle") or "Unknown Artist").strip() or "Unknown Artist"
            uri = entry.get("uri") or ""
            tid = uri.removeprefix("spotify:track:") if uri.startswith("spotify:track:") else (sid if kind == "track" else None)
            results.append(
                {
                    "title": title,
                    "artist": artist,
                    "album": album_name,
                    "spotify_track_id": tid,
                    "playlist_id": playlist_id,
                    "artwork_url": art_url,
                    "spotify_url": f"https://open.spotify.com/track/{tid}" if tid else None,
                }
            )
        return results or None
    except Exception:
        return None


async def _resolve_via_spotdl_save(
    canonical_url: str,
    kind: str,
    sid: str,
    client_id: Optional[str],
    client_secret: Optional[str],
    access_token: Optional[str],
) -> List[Dict[str, Any]]:
    runner = find_spotdl_runner()
    if not runner:
        raise RuntimeError("spotdl is not installed in backend Python environment")

    with tempfile.TemporaryDirectory() as tmpdir:
        save_file = Path(tmpdir) / "resolved.spotdl"
        cmd = [*runner, "save", canonical_url, "--save-file", str(save_file), "--simple-tui"]
        if access_token:
            cmd.extend(["--auth-token", access_token])
        elif client_id and client_secret:
            cmd.extend(["--client-id", client_id, "--client-secret", client_secret])

        proc = await asyncio.create_subprocess_exec(
            *cmd,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
            env=build_subprocess_env(),
        )
        out_bytes, _ = await asyncio.wait_for(proc.communicate(), timeout=180.0)
        if not save_file.is_file():
            log_text = out_bytes.decode("utf-8", errors="replace")[-400:]
            raise RuntimeError(f"spotdl save produced no metadata ({log_text})")

        songs = json.loads(save_file.read_text(encoding="utf-8"))
        results: List[Dict[str, Any]] = []
        playlist_id = sid if kind == "playlist" else (f"album_{sid}" if kind == "album" else None)
        for s in songs:
            title = (s.get("name") or "").strip()
            artists = s.get("artists") or []
            artist = ", ".join(artists) if artists else (s.get("artist") or "Unknown Artist")
            song_id = s.get("song_id")
            song_url = s.get("url") or (f"https://open.spotify.com/track/{song_id}" if song_id else None)
            if not title:
                continue
            results.append(
                {
                    "title": title,
                    "artist": artist,
                    "album": s.get("album_name") or "",
                    "spotify_track_id": song_id,
                    "playlist_id": playlist_id,
                    "artwork_url": s.get("cover_url"),
                    "spotify_url": song_url,
                }
            )
        return results


async def _execute_spotdl_attempt(
    job_id: str,
    job_dir: Path,
    cmd: List[str],
) -> Tuple[int, List[str]]:
    proc = await asyncio.create_subprocess_exec(
        *cmd,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.STDOUT,
        cwd=str(job_dir),
        env=build_subprocess_env(),
    )
    logs: List[str] = []
    try:
        assert proc.stdout is not None
        while True:
            line_bytes = await proc.stdout.readline()
            if not line_bytes:
                break
            line = line_bytes.decode("utf-8", errors="replace").strip()
            if line:
                logs.append(line)
                lower = line.lower()
                if "downloaded" in lower or "converting" in lower:
                    await broadcast_job(
                        store.update(
                            job_id,
                            status="PROCESSING",
                            progress=0.80,
                            message="Transcoding FLAC & embedding artwork/tags...",
                        )
                    )
                elif "downloading" in lower or "found" in lower:
                    await broadcast_job(
                        store.update(
                            job_id,
                            status="DOWNLOADING",
                            progress=0.48,
                            message="Downloading matched audio stream...",
                        )
                    )
        rc = await proc.wait()
        return rc, logs
    except asyncio.CancelledError:
        if proc.returncode is None:
            proc.terminate()
            try:
                await asyncio.wait_for(proc.wait(), timeout=2.0)
            except asyncio.TimeoutError:
                proc.kill()
                await proc.wait()
        raise


async def run_spotdl_job(job_id: str) -> None:
    job = store.get(job_id)
    if job is None or job.status == "CANCELLED":
        return

    runner = find_spotdl_runner()
    if not runner:
        await broadcast_job(
            store.update(
                job_id,
                status="FAILED",
                progress=0.0,
                message="spotDL not installed",
                error_message="Install spotdl and ffmpeg in the backend Python environment.",
            )
        )
        return

    job_dir = (DOWNLOAD_DIR / job_id).resolve()
    job_dir.mkdir(parents=True, exist_ok=True)

    await broadcast_job(
        store.update(
            job_id,
            status="MATCHING",
            progress=0.12,
            message="Resolving Spotify track metadata & audio stream...",
        )
    )

    target_url = resolve_spotify_track_url(job.spotify_url, job.spotify_track_id)
    query_arg = target_url or job.query.strip() or f"{job.artist} - {job.title}".strip()
    fmt = job.format if job.format in ALLOWED_FORMATS else "flac"
    output_template = str(job_dir / "{artist} - {title}.{output-ext}")
    ffmpeg_path = find_ffmpeg_path()
    client_id, access_token = store.get_auth_context(job_id)

    def build_cmd() -> List[str]:
        cmd = [
            *runner,
            "download",
            query_arg,
            "--format",
            fmt,
            "--output",
            output_template,
            "--threads",
            "1",
            "--simple-tui",
        ]
        if ffmpeg_path:
            cmd.extend(["--ffmpeg", ffmpeg_path])
        if COOKIES_FILE and Path(COOKIES_FILE).is_file():
            cmd.extend(["--cookie-file", COOKIES_FILE])
        # spotDL operates standalone without requiring user Spotify Developer keys or OAuth tokens;
        # optional server-wide credentials from .env are used only if explicitly configured.
        if DEFAULT_SPOTIFY_CLIENT_ID and DEFAULT_SPOTIFY_CLIENT_SECRET:
            cmd.extend(
                [
                    "--client-id",
                    DEFAULT_SPOTIFY_CLIENT_ID,
                    "--client-secret",
                    DEFAULT_SPOTIFY_CLIENT_SECRET,
                ]
            )
        return cmd

    try:
        await broadcast_job(
            store.update(
                job_id,
                status="DOWNLOADING",
                progress=0.35,
                message=f"Downloading {fmt.upper()} audio & cover art...",
            )
        )

        rc, logs = await _execute_spotdl_attempt(job_id, job_dir, build_cmd())

        audio_files = [
            p
            for p in job_dir.iterdir()
            if p.is_file() and p.suffix.lstrip(".").lower() in ALLOWED_FORMATS
        ]

        if rc != 0 or not audio_files:
            err_tail = " | ".join(logs[-4:]) if logs else f"spotDL exited with status {rc}"
            lower_logs = "\n".join(logs).lower()
            if "not a bot" in lower_logs or "sign in to confirm" in lower_logs:
                err_msg = (
                    "Audio source requested sign-in / anti-bot check. "
                    "Set REXMUSIC_COOKIES_FILE in backend .env to use your own authenticated session cookies."
                )
            elif audio_files:
                err_msg = None
            else:
                err_msg = err_tail[:500] or "spotDL completed without creating a supported audio file."

            if err_msg is not None:
                await broadcast_job(
                    store.update(
                        job_id,
                        status="FAILED",
                        progress=0.0,
                        message="Download failed" if rc != 0 else "No output audio file produced",
                        error_message=err_msg,
                    )
                )
                return

        produced = audio_files[0]
        await broadcast_job(
            store.update(
                job_id,
                status="COMPLETED",
                progress=1.0,
                message="Ready for RexMusic library import",
                file_name=produced.name,
                mime_type=mime_for_format(produced.suffix.lstrip(".").lower()),
                error_message=None,
            )
        )
    except FileNotFoundError:
        await broadcast_job(
            store.update(
                job_id,
                status="FAILED",
                progress=0.0,
                message="spotDL not installed",
                error_message="Install spotdl and ffmpeg in the backend Python environment.",
            )
        )
    except asyncio.CancelledError:
        await broadcast_job(store.update(job_id, status="CANCELLED", message="Cancelled by user"))
        raise
    except Exception as exc:
        await broadcast_job(
            store.update(
                job_id,
                status="FAILED",
                progress=0.0,
                message="Unexpected backend error",
                error_message=str(exc)[:500],
            )
        )


async def worker_loop() -> None:
    while True:
        job_id = await job_queue.get()
        try:
            task = asyncio.create_task(run_spotdl_job(job_id))
            active_tasks[job_id] = task
            await task
        except asyncio.CancelledError:
            pass
        finally:
            active_tasks.pop(job_id, None)
            job_queue.task_done()


@asynccontextmanager
async def lifespan(_: FastAPI):
    worker_enabled = os.getenv("REXMUSIC_ENABLE_WORKER", "true").strip().lower() not in {"0", "false", "no"}
    workers = [asyncio.create_task(worker_loop()) for _ in range(MAX_CONCURRENT_JOBS)] if worker_enabled else []
    if worker_enabled:
        for job in store.list_all():
            if job.status in {"QUEUED", "MATCHING", "DOWNLOADING", "PROCESSING"}:
                store.update(job.id, status="QUEUED", progress=0.0, message="Requeued after restart")
                await job_queue.put(job.id)
    try:
        yield
    finally:
        for w in workers:
            w.cancel()
        for t in list(active_tasks.values()):
            if not t.done():
                t.cancel()
        await asyncio.gather(*workers, return_exceptions=True)


app = FastAPI(
    title="RexMusic spotDL Backend",
    description="Optional self-hosted authorized audio acquisition backend for RexMusic",
    version="1.1.0",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=os.getenv("REXMUSIC_CORS_ORIGINS", "*").split(","),
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


def verify_auth(
    authorization: Optional[str] = Header(default=None),
    x_api_key: Optional[str] = Header(default=None),
) -> None:
    if not API_TOKEN:
        return
    provided = ""
    if authorization and authorization.lower().startswith("bearer "):
        provided = authorization[7:].strip()
    elif x_api_key:
        provided = x_api_key.strip()
    if not provided or not secrets.compare_digest(provided, API_TOKEN):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or missing Bearer token",
        )


@app.get("/api/health", response_model=HealthOut, dependencies=[Depends(verify_auth)])
async def health() -> HealthOut:
    counts = store.counts()
    return HealthOut(
        status="ok",
        spotdl_version=detect_spotdl_version(),
        ffmpeg_available=find_ffmpeg_path() is not None,
        deno_available=find_deno_path() is not None,
        active_jobs=counts["active"],
        queued_jobs=counts["queued"],
    )


async def _enqueue_single_job(
    title: str,
    artist: str,
    album: str,
    query: str,
    fmt: str,
    spotify_track_id: Optional[str],
    playlist_id: Optional[str],
    artwork_url: Optional[str],
    spotify_url: Optional[str],
    spotify_client_id: Optional[str],
    spotify_access_token: Optional[str],
) -> DownloadJobOut:
    now = time.time()
    job_id = str(uuid.uuid4())
    resolved_url = resolve_spotify_track_url(spotify_url, spotify_track_id)
    job = DownloadJobOut(
        id=job_id,
        title=title.strip(),
        artist=artist.strip(),
        album=album.strip(),
        query=query.strip() or f"{artist} - {title}".strip(),
        format=fmt,
        status="QUEUED",
        progress=0.0,
        message="Queued",
        spotify_track_id=spotify_track_id,
        playlist_id=playlist_id,
        artwork_url=artwork_url,
        spotify_url=resolved_url,
        created_at=now,
        updated_at=now,
    )
    store.create(
        job,
        spotify_client_id=spotify_client_id,
        spotify_access_token=spotify_access_token,
    )
    await broadcast_job(job)
    await job_queue.put(job_id)
    return job


@app.post(
    "/api/downloads",
    response_model=DownloadJobOut,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(verify_auth)],
)
async def create_download(req: CreateDownloadRequest) -> DownloadJobOut:
    fmt = req.format.lower().strip()
    if fmt not in ALLOWED_FORMATS:
        raise HTTPException(
            status_code=400,
            detail=f"Unsupported format '{fmt}'. Allowed: {sorted(ALLOWED_FORMATS)}",
        )
    return await _enqueue_single_job(
        title=req.title,
        artist=req.artist,
        album=req.album,
        query=req.query,
        fmt=fmt,
        spotify_track_id=req.spotify_track_id,
        playlist_id=req.playlist_id,
        artwork_url=req.artwork_url,
        spotify_url=req.spotify_url,
        spotify_client_id=req.spotify_client_id,
        spotify_access_token=req.spotify_access_token,
    )


@app.post(
    "/api/downloads/spotify-link",
    response_model=List[DownloadJobOut],
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(verify_auth)],
)
async def create_downloads_from_spotify_link(
    req: CreateSpotifyLinkRequest,
) -> List[DownloadJobOut]:
    fmt = req.format.lower().strip()
    if fmt not in ALLOWED_FORMATS:
        raise HTTPException(
            status_code=400,
            detail=f"Unsupported format '{fmt}'. Allowed: {sorted(ALLOWED_FORMATS)}",
        )

    unwrapped_url = await resolve_redirects_for_spotify_url(req.url)
    parsed = parse_spotify_url(unwrapped_url)
    if not parsed:
        raise HTTPException(
            status_code=400,
            detail="Invalid Spotify URL. Provide an open.spotify.com/track, album, or playlist link.",
        )
    kind, sid, canonical_url = parsed
    cid = DEFAULT_SPOTIFY_CLIENT_ID or None
    csec = DEFAULT_SPOTIFY_CLIENT_SECRET or None

    queued_jobs: List[DownloadJobOut] = []

    if req.tracks:
        for item in req.tracks:
            job = await _enqueue_single_job(
                title=item.title,
                artist=item.artist,
                album=item.album,
                query=item.query,
                fmt=fmt,
                spotify_track_id=item.spotify_track_id,
                playlist_id=item.playlist_id or (sid if kind == "playlist" else f"album_{sid}"),
                artwork_url=item.artwork_url,
                spotify_url=item.spotify_url or resolve_spotify_track_url(None, item.spotify_track_id),
                spotify_client_id=None,
                spotify_access_token=None,
            )
            queued_jobs.append(job)
        return queued_jobs

    # Standalone resolution: works without any user Spotify Developer Client ID or OAuth token.
    embed_items = await _resolve_via_spotify_embed(kind, sid)
    resolved_items = embed_items

    should_try_spotdl = (not resolved_items) or (kind == "playlist" and len(resolved_items) >= 50)
    if should_try_spotdl:
        try:
            spotdl_items = await _resolve_via_spotdl_save(
                canonical_url=canonical_url,
                kind=kind,
                sid=sid,
                client_id=cid,
                client_secret=csec,
                access_token=None,
            )
            if spotdl_items and (not resolved_items or len(spotdl_items) > len(resolved_items)):
                resolved_items = spotdl_items
        except Exception as exc:
            if not resolved_items:
                if kind == "track":
                    resolved_items = [
                        {
                            "title": f"Spotify Track {sid}",
                            "artist": "Spotify",
                            "album": "",
                            "spotify_track_id": sid,
                            "playlist_id": None,
                            "artwork_url": None,
                            "spotify_url": canonical_url,
                        }
                    ]
                else:
                    raise HTTPException(
                        status_code=422,
                        detail=f"Failed to resolve Spotify {kind} via standalone spotDL: {exc}",
                    )

    if not resolved_items:
        raise HTTPException(
            status_code=422,
            detail=f"No downloadable tracks found in Spotify {kind}.",
        )

    for item in resolved_items:
        job = await _enqueue_single_job(
            title=item["title"],
            artist=item["artist"],
            album=item.get("album", ""),
            query=f"{item['artist']} - {item['title']}",
            fmt=fmt,
            spotify_track_id=item.get("spotify_track_id"),
            playlist_id=item.get("playlist_id"),
            artwork_url=item.get("artwork_url"),
            spotify_url=item.get("spotify_url"),
            spotify_client_id=None,
            spotify_access_token=None,
        )
        queued_jobs.append(job)

    return queued_jobs


@app.get("/api/downloads", response_model=List[DownloadJobOut], dependencies=[Depends(verify_auth)])
async def list_downloads() -> List[DownloadJobOut]:
    return store.list_all()


@app.get("/api/downloads/events", dependencies=[Depends(verify_auth)])
async def sse_events():
    queue: asyncio.Queue[str] = asyncio.Queue(maxsize=100)
    sse_subscribers.add(queue)

    async def event_generator():
        try:
            while True:
                data = await queue.get()
                yield f"data: {data}\n\n"
        finally:
            sse_subscribers.discard(queue)

    return StreamingResponse(event_generator(), media_type="text/event-stream")


@app.get("/api/downloads/{job_id}", response_model=DownloadJobOut, dependencies=[Depends(verify_auth)])
async def get_download(job_id: str) -> DownloadJobOut:
    job = store.get(job_id)
    if job is None:
        raise HTTPException(status_code=404, detail="Job not found")
    return job


@app.post("/api/downloads/{job_id}/retry", response_model=DownloadJobOut, dependencies=[Depends(verify_auth)])
async def retry_download(job_id: str) -> DownloadJobOut:
    job = store.get(job_id)
    if job is None:
        raise HTTPException(status_code=404, detail="Job not found")
    updated = store.update(job_id, status="QUEUED", progress=0.0, message="Retrying...", error_message=None)
    await broadcast_job(updated)
    await job_queue.put(job_id)
    assert updated is not None
    return updated


@app.delete("/api/downloads/{job_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(verify_auth)])
async def delete_download(job_id: str):
    running_task = active_tasks.get(job_id)
    if running_task and not running_task.done():
        running_task.cancel()
        try:
            await running_task
        except asyncio.CancelledError:
            pass
        except Exception:
            pass
    deleted = store.delete(job_id)
    job_dir = (DOWNLOAD_DIR / job_id).resolve()
    if job_dir.is_relative_to(DOWNLOAD_DIR) and job_dir.exists():
        shutil.rmtree(job_dir, ignore_errors=True)
    if not deleted:
        raise HTTPException(status_code=404, detail="Job not found")


@app.get("/api/downloads/{job_id}/file", dependencies=[Depends(verify_auth)])
async def download_file(job_id: str):
    job = store.get(job_id)
    if job is None or job.status != "COMPLETED" or not job.file_name:
        raise HTTPException(status_code=404, detail="Completed audio file not available")

    job_dir = (DOWNLOAD_DIR / job_id).resolve()
    candidate = (job_dir / Path(job.file_name).name).resolve()
    if not candidate.is_relative_to(job_dir) or not candidate.is_file():
        raise HTTPException(status_code=404, detail="Audio file missing on disk")

    return FileResponse(
        path=candidate,
        media_type=job.mime_type or "application/octet-stream",
        filename=candidate.name,
    )


@app.websocket("/ws/downloads")
async def websocket_downloads(websocket: WebSocket):
    if API_TOKEN:
        token = websocket.query_params.get("token", "")
        if not token or not secrets.compare_digest(token, API_TOKEN):
            await websocket.close(code=1008)
            return
    await websocket.accept()
    ws_subscribers.add(websocket)
    try:
        while True:
            await websocket.receive_text()
    except WebSocketDisconnect:
        ws_subscribers.discard(websocket)


if __name__ == "__main__":
    import uvicorn

    host = os.getenv("REXMUSIC_HOST", "0.0.0.0")
    port = int(os.getenv("REXMUSIC_PORT", "8765"))
    uvicorn.run("app:app", host=host, port=port, reload=False)
