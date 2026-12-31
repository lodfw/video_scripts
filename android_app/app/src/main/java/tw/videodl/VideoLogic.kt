package tw.videodl

import org.json.JSONObject

data class Quality(val value: String, val label: String)
data class Video(val index: Int, val title: String, val thumbnail: String?, val seconds: Int, val qualities: List<Quality>)

/** 可以直接顯示給使用者的錯誤；detail 是原始訊息，方便回報問題。 */
class UserError(message: String, val detail: String? = null) : Exception(message)

/** 不依賴 Android 的邏輯，可直接做單元測試。 */
object VideoLogic {
    const val MAX_VIDEOS = 10

    /** 從分享文字中取出第一個 http(s) 連結。 */
    fun extractUrl(text: String): String {
        val url = Regex("https?://[!-~]+").find(text)?.value?.trimEnd('.', ',', ';', '!', ')', '"', '\'', '>')
            ?: throw UserError("找不到有效的連結，請貼上 http 或 https 開頭的網址")
        // 從 X 圖片頁複製的連結會指定某張圖，去掉後才能找到同貼文的影片
        return url.replace(Regex("(/status/\\d+)/photo/\\d+"), "$1")
    }

    fun parseVideos(json: String): List<Video> {
        val root = JSONObject(json)
        val entries = root.optJSONArray("entries")
        val items = if (entries == null) listOf(root) else (0 until entries.length()).map { entries.optJSONObject(it) }
        val videos = items.mapIndexedNotNull { i, item ->
            if (item == null) return@mapIndexedNotNull null
            if (item.optBoolean("is_live")) throw UserError("不支援下載進行中的直播")
            Video(i + 1, item.text("title") ?: "未命名影片", item.text("thumbnail"),
                item.optDouble("duration", 0.0).toInt(), qualities(item))
        }
        if (videos.isEmpty()) throw UserError("這個連結沒有找到影片")
        return videos
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).ifBlank { null }

    private fun qualities(item: JSONObject): List<Quality> {
        val formats = item.optJSONArray("formats")
        val heights = sortedMapOf<Int, Int>(reverseOrder())
        for (i in 0 until (formats?.length() ?: 0)) {
            val format = formats!!.getJSONObject(i)
            val height = format.optInt("height")
            if (format.text("vcodec") == "none" || height == 0) continue
            // 直式影片的「720p」指的是短邊
            heights[height] = minOf(height, format.optInt("width").takeIf { it > 0 } ?: height)
        }
        val list = heights.map { (height, short) -> Quality(height.toString(), "${short}p") }
        return list.ifEmpty { listOf(Quality("best", "原始畫質")) } + Quality("audio", "僅音訊")
    }

    fun formatArguments(quality: String): List<String> {
        if (quality == "audio") return listOf("-f", "ba/b", "-x", "--audio-format", "m4a")
        val limit = if (quality == "best") "" else "[height=$quality]"
        // 同畫質時優先選手機都能播放的 H.264 + AAC
        return listOf("-f", "b$limit/bv*$limit+ba/bv*$limit", "-S", "res,vcodec:h264,acodec:aac",
            "--merge-output-format", "mp4")
    }

    private val errorRules = listOf(
        "unsupported url" to "不支援這個網站或連結",
        "no video|no media|no formats|not a video" to "這則貼文沒有找到影片，可能只有圖片，或影片來自外部網站",
        "nsfw|log ?in|authenti|cookies|protected|private|not authorized|\\bage\\b" to "這部影片需要登入或權限才能看，無法下載",
        "drm" to "這部影片有 DRM 保護，無法下載",
        "404|410|not found|does not exist|unavailable|suspended|deleted" to "影片不存在或已被刪除",
        "429|rate.?limit" to "請求太頻繁，請過幾分鐘再試",
        "timed? ?out|resolve|connection|unreachable|ssl|no address" to "無法連線到影片網站，請檢查手機網路",
        "no space left|enospc" to "手機儲存空間不足",
        "ffmpeg|ffprobe|audio codec" to "影音處理失敗，影片可能沒有聲音",
    )

    fun friendlyError(raw: String): UserError {
        val detail = raw.lines().lastOrNull { it.contains("ERROR") } ?: raw.trim().lines().last()
        val message = errorRules.firstOrNull { Regex(it.first, RegexOption.IGNORE_CASE).containsMatchIn(detail) }?.second
            ?: "處理失敗，請按下方「更新解析工具」後再試"
        return UserError(message, detail.take(300))
    }

    fun formatTime(s: Int): String = when {
        s <= 0 -> ""
        s >= 3600 -> "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        else -> "%02d:%02d".format(s / 60, s % 60)
    }
}
