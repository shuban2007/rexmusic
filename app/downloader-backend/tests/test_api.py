import importlib
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from fastapi.testclient import TestClient


class BackendApiTests(unittest.TestCase):
    def test_health_auth_validation_and_job_lifecycle(self):
        with tempfile.TemporaryDirectory() as tmp_dir:
            tmp_path = Path(tmp_dir)
            os.environ["REXMUSIC_API_TOKEN"] = "test-secret-token"
            os.environ["REXMUSIC_DOWNLOAD_DIR"] = str(tmp_path / "downloads")
            os.environ["REXMUSIC_DB_PATH"] = str(tmp_path / "jobs.db")
            os.environ["REXMUSIC_ENABLE_WORKER"] = "false"

            import app as backend_app
            importlib.reload(backend_app)

            headers = {"Authorization": "Bearer test-secret-token"}
            with TestClient(backend_app.app) as client:
                # Unauthorized request must fail
                unauth = client.get("/api/health")
                self.assertEqual(unauth.status_code, 401)

                # Authorized health check
                health = client.get("/api/health", headers=headers)
                self.assertEqual(health.status_code, 200)
                self.assertEqual(health.json()["status"], "ok")

                # Invalid format rejected
                bad_req = client.post(
                    "/api/downloads",
                    headers=headers,
                    json={"title": "Song", "artist": "Artist", "format": "exe"},
                )
                self.assertEqual(bad_req.status_code, 400)

                # Valid enqueue + retrieve + delete
                created = client.post(
                    "/api/downloads",
                    headers=headers,
                    json={
                        "title": "Midnight City",
                        "artist": "M83",
                        "format": "flac",
                        "spotify_track_id": "6GyFP1nfCDB8lbD2bG0Hq9",
                    },
                )
                self.assertEqual(created.status_code, 201)
                job_id = created.json()["id"]
                self.assertEqual(
                    created.json()["spotify_url"],
                    "https://open.spotify.com/track/6GyFP1nfCDB8lbD2bG0Hq9",
                )

                fetched = client.get(f"/api/downloads/{job_id}", headers=headers)
                self.assertEqual(fetched.status_code, 200)
                self.assertEqual(fetched.json()["title"], "Midnight City")

                listed = client.get("/api/downloads", headers=headers)
                self.assertEqual(listed.status_code, 200)
                self.assertTrue(any(j["id"] == job_id for j in listed.json()))

                # Missing completed file returns 404 safely
                file_resp = client.get(f"/api/downloads/{job_id}/file", headers=headers)
                self.assertEqual(file_resp.status_code, 404)

                deleted = client.delete(f"/api/downloads/{job_id}", headers=headers)
                self.assertEqual(deleted.status_code, 204)

    def test_spotify_share_link_parsing_and_batch_enqueue(self):
        with tempfile.TemporaryDirectory() as tmp_dir:
            tmp_path = Path(tmp_dir)
            os.environ["REXMUSIC_API_TOKEN"] = "test-secret-token"
            os.environ["REXMUSIC_DOWNLOAD_DIR"] = str(tmp_path / "downloads")
            os.environ["REXMUSIC_DB_PATH"] = str(tmp_path / "jobs.db")
            os.environ["REXMUSIC_ENABLE_WORKER"] = "false"

            import app as backend_app
            importlib.reload(backend_app)

            parsed = backend_app.parse_spotify_url(
                "https://open.spotify.com/album/5WulAOx9ilWy1h8UGZ1gkI?si=JNmPZ7MKRTeD6yUTwneeUA"
            )
            self.assertIsNotNone(parsed)
            assert parsed is not None
            self.assertEqual(parsed[0], "album")
            self.assertEqual(parsed[1], "5WulAOx9ilWy1h8UGZ1gkI")

            headers = {"Authorization": "Bearer test-secret-token"}
            with TestClient(backend_app.app) as client:
                bad = client.post(
                    "/api/downloads/spotify-link",
                    headers=headers,
                    json={"url": "https://example.com/not-spotify", "format": "flac"},
                )
                self.assertEqual(bad.status_code, 400)

                batch = client.post(
                    "/api/downloads/spotify-link",
                    headers=headers,
                    json={
                        "url": "https://open.spotify.com/album/5WulAOx9ilWy1h8UGZ1gkI?si=JNmPZ7MKRTeD6yUTwneeUA",
                        "format": "flac",
                        "spotify_client_id": "test-client-id",
                        "tracks": [
                            {
                                "title": "Loser",
                                "artist": "Tame Impala",
                                "album": "Deadbeat",
                                "format": "flac",
                                "spotify_track_id": "7bxaFZ1O3cHkgLKMsdC3xR",
                            },
                            {
                                "title": "Oblivion",
                                "artist": "Tame Impala",
                                "album": "Deadbeat",
                                "format": "flac",
                                "spotify_track_id": "1grOl5UNPBMDtrW96KbNdH",
                            },
                        ],
                    },
                )
                self.assertEqual(batch.status_code, 201)
                jobs = batch.json()
                self.assertEqual(len(jobs), 2)
                self.assertEqual(jobs[0]["album"], "Deadbeat")
                self.assertEqual(jobs[0]["format"], "flac")
                self.assertEqual(jobs[0]["playlist_id"], "album_5WulAOx9ilWy1h8UGZ1gkI")

                # Standalone keyless link enqueue (no spotify_client_id / access_token)
                keyless = client.post(
                    "/api/downloads/spotify-link",
                    headers=headers,
                    json={
                        "url": "https://open.spotify.com/album/5WulAOx9ilWy1h8UGZ1gkI",
                        "format": "flac",
                        "tracks": [
                            {
                                "title": "Dracula",
                                "artist": "Tame Impala",
                                "album": "Deadbeat",
                                "format": "flac",
                                "spotify_track_id": "5WulDracula12345678",
                            }
                        ],
                    },
                )
                self.assertEqual(keyless.status_code, 201)
                self.assertEqual(keyless.json()[0]["title"], "Dracula")


if __name__ == "__main__":
    unittest.main()
