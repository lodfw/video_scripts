"""影片下載器網頁伺服器。執行：python app.py"""
import asyncio
import contextlib
import mimetypes
import socket
from pathlib import Path

import uvicorn
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, Field
from starlette.background import BackgroundTask

import downloader

PORT = 8080
INDEX = Path(__file__).parent / "static" / "index.html"
store = None


@contextlib.asynccontextmanager
async def lifespan(_app):
    global store
    store = downloader.JobStore()

    async def clean():
        while True:
            await asyncio.sleep(60)
            await asyncio.to_thread(store.purge)

    task = asyncio.create_task(clean())
    yield
    task.cancel()
    store.close()


app = FastAPI(title="影片下載器", lifespan=lifespan)


class AnalyzeRequest(BaseModel):
    url: str = Field(max_length=4000)


class JobRequest(AnalyzeRequest):
    quality: str = Field(default="best", pattern=r"^(best|audio|[0-9]{1,5})$")
    index: int = Field(default=1, ge=1, le=downloader.MAX_VIDEOS)


@app.exception_handler(downloader.UserError)
async def show_user_error(_request: Request, exc: downloader.UserError):
    return JSONResponse({"detail": str(exc)}, status_code=400)


def find_job(job_id):
    job = store.jobs.get(job_id)
    if job is None:
        raise HTTPException(404, "檔案已過期，請重新下載")
    return job


@app.get("/", include_in_schema=False)
def home():
    return FileResponse(INDEX)


@app.post("/api/analyze")
def analyze(body: AnalyzeRequest):
    return downloader.analyze(body.url)


@app.post("/api/jobs")
def create_job(body: JobRequest):
    return store.start(body.url, body.quality, body.index).public()


@app.get("/api/jobs/{job_id}")
def get_job(job_id: str):
    return find_job(job_id).public()


@app.get("/api/jobs/{job_id}/file")
def get_file(job_id: str):
    job = find_job(job_id)
    if job.status != "done":
        raise HTTPException(409, "影片尚未準備好")
    media_type = "audio/mp4" if job.path.suffix == ".m4a" else mimetypes.guess_type(job.path.name)[0]
    return FileResponse(job.path, filename=job.path.name, media_type=media_type or "application/octet-stream",
                        background=BackgroundTask(store.mark_sent, job))


def lan_ip():
    """找出這台電腦在區域網路的 IP（UDP connect 不會真的送出資料）。"""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        try:
            sock.connect(("192.0.2.1", 80))
            return sock.getsockname()[0]
        except OSError:
            return "127.0.0.1"


if __name__ == "__main__":
    print(f"\n手機連上同一個 Wi-Fi，用 Chrome 開啟：http://{lan_ip()}:{PORT}\n")
    if not downloader.HAS_FFMPEG:
        print("提醒：找不到 ffmpeg，部分畫質與「僅音訊」無法使用。\n")
    uvicorn.run(app, host="0.0.0.0", port=PORT, log_level="warning")
