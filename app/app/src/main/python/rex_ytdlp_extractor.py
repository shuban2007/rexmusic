import hashlib
import json
import os
import tempfile
import threading
import urllib.parse

try:
    import certifi
    _ca_bundle = certifi.where()
    if _ca_bundle and os.path.exists(_ca_bundle):
        os.environ.setdefault("SSL_CERT_FILE", _ca_bundle)
        os.environ.setdefault("REQUESTS_CA_BUNDLE", _ca_bundle)
except Exception:
    pass

import yt_dlp

_YDL_LOCK = threading.Lock()
_YDL_POOL = {}


def _extract_with_pooled_ydl(target_url, opts, cache_key):
    with _YDL_LOCK:
        ydl = _YDL_POOL.get(cache_key)
        if ydl is None:
            if len(_YDL_POOL) >= 4:
                oldest = next(iter(_YDL_POOL))
                old = _YDL_POOL.pop(oldest, None)
                try:
                    if old is not None:
                        old.close()
                except Exception:
                    pass
            ydl = yt_dlp.YoutubeDL(opts)
            _YDL_POOL[cache_key] = ydl
        try:
            return ydl.extract_info(target_url, download=False)
        except Exception:
            # Recycle session cleanly on transient socket/cookie failure
            _YDL_POOL.pop(cache_key, None)
            try:
                ydl.close()
            except Exception:
                pass
            raise


def _extract_itag(fmt):
    fmt_id = str(fmt.get("format_id") or "").strip()
    if fmt_id.isdigit():
        return int(fmt_id)
    url = str(fmt.get("url") or "")
    if url:
        try:
            qs = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)
            raw = qs.get("itag", [""])[0]
            if str(raw).isdigit():
                return int(raw)
        except Exception:
            pass
    return None


def _is_progressive_http(fmt):
    proto = str(fmt.get("protocol") or "").lower()
    url = str(fmt.get("url") or "").lower()
    if "m3u8" in proto or "dash" in proto or "manifest/hls" in url or "manifest/dash" in url:
        return False
    return proto in ("https", "http", "http_dash_segments", "") or "videoplayback" in url


def _collect_audio_streams(info):
    raw_formats = info.get("formats") or []
    if not raw_formats and info.get("url"):
        raw_formats = [info]

    audio_streams = []
    seen_urls = set()

    for fmt in raw_formats:
        url = str(fmt.get("url") or "").strip()
        if not url.startswith("http") or url in seen_urls:
            continue

        vcodec = str(fmt.get("vcodec") or "").lower().strip()
        acodec = str(fmt.get("acodec") or "").lower().strip()
        ext = str(fmt.get("ext") or "").lower().strip()
        raw_mime = str(fmt.get("mime_type") or "").lower().strip()

        # Strictly require audio-only progressive streams (skip video+audio muxed, HLS audio-less stubs, or pure video)
        if acodec in ("", "none"):
            continue
        is_explicit_audio_only = (vcodec == "none") or raw_mime.startswith("audio/")
        if not is_explicit_audio_only:
            continue

        if not _is_progressive_http(fmt):
            # Skip adaptive HLS/DASH manifests so ExoPlayer plays pure ProgressiveMediaSource streams cleanly
            continue

        itag = _extract_itag(fmt)
        is_opus = "opus" in acodec or ext in ("webm", "opus") or "webm" in raw_mime
        is_m4a = "mp4a" in acodec or "aac" in acodec or ext in ("m4a", "mp4") or "mp4" in raw_mime

        if raw_mime.startswith("audio/"):
            clean_mime = raw_mime.split(";")[0].strip()
        elif is_opus:
            clean_mime = "audio/webm"
        elif is_m4a:
            clean_mime = "audio/mp4"
        elif ext in ("mp3", "mpeg"):
            clean_mime = "audio/mpeg"
        else:
            clean_mime = "audio/mp4"

        fmt_name = "WebM Opus" if is_opus else ("M4A AAC" if is_m4a else "Audio")
        abr = fmt.get("abr") or fmt.get("tbr") or 128
        try:
            kbps = max(48, int(round(float(abr))))
        except Exception:
            kbps = 128

        seen_urls.add(url)
        audio_streams.append({
            "url": url,
            "formatName": fmt_name,
            "mimeType": clean_mime,
            "bitrateKbps": kbps,
            "isProgressiveHttp": True,
            "isOpusContainer": bool(is_opus),
            "isM4aContainer": bool(is_m4a),
            "itag": itag,
        })
    return audio_streams


def extract_audio_streams(video_id, cookie_file_path="", preferred_clients_csv=""):
    clean_id = (video_id or "").strip()
    if not clean_id:
        return json.dumps({"ok": False, "error": "Missing videoId"})

    if preferred_clients_csv:
        client_passes = [[c.strip() for c in preferred_clients_csv.split(",") if c.strip()]]
    else:
        # Fast Pass 1 uses visionos alone (~0.95s with keep-alive session + cache); escalates automatically only if needed
        client_passes = [["visionos"], ["android_vr", "tv", "web"]]

    cache_root = os.path.dirname(cookie_file_path) if cookie_file_path else tempfile.gettempdir()
    ytdlp_cache_dir = os.path.join(cache_root or tempfile.gettempdir(), "rex_ytdlp_cache")
    try:
        os.makedirs(ytdlp_cache_dir, exist_ok=True)
    except Exception:
        ytdlp_cache_dir = False

    cookie_hash = ""
    if cookie_file_path and os.path.isfile(cookie_file_path):
        try:
            with open(cookie_file_path, "rb") as cf:
                cookie_hash = hashlib.sha256(cf.read()).hexdigest()[:12]
        except Exception:
            cookie_hash = str(os.path.getmtime(cookie_file_path))

    last_error = ""
    info = None
    audio_streams = []

    for clients in client_passes:
        if not clients:
            continue
        opts = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "skip_download": True,
            "extract_flat": False,
            "cachedir": ytdlp_cache_dir,
            "socket_timeout": 8 if clients == ["visionos"] else 14,
            "retries": 1,
            "nocheckcertificate": False,
            "format": "bestaudio[ext=webm]/bestaudio[ext=m4a]/bestaudio[acodec*=opus]/bestaudio/best",
            "extractor_args": {
                "youtube": {
                    "player_client": clients,
                }
            },
        }
        if cookie_file_path and os.path.isfile(cookie_file_path):
            opts["cookiefile"] = cookie_file_path

        cache_key = (cookie_hash, tuple(clients), bool(cookie_file_path))
        target_urls = (f"https://www.youtube.com/watch?v={clean_id}",) if clients == ["visionos"] else (
            f"https://music.youtube.com/watch?v={clean_id}",
            f"https://www.youtube.com/watch?v={clean_id}",
        )
        for target_url in target_urls:
            try:
                candidate_info = _extract_with_pooled_ydl(target_url, opts, cache_key)
                if candidate_info:
                    streams = _collect_audio_streams(candidate_info)
                    if streams:
                        info = candidate_info
                        audio_streams = streams
                        break
            except Exception as exc:
                last_error = str(exc)
        if audio_streams:
            break

    if not info or not audio_streams:
        return json.dumps({
            "ok": False,
            "error": last_error or "No progressive audio-only streams returned by yt-dlp"
        })

    # Prefer stable audio-only formats first: itag 251 (Opus) and itag 140 (AAC)
    def _rank_key(item):
        itag_val = item.get("itag")
        preferred_bonus = 2 if itag_val in (251, 140) else 0
        opus_or_aac = 1 if (item.get("isOpusContainer") or item.get("isM4aContainer")) else 0
        return (preferred_bonus, opus_or_aac, item.get("bitrateKbps", 0))

    audio_streams.sort(key=_rank_key, reverse=True)

    duration_sec = info.get("duration") or 0
    try:
        duration_ms = max(0, int(round(float(duration_sec) * 1000)))
    except Exception:
        duration_ms = 0

    thumbs = info.get("thumbnails") or []
    best_thumb = info.get("thumbnail")
    if isinstance(thumbs, list) and thumbs:
        valid_thumbs = [t for t in thumbs if isinstance(t, dict) and t.get("url")]
        if valid_thumbs:
            best_thumb = max(valid_thumbs, key=lambda t: int(t.get("width") or 0)).get("url") or best_thumb

    return json.dumps({
        "ok": True,
        "durationMs": duration_ms,
        "title": info.get("title"),
        "artist": info.get("artist") or info.get("uploader"),
        "artworkUrl": best_thumb,
        "streams": audio_streams,
    })
