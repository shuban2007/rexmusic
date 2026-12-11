FROM python:3.12-slim

RUN apt-get update && apt-get install -y --no-install-recommends \
    ffmpeg \
    curl \
    unzip \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py .

ENV REXMUSIC_HOST=0.0.0.0
ENV REXMUSIC_PORT=8765
ENV REXMUSIC_DOWNLOAD_DIR=/data/downloads
ENV REXMUSIC_DB_PATH=/data/rexmusic_jobs.db

VOLUME ["/data"]
EXPOSE 8765

CMD ["python", "app.py"]
