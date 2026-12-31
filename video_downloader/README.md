# 影片下載器

在 Android 手機貼上 X（或其他網站）的影片連結，把影片存進手機。
程式在電腦上執行，手機用瀏覽器操作。

## 安裝（電腦，只需一次）

需要 Python 3.10 以上。在本資料夾開啟終端機：

```
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
winget install Gyan.FFmpeg
```

macOS / Linux 的啟用指令是 `source .venv/bin/activate`。安裝 ffmpeg 後請重開終端機。

## 使用

1. 電腦執行 `python app.py`，畫面會顯示網址，例如 `http://192.168.1.23:8080`。
2. Windows 防火牆詢問時，只允許「私人網路」。
3. 手機連同一個 Wi-Fi，用 Chrome 開啟該網址。
4. 在 X 的貼文按「分享 → 複製連結」，回到網頁長按輸入框貼上。
5. 解析、選畫質、按「下載到手機」。檔案在手機的「下載」資料夾。

Chrome 若提示無法安全下載，是因為區域網路使用 http，選「保留」即可。
想從桌面開啟，可用 Chrome 選單的「加到主畫面」。

## 常見問題

- **手機打不開網址**：確認同一個 Wi-Fi、防火牆已允許，且不是訪客網路。
- **突然無法解析 X**：網站改版所致，執行 `pip install -U yt-dlp` 後重開程式。
- **顯示需要登入**：敏感內容、私人帳號等影片不支援。
- **調整大小上限**：設定環境變數 `MAX_MB`（預設 2048）。

## 注意

沒有登入機制，請勿把連接埠公開到網際網路。
請只下載自己的、已獲授權或公開授權的影片，並遵守網站條款。

## 測試

```
pip install pytest httpx
pytest tests
```
