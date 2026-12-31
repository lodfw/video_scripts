import functools
import subprocess
import sys
import threading
import time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import app as web
import downloader as d


class Handler(SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/redirect.mp4"):
            self.send_response(302)
            self.send_header("Location", "/clip.mp4")
            self.end_headers()
        else:
            super().do_GET()

    def log_message(self, *args):
        pass


@pytest.fixture(scope="session")
def site(tmp_path_factory):
    """本機測試網站，提供一段 ffmpeg 產生的真影片。"""
    root = tmp_path_factory.mktemp("site")
    subprocess.run(
        ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=d=2:s=320x240",
         "-f", "lavfi", "-i", "sine=d=2", "-pix_fmt", "yuv420p", "-shortest", str(root / "clip.mp4")],
        check=True,
    )
    server = ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(Handler, directory=str(root)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{server.server_port}"
    server.shutdown()


@pytest.fixture
def client():
    with TestClient(web.app) as c:
        yield c


@pytest.fixture
def allow_private(monkeypatch):
    monkeypatch.setattr(d, "is_public", lambda ip: True)


def finish(client, **body):
    res = client.post("/api/jobs", json=body)
    assert res.status_code == 200, res.text
    job_id = res.json()["id"]
    for _ in range(200):
        job = client.get(f"/api/jobs/{job_id}").json()
        if job["status"] in ("done", "error"):
            return job_id, job
        time.sleep(0.1)
    pytest.fail("下載逾時")


def test_extract_url_from_shared_text():
    assert d.extract_url("看這個 https://x.com/a/status/12?s=20 超好笑") == "https://x.com/a/status/12?s=20"
    assert d.extract_url("快看https://x.com/a/status/12。") == "https://x.com/a/status/12"


def test_photo_link_still_finds_video():
    assert d.extract_url("https://x.com/a/status/12/photo/1?s=20") == "https://x.com/a/status/12?s=20"
    assert d.extract_url("https://x.com/a/status/12/video/2") == "https://x.com/a/status/12/video/2"


@pytest.mark.parametrize("text", ["", "hello", "ftp://a.com/x", "file:///etc/passwd"])
def test_extract_url_rejects_non_links(text):
    with pytest.raises(d.UserError):
        d.extract_url(text)


@pytest.mark.parametrize("host", ["127.0.0.1", "192.168.1.1", "10.0.0.1", "169.254.169.254",
                                  "[::1]", "[::ffff:127.0.0.1]", "0.0.0.0", "localhost"])
def test_internal_addresses_blocked(client, host):
    res = client.post("/api/analyze", json={"url": f"http://{host}/a.mp4"})
    assert res.status_code == 400
    assert "內部網路" in res.json()["detail"]


def test_guard_blocks_connection_after_redirect(site, monkeypatch):
    # 略過第一道檢查，模擬「公開網址轉址到內網」
    monkeypatch.setattr(d, "check_url", lambda url: None)
    with pytest.raises(d.UserError, match="內部網路"):
        d.analyze(f"{site}/redirect.mp4")


def test_summarize_portrait_x_video():
    info = {"title": "t", "duration": 65, "formats": [
        {"format_id": "a", "vcodec": "none", "acodec": "aac"},
        {"format_id": "h1", "width": 320, "height": 568},
        {"format_id": "h2", "width": 720, "height": 1280},
        {"format_id": "v2", "width": 720, "height": 1280, "vcodec": "avc1", "acodec": "none"}]}
    [video] = d.summarize(info)
    assert [(q["value"], q["label"]) for q in video["qualities"]][:2] == [("1280", "720p"), ("568", "320p")]


def test_summarize_multi_video_post():
    fmt = {"formats": [{"width": 1280, "height": 720}]}
    videos = d.summarize({"entries": [{"title": "a", **fmt}, {"title": "b", **fmt}]})
    assert [(v["index"], v["title"]) for v in videos] == [(1, "a"), (2, "b")]


def test_live_rejected():
    with pytest.raises(d.UserError, match="直播"):
        d.summarize({"title": "x", "is_live": True})


@pytest.mark.parametrize("raw,expected", [
    ("Unsupported URL: https://a", "不支援"),
    ("[twitter] 1: No video could be found in this tweet", "沒有找到影片"),
    ("NSFW tweet requires authentication. Use --cookies", "需要登入"),
    ("HTTP Error 404: Not Found", "不存在"),
    ("boom", "失敗"),
])
def test_error_messages(raw, expected):
    assert expected in d.friendly_error(raw)


def test_download_video(client, site, allow_private):
    url = f"{site}/redirect.mp4"
    res = client.post("/api/analyze", json={"url": f"影片 {url}"})
    assert res.status_code == 200, res.text
    assert res.json()["url"] == url
    assert res.json()["videos"][0]["qualities"][0]["value"] == "best"

    job_id, job = finish(client, url=url, quality="best")
    assert job["status"] == "done", job
    res = client.get(f"/api/jobs/{job_id}/file")
    assert res.status_code == 200
    assert res.headers["content-type"] == "video/mp4"
    assert res.headers["content-disposition"].startswith("attachment")
    assert res.content[4:8] == b"ftyp"

    # 剛傳完仍可重試，過期後刪除
    folder = web.store.jobs[job_id].folder
    web.store.purge()
    assert folder.exists()
    web.store.purge(now=time.time() + d.KEEP_AFTER_SENT + 1)
    assert not folder.exists()
    assert client.get(f"/api/jobs/{job_id}/file").status_code == 404


def test_download_audio_only(client, site, allow_private):
    job_id, job = finish(client, url=f"{site}/clip.mp4", quality="audio")
    assert job["status"] == "done", job
    assert job["filename"].endswith(".m4a")


def test_too_large(client, site, allow_private, monkeypatch):
    monkeypatch.setattr(d, "MAX_BYTES", 100)
    job_id, job = finish(client, url=f"{site}/clip.mp4", quality="best")
    assert job["status"] == "error"
    assert "太大" in job["error"]
    assert not web.store.jobs[job_id].folder.exists()


def test_missing_video(client, site, allow_private):
    res = client.post("/api/analyze", json={"url": f"{site}/none.mp4"})
    assert res.status_code == 400
    assert "不存在" in res.json()["detail"]


def test_bad_quality_rejected(client):
    assert client.post("/api/jobs", json={"url": "https://x.com/a", "quality": "b/bv"}).status_code == 422


def test_home_page(client):
    assert "影片下載器" in client.get("/").text
