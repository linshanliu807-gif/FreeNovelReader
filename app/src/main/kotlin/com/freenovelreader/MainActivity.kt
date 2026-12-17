package com.freenovelreader

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.text.Html
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var box: LinearLayout
    private lateinit var body: TextView
    private lateinit var meter: TextView
    private lateinit var pref: android.content.SharedPreferences

    private var novel = ""
    private var book = "欢迎使用"
    private var pos = 0
    private var night = false
    private var auto = false
    private var tts: TextToSpeech? = null
    private var ttsOk = false
    private var isReadingScreen = false
    private var readingStartedAt = 0L

    private val h = Handler(Looper.getMainLooper())
    private val flip = object : Runnable {
        override fun run() {
            if (!auto) return
            pos = (pos + 900).coerceAtMost(novel.length)
            drawPage()
            if (pos < novel.length) h.postDelayed(this, 12000) else auto = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pref = getSharedPreferences("reader", MODE_PRIVATE)
        night = pref.getBoolean("night", false)
        novel = pref.getString("novel", "") ?: ""
        book = pref.getString("book", "欢迎使用") ?: "欢迎使用"
        pos = pref.getInt("pos", 0).coerceIn(0, novel.length)
        tts = TextToSpeech(this, this)
        home()
    }

    private fun home() {
        finishReadingSession()
        isReadingScreen = false
        box = LinearLayout(this).apply {
            orientation = 1
            setPadding(20, 18, 20, 18)
        }
        setContentView(box)
        theme()
        box.addView(TextView(this).apply {
            text = "我的书架  ·  免费无广告"
            textSize = 23f
            setTextColor(if (night) Color.WHITE else Color.BLACK)
            setPadding(4, 12, 4, 22)
        })
        btn(box, "导入 TXT / EPUB") { pick() }
        btn(box, "在线书架（公版书）") { online() }
        btn(box, "继续阅读：$book") { reader() }
        btn(box, if (night) "切换日间模式" else "切换夜间模式") {
            night = !night
            pref.edit().putBoolean("night", night).apply()
            home()
        }
        val minutes = pref.getLong("reading_ms", 0L) / 60000L
        box.addView(TextView(this).apply {
            text = "累计阅读 $minutes 分钟"
            textSize = 15f
            setTextColor(if (night) Color.LTGRAY else Color.DKGRAY)
            setPadding(6, 24, 6, 8)
        })
    }

    private fun theme() {
        box.setBackgroundColor(if (night) Color.rgb(28, 29, 32) else Color.rgb(250, 247, 240))
    }

    private fun btn(parent: LinearLayout, label: String, act: () -> Unit) {
        parent.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 6 })
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/epub+zip"))
        }
        startActivityForResult(i, 5)
    }

    @Deprecated("Deprecated")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 5 || res != RESULT_OK) return
        val u = data?.data ?: return
        thread {
            try {
                var name = "小说.txt"
                contentResolver.query(u, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ix = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (ix >= 0) name = c.getString(ix) ?: name
                    }
                }
                val txt = if (name.lowercase().endsWith(".epub")) readEpub(u)
                else contentResolver.openInputStream(u)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }

                runOnUiThread {
                    book = name.substringBeforeLast(".")
                    novel = txt
                    pos = 0
                    save()
                    reader()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "读取失败：" + e.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun readEpub(u: Uri): String {
        val all = mutableListOf<String>()
        ZipInputStream(contentResolver.openInputStream(u)!!).use { zip ->
            var entry = zip.nextEntry
            val buffer = ByteArray(8192)
            while (entry != null) {
                if (!entry.isDirectory &&
                    (entry.name.endsWith(".html", true) || entry.name.endsWith(".xhtml", true))) {
                    val output = ByteArrayOutputStream()
                    while (true) {
                        val count = zip.read(buffer)
                        if (count <= 0) break
                        output.write(buffer, 0, count)
                    }
                    val raw = output.toString(Charsets.UTF_8.name())
                    val plain = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString().trim()
                    if (plain.isNotBlank()) all.add(plain)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return all.joinToString("\n\n")
    }

    private fun reader() {
        isReadingScreen = true
        startReadingSession()
        box = LinearLayout(this).apply {
            orientation = 1
            setPadding(16, 10, 16, 10)
        }
        setContentView(box)
        theme()
        box.addView(TextView(this).apply {
            text = book
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(if (night) Color.WHITE else Color.BLACK)
            setPadding(4, 8, 4, 12)
        })
        body = TextView(this).apply {
            textSize = 20f
            setLineSpacing(10f, 1.15f)
            setPadding(6, 8, 6, 8)
            setTextColor(if (night) Color.LTGRAY else Color.DKGRAY)
        }
        val sc = ScrollView(this)
        sc.addView(body)
        box.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        meter = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(if (night) Color.LTGRAY else Color.DKGRAY)
        }
        box.addView(meter)

        val row1 = LinearLayout(this)
        box.addView(row1)
        btn(row1, "上一页") {
            pos = (pos - 900).coerceAtLeast(0)
            drawPage()
        }
        btn(row1, "下一页") {
            pos = (pos + 900).coerceAtMost(novel.length)
            drawPage()
        }

        val row2 = LinearLayout(this)
        box.addView(row2)
        btn(row2, "自动翻页") {
            auto = !auto
            h.removeCallbacks(flip)
            if (auto) h.post(flip)
            Toast.makeText(this, if (auto) "每12秒翻页" else "已停止", Toast.LENGTH_SHORT).show()
        }
        btn(row2, "语音朗读") {
            if (ttsOk && novel.isNotEmpty()) {
                tts?.speak(novel.substring(pos).take(3500), TextToSpeech.QUEUE_FLUSH, null, "novel")
            } else {
                Toast.makeText(this, "请先打开小说", Toast.LENGTH_SHORT).show()
            }
        }
        btn(box, "返回书架") {
            auto = false
            h.removeCallbacks(flip)
            save()
            home()
        }
        drawPage()
    }

    private fun drawPage() {
        if (!::body.isInitialized) return
        val end = (pos + 1800).coerceAtMost(novel.length)
        body.text = if (novel.isBlank()) "请先导入 TXT 或 EPUB 文件。" else novel.substring(pos, end)
        meter.text = if (novel.isEmpty()) "0%" else (pos * 100 / novel.length).toString() + "%"
        save()
    }

    private fun save() {
        pref.edit()
            .putString("book", book)
            .putString("novel", novel)
            .putInt("pos", pos.coerceIn(0, novel.length))
            .apply()
    }

    private fun startReadingSession() {
        if (readingStartedAt == 0L) readingStartedAt = System.currentTimeMillis()
    }

    private fun finishReadingSession() {
        if (readingStartedAt == 0L) return
        val elapsed = (System.currentTimeMillis() - readingStartedAt).coerceAtLeast(0L)
        val total = pref.getLong("reading_ms", 0L) + elapsed
        pref.edit().putLong("reading_ms", total).apply()
        readingStartedAt = 0L
    }

    private fun online() {
        box.removeAllViews()
        box.addView(TextView(this).apply {
            text = "正在加载公版书目…"
            textSize = 18f
            setTextColor(if (night) Color.WHITE else Color.BLACK)
        })
        thread {
            try {
                val connection = java.net.URL("https://gutendex.com/books/?page=1")
                    .openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 12000
                connection.readTimeout = 12000
                val json = JSONObject(BufferedReader(InputStreamReader(connection.inputStream)).use { it.readText() })
                connection.disconnect()
                val results = json.getJSONArray("results")
                val books = (0 until minOf(results.length(), 25)).map { results.getJSONObject(it) }
                runOnUiThread {
                    box.removeAllViews()
                    box.addView(TextView(this).apply {
                        text = "在线书架 · 公版书目"
                        textSize = 20f
                        setTextColor(if (night) Color.WHITE else Color.BLACK)
                    })
                    books.forEach { item ->
                        val authors = item.optJSONArray("authors")
                        val author = if (authors != null && authors.length() > 0)
                            authors.getJSONObject(0).optString("name") else "作者未知"
                        btn(box, item.optString("title") + "\n" + author) {
                            Toast.makeText(this, "首版只展示书目，在线下载尚未实现。", Toast.LENGTH_LONG).show()
                        }
                    }
                    btn(box, "返回书架") { home() }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    box.removeAllViews()
                    btn(box, "返回书架") { home() }
                    Toast.makeText(this, "网络加载失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onInit(status: Int) {
        ttsOk = status == TextToSpeech.SUCCESS
        if (ttsOk) tts?.language = Locale.getDefault()
    }

    override fun onResume() {
        super.onResume()
        if (isReadingScreen) startReadingSession()
    }

    override fun onPause() {
        if (isReadingScreen) finishReadingSession()
        super.onPause()
        save()
    }

    override fun onDestroy() {
        h.removeCallbacks(flip)
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
