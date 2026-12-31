package tw.videodl

import android.content.Intent
import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 用假的 cookie 測試登入頁與登出，不會連到真實帳號。 */
@RunWith(AndroidJUnit4::class)
class LoginTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val engine = Engine(instrumentation.targetContext)

    private fun logout() {
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync { engine.logout { done.countDown() } }
        assertTrue(done.await(60, TimeUnit.SECONDS))
    }

    /** 帶登入身分走完整的解析與下載，需用 -e videoUrl 指定影片網址。 */
    @Test fun analyzesAndDownloadsWithLogin() {
        val url = InstrumentationRegistry.getArguments().getString("videoUrl")
        assumeTrue(url != null)
        val video = engine.run { prepare {}; fetchVideos(url!!, withLogin = true) }.first()
        val file = engine.download(url!!, video, "best", withLogin = true, taskId = "test") {}
        val resolver = instrumentation.targetContext.contentResolver
        try {
            assertTrue(resolver.openInputStream(file)!!.use { it.readBytes() }.size > 1000)
            val cookies = File(instrumentation.targetContext.noBackupFilesDir, "cookies")
            assertEquals(0, cookies.list()!!.size)
        } finally {
            resolver.delete(file, null, null)
        }
    }

    @Test fun loginPageClosesAfterLoginAndLogoutClearsIt() {
        logout()
        assertFalse(engine.isLoggedIn)
        val page = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertFalse(page.isFinishing)
        listOf("auth_token=fake", "ct0=fake").forEach {
            CookieManager.getInstance().setCookie(Engine.X_URL, "$it; Domain=.x.com; Path=/; Secure; HttpOnly")
        }
        for (i in 1..120) if (!page.isFinishing) Thread.sleep(1000)
        assertTrue(page.isFinishing)
        assertTrue(engine.isLoggedIn)
        logout()
        assertFalse(engine.isLoggedIn)
    }
}
