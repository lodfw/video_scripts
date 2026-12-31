# 影片下載器實作計畫

**Spec:** ../specs/2026-12-31-video-downloader-design.md
**Tech Stack:** FastAPI、yt-dlp、ffmpeg、原生 HTML/JS、pytest

- [x] Task 1 `video_downloader/downloader.py`：`extract_url`、`check_url`、`network_guard`、`summarize`、`analyze`、`JobStore`
- [x] Task 2 `video_downloader/app.py`：`POST /api/analyze`、`POST /api/jobs`、`GET /api/jobs/{id}`、`GET /api/jobs/{id}/file`
- [x] Task 3 `video_downloader/static/index.html`：手機介面，以 Android 模擬實測
- [x] Task 4 `video_downloader/README.md`、`requirements.txt`

**Review Focus（皆有測試）**：分享文字夾帶連結、轉址到內網、多影片貼文、直式影片畫質標示、檔案過大。
