package tw.videodl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLogicTest {
    @Test fun extractsUrlFromSharedText() {
        assertEquals("https://x.com/a/status/12?s=20", VideoLogic.extractUrl("看這個 https://x.com/a/status/12?s=20 好笑"))
        assertEquals("https://x.com/a/status/12", VideoLogic.extractUrl("快看https://x.com/a/status/12。"))
        assertThrows(UserError::class.java) { VideoLogic.extractUrl("hello") }
    }

    @Test fun dropsPhotoSuffixButKeepsVideoSuffix() {
        assertEquals("https://x.com/a/status/12?s=20", VideoLogic.extractUrl("https://x.com/a/status/12/photo/1?s=20"))
        assertEquals("https://x.com/a/status/12/video/2", VideoLogic.extractUrl("https://x.com/a/status/12/video/2"))
    }

    @Test fun portraitQualityUsesShortSide() {
        val video = VideoLogic.parseVideos("""{"title":"t","duration":65.4,"formats":[
            {"vcodec":"none","height":null},{"width":320,"height":568},{"width":720,"height":1280}]}""").single()
        assertEquals(listOf("720p", "320p", "僅音訊"), video.qualities.map { it.label })
        assertEquals("1280", video.qualities[0].value)
        assertEquals("01:05", VideoLogic.formatTime(video.seconds))
    }

    @Test fun listsEveryVideoAndSkipsMissingOnes() {
        val videos = VideoLogic.parseVideos("""{"entries":[{"title":"a"},null,{"title":null}]}""")
        assertEquals(listOf(1, 3), videos.map { it.index })
        assertEquals(listOf("a", "未命名影片"), videos.map { it.title })
        assertEquals("best", videos[0].qualities[0].value)
        assertThrows(UserError::class.java) { VideoLogic.parseVideos("""{"entries":[]}""") }
        assertThrows(UserError::class.java) { VideoLogic.parseVideos("""{"is_live":true}""") }
    }

    @Test fun explainsErrors() {
        fun check(raw: String, expected: String) =
            assertTrue(raw, VideoLogic.friendlyError(raw).message!!.contains(expected))
        check("ERROR: [twitter] 1: No video could be found in this tweet", "沒有找到影片")
        check("ERROR: [twitter] 1: NSFW tweet requires authentication. Use --cookies", "需要登入")
        check("ERROR: [generic] Unable to download webpage: HTTP Error 404", "不存在")
        check("boom", "更新解析工具")
    }
}
