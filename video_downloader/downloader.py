"""下載核心：檢查連結、用 yt-dlp 解析影片、在背景執行下載工作。"""
import contextlib
import ipaddress
import os
import re
import shutil
import socket
import tempfile
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import getproxies

import yt_dlp
from yt_dlp.utils import DownloadCancelled, YoutubeDLError

MAX_BYTES = int(os.environ.get("MAX_MB", "2048")) * 1024 * 1024
MAX_VIDEOS = 10             # 一則貼文最多列出幾部影片
KEEP_AFTER_SENT = 10 * 60   # 傳到手機後保留 10 分鐘，方便重試
KEEP_UNSENT = 60 * 60       # 沒有取走的檔案保留 1 小時
BLOCKED = "BLOCKED_ADDRESS"
HAS_FFMPEG = shutil.which("ffmpeg") is not None


class UserError(Exception):
    """可以直接顯示給使用者的錯誤。"""


class TooLarge(DownloadCancelled):
    """檔案超過大小上限。"""


# --- 連結與網路安全 ---

def extract_url(text):
    """從分享文字中取出第一個 http(s) 連結。"""
    match = re.search(r"https?://[!-~]+", text)
    if not match:
        raise UserError("找不到有效的連結，請貼上 http 或 https 開頭的網址")
    url = match.group().rstrip(".,;!)\"'>")
    # 從 X 圖片頁複製的連結會指定某張圖，去掉後才能找到同貼文的影片
    return re.sub(r"(/status/\d+)/photo/\d+", r"\1", url)


def is_public(ip):
    address = ipaddress.ip_address(ip.split("%")[0])
    address = getattr(address, "ipv4_mapped", None) or address
    return address.is_global and not address.is_multicast


_guard = threading.local()
_original_getaddrinfo = socket.getaddrinfo


def _guarded_getaddrinfo(host, port, *args, **kwargs):
    results = _original_getaddrinfo(host, port, *args, **kwargs)
    if getattr(_guard, "active", False):
        name = host.decode() if isinstance(host, bytes) else host
        proxies = [urlsplit(p) for key, p in getproxies().items() if key != "no"]
        is_proxy = any((p.hostname, p.port) == (name, port) for p in proxies)
        if not is_proxy and not all(is_public(r[4][0]) for r in results):
            raise socket.gaierror(BLOCKED)
    return results


# 只有在 network_guard() 裡的執行緒會被檢查，其他連線不受影響
socket.getaddrinfo = _guarded_getaddrinfo


@contextlib.contextmanager
def network_guard():
    """在每次連線時檢查位址，因此轉址到內部網路也會被擋下。"""
    _guard.active = True
    try:
        yield
    finally:
        _guard.active = False


def check_url(url):
    try:
        parts = urlsplit(url)
        host, _ = parts.hostname, parts.port
    except ValueError:
        host = None
    if not host:
        raise UserError("連結格式不正確")
    try:
        addresses = _original_getaddrinfo(host, None)
    except (OSError, UnicodeError):
        return  # 可能需經由代理解析；真的連不上時 yt-dlp 會回報
    if not all(is_public(a[4][0]) for a in addresses):
        raise UserError("不允許存取內部網路的連結")


# --- 解析 ---

ERROR_RULES = [
    (BLOCKED, "不允許存取內部網路的連結"),
    (r"unsupported url", "不支援這個網站或連結"),
    (r"no video|no media|no formats|not a video", "沒有找到影片；可能只有圖片，或這則貼文需要登入才能看"),
    (r"nsfw|log ?in|authenti|cookies|protected|private|not authorized|\bage\b", "這部影片需要登入或權限，無法下載"),
    (r"drm", "這部影片有 DRM 保護，無法下載"),
    (r"404|410|not found|does not exist|unavailable|suspended|deleted", "影片不存在或已被刪除"),
    (r"429|rate.?limit", "請求太頻繁，請過幾分鐘再試"),
    (r"timed? ?out|resolve|connection|tunnel|unreachable|ssl", "無法連線到影片網站，請檢查電腦的網路"),
    (r"no space left", "電腦的磁碟空間不足"),
    (r"ffmpeg|ffprobe|audio codec", "影音處理失敗；影片可能沒有聲音，或電腦的 ffmpeg 有問題"),
]


def friendly_error(raw):
    for pattern, message in ERROR_RULES:
        if re.search(pattern, raw, re.IGNORECASE):
            return message
    return "處理失敗，請稍後再試；若持續發生，請更新 yt-dlp"


def base_options():
    return {
        "quiet": True,
        "no_warnings": True,
        "noprogress": True,
        "noplaylist": True,
        "playlistend": MAX_VIDEOS,
        "socket_timeout": 20,
        "cachedir": False,
        "color": "never",
        "hls_prefer_native": True,
    }


def analyze(text):
    url = extract_url(text)
    check_url(url)
    try:
        with network_guard(), yt_dlp.YoutubeDL(base_options()) as ydl:
            info = ydl.sanitize_info(ydl.extract_info(url, download=False))
    except (YoutubeDLError, OSError) as exc:
        print(f"解析失敗：{exc}")
        raise UserError(friendly_error(str(exc))) from exc
    return {"url": url, "videos": summarize(info)}


def summarize(info):
    """把 yt-dlp 的資料整理成畫面需要的影片清單。"""
    entries = info["entries"] if "entries" in info else [info]
    videos = []
    for index, entry in enumerate(entries, 1):
        if not entry:
            continue
        if entry.get("is_live"):
            raise UserError("不支援下載進行中的直播")
        videos.append({
            "index": index,
            "title": entry.get("title") or "未命名影片",
            "thumbnail": entry.get("thumbnail"),
            "duration": entry.get("duration"),
            "qualities": list_qualities(entry.get("formats") or []),
        })
    if not videos:
        raise UserError("這個連結沒有找到影片")
    return videos


def list_qualities(formats):
    heights = {}
    for fmt in formats:
        if fmt.get("vcodec") == "none" or not fmt.get("height"):
            continue
        if not HAS_FFMPEG and fmt.get("acodec") == "none":
            continue  # 沒有 ffmpeg 就無法合併分開的影像與聲音
        # 直式影片的「720p」指的是短邊
        heights[fmt["height"]] = min(fmt["height"], fmt.get("width") or fmt["height"])
    qualities = [{"value": str(h), "label": f"{heights[h]}p"} for h in sorted(heights, reverse=True)]
    if not qualities:
        qualities = [{"value": "best", "label": "原始畫質"}]
    if HAS_FFMPEG:
        qualities.append({"value": "audio", "label": "僅音訊"})
    return qualities


def format_options(quality):
    if quality == "audio":
        return {"format": "ba/b", "postprocessors": [
            {"key": "FFmpegExtractAudio", "preferredcodec": "m4a"}]}
    limit = "" if quality == "best" else f"[height={int(quality)}]"
    selector = f"b{limit}"
    if HAS_FFMPEG:
        selector += f"/bv*{limit}+ba/bv*{limit}"
    # 同畫質時優先選 Android 都能播放的 H.264 + AAC
    return {"format": selector, "format_sort": ["res", "vcodec:h264", "acodec:aac"],
            "merge_output_format": "mp4"}


# --- 背景下載 ---

@dataclass
class Job:
    id: str
    folder: Path
    expires: float
    status: str = "queued"   # queued / downloading / processing / done / error
    percent: int = 0
    error: str | None = None
    path: Path | None = None

    def public(self):
        return {"id": self.id, "status": self.status, "percent": self.percent,
                "error": self.error, "filename": self.path.name if self.path else None}


class JobStore:
    def __init__(self):
        self.jobs = {}
        self.root = Path(tempfile.mkdtemp(prefix="video_downloader_"))
        self.pool = ThreadPoolExecutor(max_workers=2)

    def start(self, text, quality, index):
        url = extract_url(text)
        check_url(url)
        job_id = uuid.uuid4().hex
        folder = self.root / job_id
        folder.mkdir()
        job = self.jobs[job_id] = Job(job_id, folder, time.time() + KEEP_UNSENT)
        self.pool.submit(self._run, job, url, quality, index)
        return job

    def _run(self, job, url, quality, index):
        def on_progress(data):
            done = data.get("downloaded_bytes") or 0
            total = data.get("total_bytes") or data.get("total_bytes_estimate") or 0
            if max(done, data.get("total_bytes") or 0) > MAX_BYTES:
                raise TooLarge
            job.status = "processing" if data["status"] == "finished" else "downloading"
            if total:
                job.percent = max(job.percent, min(100, int(done * 100 / total)))

        try:
            options = base_options() | format_options(quality) | {
                "playlist_items": str(index),
                "progress_hooks": [on_progress],
                "outtmpl": str(job.folder / "%(title).80B.%(ext)s"),
                "windowsfilenames": True,
                "match_filter": yt_dlp.utils.match_filter_func("!is_live"),
            }
            with network_guard(), yt_dlp.YoutubeDL(options) as ydl:
                ydl.extract_info(url, download=True)
            files = [f for f in job.folder.iterdir() if f.is_file()]
            if not files:
                raise UserError("沒有下載到影片")
            job.path = max(files, key=lambda f: f.stat().st_size)
            job.percent = 100
            job.expires = time.time() + KEEP_UNSENT
            job.status = "done"
        except Exception as exc:  # 背景執行緒的錯誤一律回報到畫面
            print(f"下載失敗：{exc!r}")
            if isinstance(exc, TooLarge):
                job.error = f"影片太大，超過 {MAX_BYTES // 1024 // 1024} MB 上限"
            else:
                job.error = str(exc) if isinstance(exc, UserError) else friendly_error(str(exc))
            shutil.rmtree(job.folder, ignore_errors=True)
            job.expires = time.time() + KEEP_UNSENT
            job.status = "error"

    def mark_sent(self, job):
        job.expires = time.time() + KEEP_AFTER_SENT

    def purge(self, now=None):
        now = now or time.time()
        for job in list(self.jobs.values()):
            if job.status in ("done", "error") and now > job.expires:
                shutil.rmtree(job.folder, ignore_errors=True)
                # Windows 無法刪除傳輸中的檔案，留到下次再清
                if not job.folder.exists():
                    self.jobs.pop(job.id, None)

    def close(self):
        self.pool.shutdown(wait=False, cancel_futures=True)
        shutil.rmtree(self.root, ignore_errors=True)
