import json
import os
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


def extract_audio_streams(video_id, cookie_file_path="", preferred_clients_csv=""):
    clean_id = (video_id or "").strip()
    if not clean_id:
        return json.dumps({"ok": False, "error": "Missing videoId"})

    if preferred_clients_csv:
        clients = [c.strip() for c in preferred_clients_csv.split(",") if c.strip()]
    else:
        clients = ["visionos", "android_vr", "tv", "web"]

    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "extract_flat": False,
        "socket_timeout": 15,
        "retries": 2,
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

    last_error = ""
    info = None
    for target_url in (
        f"https://music.youtube.com/watch?v={clean_id}",
        f"https://www.youtube.com/watch?v={clean_id}",
    ):
        try:
            with yt_dlp.YoutubeDL(opts) as ydl:
                info = ydl.extract_info(target_url, download=False)
            if info and (info.get("formats") or info.get("url")):
                break
        except Exception as exc:
            last_error = str(exc)

    if not info:
        return json.dumps({"ok": False, "error": last_error or "yt-dlp failed to extract stream info"})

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

        # Strictly require audio-only progressive streams (skip video+audio muxed or pure video)
        is_explicit_audio_only = (vcodec == "none" and acodec not in ("", "none")) or raw_mime.startswith("audio/")
        if not is_explicit_audio_only:
            continue

        progressive = _is_progressive_http(fmt)
        if not progressive:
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

    if not audio_streams:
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
