package tw.videodl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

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

    @Test fun cookieFileOnlyContainsXLoginCookies() {
        val header = "guest_id=v1; auth_token=abc; ct0=d=e; twid=u%3D1"
        assertTrue(VideoLogic.isLoggedIn(header))
        assertFalse(VideoLogic.isLoggedIn("auth_token=abc; ct0="))
        assertFalse(VideoLogic.isLoggedIn(null))
        assertEquals("# Netscape HTTP Cookie File\n" +
            ".x.com\tTRUE\t/\tTRUE\t0\tauth_token\tabc\n" +
            ".x.com\tTRUE\t/\tTRUE\t0\tct0\td=e\n" +
            ".x.com\tTRUE\t/\tTRUE\t0\ttwid\tu%3D1\n", VideoLogic.cookieFile(header))
    }

    @Test fun writesCookieFile() {
        val folder = File(createTempDirectory().toFile(), "cookies")
        val file = VideoLogic.writeCookieFile(folder, "auth_token=abc; ct0=d")
        assertEquals(folder, file.parentFile)
        assertTrue(file.readText().contains("auth_token\tabc"))
        folder.parentFile!!.deleteRecursively()
    }

    @Test fun recognisesOnlyRealXLinks() {
        listOf("https://x.com/a/status/1", "https://mobile.twitter.com/a").forEach { assertTrue(it, VideoLogic.isX(it)) }
        listOf("https://netflix.com/a", "https://evil.com/x.com/", "https://x.com.evil.com/", "https://x.com@evil.com/")
            .forEach { assertFalse(it, VideoLogic.isX(it)) }
    }

    @Test fun suggestsLoginOnlyWhenItMightHelp() {
        val hidden = "ERROR: [twitter] 1: No video could be found in this tweet"
        VideoLogic.friendlyXError(hidden, false).let {
            assertTrue(it.mayNeedLogin); assertTrue(it.message!!.contains("登入 X"))
        }
        VideoLogic.friendlyXError(hidden, true).let {
            assertFalse(it.mayNeedLogin); assertTrue(it.message!!.contains("你的帳號"))
        }
        assertTrue(VideoLogic.friendlyXError("ERROR: NSFW tweet requires authentication", false).mayNeedLogin)
        assertFalse(VideoLogic.friendlyXError("ERROR: Connection timed out", false).mayNeedLogin)
        assertTrue(VideoLogic.friendlyXError("ERROR: Could not authenticate you", true).message!!.contains("失效"))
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
