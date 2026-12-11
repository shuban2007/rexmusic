# RexMusic Backend Deployment Guide

RexMusic includes an optional self-hosted Python backend (`downloader-backend/`) built with **FastAPI**, **spotDL**, and **FFmpeg** for acquiring audio that you are authorized to download and store.

> **Important:** The RexMusic Android application works completely offline without this backend. Spotify OAuth integration only imports library metadata and never circumvents DRM or extracts protected Spotify audio streams.

---

## Prerequisites

- **Python 3.10+** (tested on Python 3.12 / 3.14)
- **FFmpeg** installed and on `PATH`
- **Deno** (optional, recommended if `yt-dlp` / `spotDL` JS runtime extraction is needed on your host)

---

## Option 1: Local Virtual Environment (Windows / macOS / Linux)

```bash
cd downloader-backend
python -m venv .venv
```

Activate the environment:
- **Windows PowerShell:** `.\.venv\Scripts\Activate.ps1`
- **macOS / Linux:** `source .venv/bin/activate`

Install dependencies and configure environment:

```bash
pip install -r requirements.txt
cp .env.example .env
```

Edit `.env` and set a strong `REXMUSIC_API_TOKEN`. Then start the server:

```bash
python app.py
```

Verify health:

```bash
curl -H "Authorization: Bearer <your-token>" http://127.0.0.1:8765/api/health
```

---

## Option 2: Docker Deployment

```bash
cd downloader-backend
docker build -t rexmusic-backend .
docker run -d \
  --name rexmusic-backend \
  -p 8765:8765 \
  -e REXMUSIC_API_TOKEN="your-strong-secret-token" \
  -v rexmusic_data:/data \
  rexmusic-backend
```

---

## Connecting the RexMusic Android App

1. Open **RexMusic → Downloads** (or **Settings → Downloader Server**).
2. Set **Server URL**:
   - **Android Emulator:** `http://10.0.2.2:8765`
   - **Physical Phone on Same Wi-Fi:** `http://<your-computer-lan-ip>:8765`
   - **Remote Reverse Proxy:** `https://music-dl.yourdomain.com` (always terminate TLS via Caddy / Nginx / Cloudflare Tunnel before exposing over the internet).
3. Enter your **API Bearer Token** matching `REXMUSIC_API_TOKEN`.
4. Tap **Save & Check Health** — verify `Online`, `spotDL`, and `FFmpeg` status badges.

---

## REST, SSE & WebSocket Endpoints

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/health` | Backend, spotDL, FFmpeg, Deno & queue telemetry |
| `POST` | `/api/downloads` | Enqueue an authorized track download job |
| `GET` | `/api/downloads` | List all download jobs |
| `GET` | `/api/downloads/{id}` | Get job status & progress |
| `POST` | `/api/downloads/{id}/retry` | Requeue a failed/cancelled job |
| `DELETE` | `/api/downloads/{id}` | Cancel and delete job + temp artifacts |
| `GET` | `/api/downloads/{id}/file` | Stream completed audio file (path-traversal guarded) |
| `GET` | `/api/downloads/events` | Server-Sent Events (SSE) real-time job updates |
| `WS` | `/ws/downloads?token=...` | WebSocket real-time job updates |

---

## Running Backend Unit Tests

```bash
python -m unittest discover -s downloader-backend/tests -p "test_*.py" -v
```
