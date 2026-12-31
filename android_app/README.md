# 影片下載器 Android App

直接在手機上解析並下載 X（與其他 yt-dlp 支援網站）的公開影片。
不需要電腦，也不需要連同一個 Wi-Fi，用行動網路也可以。

## 安裝

需要 Android 10 以上、64 位元（arm64）手機。

1. 把 `VideoDownloader.apk` 傳到手機並點開。
2. Android 詢問時，允許這個來源「安裝不明應用程式」。
3. Play 安全防護若提醒未知開發者，是因為 App 沒有上架，選「仍要安裝」。

## 使用

- 在 X 按「分享」，選「影片下載器」，會自動解析。分享選單沒看到時，按「更多」。
- 或複製連結，開啟 App 按「貼上」→「解析影片」。

選畫質後下載，檔案存在手機的「下載」資料夾。
第一次使用要解壓縮並更新工具，需要多等一下。下載時請把 App 留在畫面上。

## 解析失敗時

App 每 3 天自動更新 yt-dlp。X 剛改版時可按最下方「更新解析工具」。
仍然失敗時，畫面上的「詳細訊息」會說明原因。
不支援直播與 DRM 影片。

## 登入 X（選用）

X 會對未登入的人隱藏部分貼文（例如敏感內容）。按「登入 X」後，
App 會先以訪客身分解析，抓不到時才改用你的帳號。

- 登入頁是 X 官方網頁，App 不讀取帳號密碼，只使用登入後的 cookie。
- cookie 只存在手機的 App 私有空間，只會傳給 X；按「登出 X」即清除。
- 只能用帳號和密碼登入，Google 與 Apple 登入無法在 App 內使用。
- 用帳號搭配下載工具可能違反 X 的條款，帳號有被限制的風險，建議不要用主要帳號。

## 自行編譯

需要 JDK 17 以上與 Android SDK 35（設定 `ANDROID_HOME`）：

```
./gradlew testReleaseUnitTest assembleRelease
```

登入與登出的裝置測試：`./gradlew connectedDebugAndroidTest`（會清除 App 內的登入資訊）。

APK 在 `app/build/outputs/apk/release/`。使用本機的 debug 金鑰簽署，
換一台電腦編譯的版本無法直接覆蓋安裝，要先移除舊版。

使用的元件：[youtubedl-android](https://github.com/JunkFood02/youtubedl-android)（GPL-3.0）、yt-dlp、ffmpeg。
散布 APK 時請遵守 GPL-3.0。
