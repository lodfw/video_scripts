package tw.videodl

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val engine by lazy { Engine(applicationContext) }
    private val worker = Executors.newCachedThreadPool()
    private val urlField by lazy { findViewById<EditText>(R.id.url) }
    private val analyzeButton by lazy { findViewById<Button>(R.id.analyze) }
    private val updateButton by lazy { findViewById<Button>(R.id.update) }
    private val message by lazy { findViewById<TextView>(R.id.message) }
    private val videoList by lazy { findViewById<LinearLayout>(R.id.videos) }
    private var activeDownloads = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        analyzeButton.setOnClickListener { analyze() }
        urlField.setOnEditorActionListener { _, _, _ -> analyze(); true }
        findViewById<Button>(R.id.paste).setOnClickListener {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
            if (text.isNullOrBlank()) show(message, "剪貼簿是空的，請先複製影片連結", true) else urlField.setText(text)
        }
        updateButton.setOnClickListener { update() }
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    /** 從 X 按「分享」進來時，自動填入並解析。 */
    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        urlField.setText(intent.getStringExtra(Intent.EXTRA_TEXT) ?: return)
        if (analyzeButton.isEnabled) analyze()
    }

    private fun show(view: TextView, text: String?, isError: Boolean = false) {
        view.text = text
        view.setTextColor(getColor(if (isError) R.color.bad else R.color.dim))
        view.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun describe(error: Throwable): String {
        val detail = (error as? UserError)?.detail
        return (error.message ?: error.toString()) + if (detail == null) "" else "\n\n詳細訊息：$detail"
    }

    /** 在背景執行 task，再回到畫面執行緒處理結果。 */
    private fun <T> inBackground(task: () -> T, done: (Result<T>) -> Unit) = worker.execute {
        val result = runCatching(task)
        runOnUiThread { if (!isDestroyed) done(result) }
    }

    private fun status(text: String) = runOnUiThread { show(message, text) }

    private fun setBusy(busy: Boolean) {
        analyzeButton.isEnabled = !busy
        updateButton.isEnabled = !busy && activeDownloads == 0
    }

    private fun analyze() {
        if (!analyzeButton.isEnabled) return
        val url = try {
            VideoLogic.extractUrl(urlField.text.toString())
        } catch (e: UserError) {
            return show(message, e.message, true)
        }
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(urlField.windowToken, 0)
        if (activeDownloads == 0) videoList.removeAllViews()
        setBusy(true)
        inBackground({ engine.analyze(url, ::status) }) { result ->
            setBusy(false)
            result.onSuccess { videos -> show(message, null); videos.forEach { addCard(url, it) } }
                .onFailure { show(message, describe(it), true) }
        }
    }

    private fun update() {
        setBusy(true)
        inBackground({ engine.update(::status) }) { result ->
            setBusy(false)
            result.onSuccess { show(message, "解析工具已是最新版（$it）") }
                .onFailure { show(message, "更新失敗。" + describe(it), true) }
        }
    }

    private fun addCard(url: String, video: Video) {
        val card = layoutInflater.inflate(R.layout.video, videoList, false)
        card.findViewById<TextView>(R.id.title).text = video.title
        card.findViewById<TextView>(R.id.duration).text = VideoLogic.formatTime(video.seconds)
        val group = card.findViewById<RadioGroup>(R.id.qualities)
        video.qualities.forEachIndexed { i, quality ->
            group.addView(RadioButton(this).apply {
                id = i + 1
                text = quality.label
                textSize = 16f
                minHeight = (48 * resources.displayMetrics.density).toInt()
            })
        }
        group.check(1)
        video.thumbnail?.let { address ->
            inBackground({ URL(address).openStream().use(BitmapFactory::decodeStream) }) { result ->
                result.getOrNull()?.let {
                    card.findViewById<ImageView>(R.id.thumbnail).apply { setImageBitmap(it); visibility = View.VISIBLE }
                }
            }
        }
        card.findViewById<Button>(R.id.download).setOnClickListener {
            download(card, url, video, video.qualities[group.checkedRadioButtonId - 1].value)
        }
        videoList.addView(card)
    }

    private fun download(card: View, url: String, video: Video, quality: String) {
        val button = card.findViewById<Button>(R.id.download)
        val bar = card.findViewById<ProgressBar>(R.id.progress)
        val text = card.findViewById<TextView>(R.id.status)
        val open = card.findViewById<Button>(R.id.open)
        val taskId = UUID.randomUUID().toString()

        setActive(+1)
        open.visibility = View.GONE
        bar.progress = 0
        bar.visibility = View.VISIBLE
        show(text, "開始下載…")
        button.text = "取消"
        button.setOnClickListener { button.isEnabled = false; worker.execute { engine.cancel(taskId) } }

        inBackground({
            engine.download(url, video, quality, taskId) { percent ->
                runOnUiThread {
                    bar.progress = maxOf(bar.progress, percent)
                    show(text, if (bar.progress >= 100) "處理影片中…" else "下載中 ${bar.progress}%")
                }
            }
        }) { result ->
            setActive(-1)
            bar.visibility = View.GONE
            button.isEnabled = true
            button.text = "下載到手機"
            button.setOnClickListener {
                val group = card.findViewById<RadioGroup>(R.id.qualities)
                download(card, url, video, video.qualities[group.checkedRadioButtonId - 1].value)
            }
            result.onSuccess { uri ->
                show(text, "已存到手機的「下載」資料夾")
                open.visibility = View.VISIBLE
                open.setOnClickListener { openFile(uri) }
            }.onFailure { show(text, describe(it), true) }
        }
    }

    /** 下載時保持螢幕開啟，避免系統中斷；也不允許同時更新工具。 */
    private fun setActive(change: Int) {
        activeDownloads += change
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (activeDownloads > 0) window.addFlags(flag) else window.clearFlags(flag)
        updateButton.isEnabled = activeDownloads == 0 && analyzeButton.isEnabled
    }

    private fun openFile(uri: Uri) = try {
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (e: ActivityNotFoundException) {
        show(message, "找不到可以播放的 App", true)
    }
}
