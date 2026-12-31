package tw.videodl

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException

/** 在手機上執行 yt-dlp。所有函式都會花時間，必須在背景執行緒呼叫。 */
class Engine(private val context: Context) {
    private val prefs = context.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private var ready = false

    /** 第一次使用時解壓縮工具；每 3 天自動更新，因為 X 改版後舊版會失效。 */
    @Synchronized
    private fun prepare(onStatus: (String) -> Unit) {
        if (!ready) {
            onStatus("準備中，第一次使用需要一點時間…")
            YoutubeDL.getInstance().init(context)
            FFmpeg.getInstance().init(context)
            File(context.cacheDir, "downloads").deleteRecursively()
            cookieFolder.deleteRecursively()
            ready = true
        }
        if (System.currentTimeMillis() - prefs.getLong("updated", 0) > UPDATE_INTERVAL) {
            onStatus("正在更新解析工具…")
            // 更新失敗時仍可用現有版本
            runCatching { updateNow() }
        }
    }

    private fun updateNow() {
        YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
        prefs.edit().putLong("updated", System.currentTimeMillis()).apply()
    }

    @Synchronized
    fun update(onStatus: (String) -> Unit): String = translateErrors {
        prefs.edit().putLong("updated", System.currentTimeMillis()).apply() // 避免 prepare 重複更新
        prepare(onStatus)
        onStatus("正在更新解析工具…")
        updateNow()
        YoutubeDL.getInstance().version(context) ?: "最新版"
    }

    val isLoggedIn get() = VideoLogic.isLoggedIn(xCookies())

    private fun xCookies(): String? = CookieManager.getInstance().getCookie(X_URL)

    /** 清除 App 內所有登入資訊；done 在畫面執行緒呼叫。 */
    fun logout(done: () -> Unit) {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().run { removeAllCookies { flush(); done() } }
    }

    /** 先以訪客身分解析；抓不到而且有登入時，才改用帳號，減少帳號被限制的風險。 */
    fun analyze(url: String, onStatus: (String) -> Unit): Analysis {
        translateErrors { prepare(onStatus) }
        onStatus("解析中…")
        try {
            return Analysis(fetchVideos(url, false), false)
        } catch (e: UserError) {
            if (!e.mayNeedLogin || !isLoggedIn) throw e
        }
        onStatus("改用你的 X 帳號解析…")
        return Analysis(fetchVideos(url, true), true)
    }

    private fun fetchVideos(url: String, withLogin: Boolean) = translateErrors(url, withLogin) {
        val request = baseRequest(url).addOption("-J").addOption("--playlist-end", VideoLogic.MAX_VIDEOS)
        val output = withCookies(request, withLogin) { YoutubeDL.getInstance().execute(it).out }
        VideoLogic.parseVideos(output.lines().firstOrNull { it.startsWith("{") }
            ?: throw UserError("這個連結沒有找到影片"))
    }

    /** 下載後存進手機的「下載」資料夾，回傳檔案位置。 */
    fun download(
        url: String, video: Video, quality: String, withLogin: Boolean, taskId: String, onProgress: (Int) -> Unit,
    ): Uri = translateErrors(url, withLogin) {
        val folder = File(context.cacheDir, "downloads/$taskId").apply { mkdirs() }
        try {
            val request = baseRequest(url)
                .addCommands(VideoLogic.formatArguments(quality))
                .addOption("--playlist-items", video.index)
                .addOption("--windows-filenames")
                .addOption("-o", "${folder.path}/%(title).80B.%(ext)s")
            withCookies(request, withLogin) {
                YoutubeDL.getInstance().execute(it, taskId) { percent, _, _ -> onProgress(percent.toInt()) }
            }
            val file = folder.listFiles()?.maxByOrNull { it.length() } ?: throw UserError("沒有下載到影片")
            saveToDownloads(file)
        } finally {
            folder.deleteRecursively()
        }
    }

    fun cancel(taskId: String) = YoutubeDL.getInstance().destroyProcessById(taskId)

    /** cookie 檔只在執行期間存在於 App 的私有空間，用完立即刪除。 */
    private fun <T> withCookies(request: YoutubeDLRequest, withLogin: Boolean, block: (YoutubeDLRequest) -> T): T {
        if (!withLogin) return block(request)
        val file = File.createTempFile("x", ".txt", cookieFolder.apply { mkdirs() })
        try {
            file.writeText(VideoLogic.cookieFile(xCookies()))
            return block(request.addOption("--cookies", file.path))
        } finally {
            file.delete()
        }
    }

    private val cookieFolder get() = File(context.noBackupFilesDir, "cookies")

    private fun baseRequest(url: String) = YoutubeDLRequest(url)
        .addOption("--no-playlist").addOption("--no-warnings").addOption("--no-mtime")
        .addOption("--socket-timeout", 20)

    private fun saveToDownloads(file: File): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, when (file.extension) {
                "m4a" -> "audio/mp4"
                "webm" -> "video/webm"
                else -> "video/mp4"
            })
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore insert failed")
        try {
            resolver.openOutputStream(uri)!!.use { output -> file.inputStream().use { it.copyTo(output) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun <T> translateErrors(url: String = "", withLogin: Boolean = false, block: () -> T): T = try {
        block()
    } catch (e: UserError) {
        throw e
    } catch (e: YoutubeDL.CanceledException) {
        throw UserError("已取消下載")
    } catch (e: Exception) {
        val raw = (e as? YoutubeDLException)?.message
            ?: generateSequence<Throwable>(e) { it.cause }.joinToString("\n") { it.message ?: it.toString() }
        throw if (VideoLogic.isX(url)) VideoLogic.friendlyXError(raw, withLogin) else VideoLogic.friendlyError(raw)
    }

    companion object {
        const val X_URL = "https://x.com"
        private const val UPDATE_INTERVAL = 3L * 24 * 60 * 60 * 1000
    }
}
