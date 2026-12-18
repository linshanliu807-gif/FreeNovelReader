package com.freenovelreader

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.text.Html
import android.text.Layout
import android.text.StaticLayout
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var box: LinearLayout
    private lateinit var body: TextView
    private lateinit var meter: TextView
    private lateinit var pageSeek: SeekBar
    private lateinit var controls: LinearLayout
    private var controlsVisible = false
    private var touchDownX = 0f
    private var touchDownY = 0f
    private lateinit var pref: SharedPreferences

    private var novel = ""
    private var book = "欢迎使用"
    private var pos = 0
    private var pageEnd = 0
    private var night = false
    private var auto = false
    private var autoFlipSeconds = 15
    private var fontSize = 20f
    private var paperColor = Color.rgb(218, 207, 183)
    private var textColor = Color.rgb(48, 42, 32)
    private val webChapterUrls = mutableListOf<String>()
    private val webChapterNames = mutableListOf<String>()
    private var webDirectoryUrl: String? = null
    private var currentWebUrl: String? = null
    private var tts: TextToSpeech? = null
    private var ttsOk = false
    private var chineseTtsReady = false
    private var speechRate = 1.0f
    private var isReadingScreen = false
    private var readingStartedAt = 0L
    private var lastBodyWidth = 0
    private var lastBodyHeight = 0
    private var webNextUrl: String? = null
    private val pageHistory = mutableListOf<Int>()
    private val chapterTitles = mutableListOf<String>()
    private val chapterOffsets = mutableListOf<Int>()
    private var speechText = ""
    private var speechOffset = 0
    private var speechChunkEnd = 0
    private var speechLimit = 0
    private var speechUtteranceCounter = 0
    private var pageAnimating = false
    private var isHomeScreen = true
    private var systemBackCallback: android.window.OnBackInvokedCallback? = null
    private var speechActive = false
    private var speechSettingsButton: TextView? = null
    private var autoSettingsButton: TextView? = null

    private val h = Handler(Looper.getMainLooper())
    private val flip = object : Runnable {
        override fun run() {
            if (!auto) return
            nextPage()
            if (auto) h.postDelayed(this, autoFlipSeconds * 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerSystemBackCallback()
        pref = getSharedPreferences("reader", MODE_PRIVATE)
        night = pref.getBoolean("night", false)
        autoFlipSeconds = pref.getInt("auto_flip_seconds", 15).coerceIn(5, 60)
        speechRate = pref.getFloat("speech_rate", 1.0f).coerceIn(0.6f, 1.6f)
        fontSize = pref.getFloat("font_size", 20f).coerceIn(16f, 30f)
        paperColor = pref.getInt("paper_color", Color.rgb(218,207,183))
        textColor = pref.getInt("text_color", Color.rgb(48,42,32))
        currentWebUrl = pref.getString("web_source_url", null)
        webDirectoryUrl = pref.getString("web_directory_url", null)
        novel = pref.getString("novel", "") ?: ""
        restoreChapterIndex()
        restoreWebChapters()
        book = pref.getString("book", "欢迎使用") ?: "欢迎使用"
        pos = pref.getInt("pos", 0).coerceIn(0, novel.length)
        restorePageHistory()
        tts = TextToSpeech(this, this)
        home()
    }

    private fun restorePageHistory() {
        pageHistory.clear()
        try {
            val raw = pref.getString("page_history", "[]") ?: "[]"
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val value = array.optInt(i, -1)
                if (value in 0..novel.length) pageHistory.add(value)
            }
        } catch (_: Exception) {
            pageHistory.clear()
        }
        if (pageHistory.isEmpty() || pageHistory.last() != pos) {
            pageHistory.clear()
            pageHistory.add(pos)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun pageBackground(): Int = if (night) Color.rgb(27,29,33) else paperColor
    private fun ink(): Int = if (night) Color.rgb(232,230,222) else textColor
    private fun mutedInk(): Int = if (night) Color.rgb(165, 166, 169) else Color.rgb(130, 124, 114)
    private fun accent(): Int = if (night) Color.rgb(196, 166, 112) else Color.rgb(151, 105, 57)

    private fun rounded(color: Int, radius: Int = 18): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun textView(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun action(parent: LinearLayout, label: String, primary: Boolean = false, click: () -> Unit) {
        val color = if (primary) accent() else if (night) Color.rgb(48, 50, 55) else Color.WHITE
        val fg = if (primary) Color.WHITE else ink()
        parent.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(fg)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(color, 14)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })
    }

    private fun compactAction(parent: LinearLayout, label: String, click: () -> Unit) {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(ink())
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(12), dp(5), dp(12))
            background = rounded(if (night) Color.rgb(48, 50, 55) else Color.WHITE, 12)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginEnd = dp(5)
        })
    }

    private fun home() {
        isHomeScreen = true
        window.decorView.systemUiVisibility = 0
        stopAutoFlip()
        stopSpeech()
        finishReadingSession()
        isReadingScreen = false
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(20))
            setBackgroundColor(pageBackground())
        }
        setContentView(box)
        box.addView(textView("免费小说阅读器", 27f, ink(), true).apply {
            setPadding(0, dp(8), 0, dp(5))
        })
        box.addView(textView("简单、安静，专注阅读", 14f, mutedInk()).apply {
            setPadding(0, 0, 0, dp(25))
        })

        val recent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = rounded(if (night) Color.rgb(39, 41, 46) else Color.WHITE, 18)
        }
        recent.addView(textView("最近阅读", 13f, mutedInk()))
        recent.addView(textView(book, 20f, ink(), true).apply {
            setPadding(0, dp(10), 0, dp(6))
        })
        val percent = if (novel.isEmpty()) 0 else (pos * 100 / novel.length).coerceIn(0, 100)
        recent.addView(textView(if (novel.isEmpty()) "还没有导入书籍" else "阅读进度  $percent%", 13f, mutedInk()))
        box.addView(recent, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })

        action(box, if (novel.isEmpty()) "导入 TXT / EPUB 书籍" else "继续阅读", true) {
            if (novel.isEmpty()) pick() else reader()
        }
        action(box, "导入 TXT / EPUB") { pick() }
        action(box, "我的书架") { showLibrary(false) }
        action(box, "阅读历史") { showLibrary(true) }
        action(box, "网页小说 · 智能净化阅读") { webSource() }
        action(box, "书源管理中心") { sourceManager() }
        action(box, "在线书架 · 公版书") { online() }
        action(box, if (night) "切换日间阅读底色" else "切换夜间模式") {
            night = !night
            pref.edit().putBoolean("night", night).apply()
            home()
        }
        val minutes = pref.getLong("reading_ms", 0L) / 60000L
        box.addView(textView("累计阅读  $minutes 分钟", 13f, mutedInk()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(15), 0, 0)
        })
    }

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/epub+zip"))
        }
        startActivityForResult(intent, 5)
    }

    @Deprecated("Deprecated")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 5 || res != RESULT_OK) return
        val uri = data?.data ?: return
        thread {
            try {
                var name = "小说.txt"
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) name = cursor.getString(index) ?: name
                    }
                }
                val content = if (name.lowercase(Locale.ROOT).endsWith(".epub")) {
                    readEpub(uri)
                } else {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("无法打开所选文件")
                    decodeText(bytes)
                }
                runOnUiThread {
                    book = name.substringBeforeLast(".").ifBlank { name }
                    novel = content.replace("\r\n", "\n").replace('\r', '\n')
                    if (!name.lowercase(Locale.ROOT).endsWith(".epub")) buildTextChapters(novel)
                    saveChapterIndex()
                    pref.edit().putString("novel", novel).apply()
                    currentWebUrl = null
                    webDirectoryUrl = null
                    webChapterUrls.clear(); webChapterNames.clear()
                    pref.edit().remove("web_source_url").remove("web_directory_url").remove("web_chapters").apply()
                    pos = 0
                    pageEnd = 0
                    pageHistory.clear()
                    pageHistory.add(0)
                    restoreBookProgress()
                    save()
                    reader()
                    Toast.makeText(this, "已导入：$book", Toast.LENGTH_SHORT).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "导入失败：" + (error.message ?: "文件读取错误"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }
        try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            // Many Chinese TXT files use GBK/GB18030 rather than UTF-8.
        }
        return try {
            Charset.forName("GB18030").newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            Charset.forName("GBK").decode(ByteBuffer.wrap(bytes)).toString()
        }
    }

    private fun readEpub(uri: Uri): String {
        val entries = linkedMapOf<String, String>()
        ZipInputStream(contentResolver.openInputStream(uri)!!).use { zip ->
            var entry = zip.nextEntry
            val buffer = ByteArray(8192)
            while (entry != null) {
                if (!entry.isDirectory) {
                    val output = ByteArrayOutputStream()
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        if (count > 0) output.write(buffer, 0, count)
                    }
                    entries[entry.name] = output.toString("UTF-8")
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        val container = entries["META-INF/container.xml"]
            ?: throw IllegalStateException("EPUB 缺少 container.xml")
        val containerDoc = Jsoup.parse(container, "", Parser.xmlParser())
        val opfPath = containerDoc.selectFirst("rootfile")?.attr("full-path")
            ?: throw IllegalStateException("无法定位 EPUB 书籍目录")
        val opf = entries[opfPath] ?: throw IllegalStateException("EPUB 目录文件不存在")
        val opfDoc = Jsoup.parse(opf, "", Parser.xmlParser())
        val base = opfPath.substringBeforeLast("/", "").let { if (it.isEmpty()) "" else "$it/" }
        val manifest = mutableMapOf<String, String>()
        opfDoc.select("manifest item").forEach { item ->
            val id = item.attr("id")
            val href = item.attr("href")
            if (id.isNotBlank() && href.isNotBlank()) manifest[id] = base + href
        }
        val ordered = opfDoc.select("spine itemref").mapNotNull { ref -> manifest[ref.attr("idref")] }
        val htmlPaths = if (ordered.isNotEmpty()) ordered else entries.keys.filter {
            it.endsWith(".html", true) || it.endsWith(".xhtml", true)
        }
        val content = StringBuilder()
        chapterTitles.clear()
        chapterOffsets.clear()
        for (path in htmlPaths) {
            val raw = entries[path] ?: continue
            val doc = Jsoup.parse(raw)
            doc.select("script,style,nav,svg").remove()
            val title = doc.selectFirst("h1,h2,title")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: "第${chapterTitles.size + 1}章"
            val plain = doc.body()?.text()?.trim().orEmpty()
            if (plain.isBlank()) continue
            if (content.isNotEmpty()) content.append("\n\n")
            chapterTitles.add(title)
            chapterOffsets.add(content.length)
            content.append(title).append("\n\n").append(plain)
        }
        if (content.isEmpty()) throw IllegalStateException("EPUB 中没有找到可阅读的章节正文")
        return content.toString()
    }

    private fun reader() {
        isHomeScreen = false
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        controlsVisible = false
        isReadingScreen = true
        startReadingSession()
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(10))
            setBackgroundColor(pageBackground())
        }
        setContentView(box)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = textView("‹", 34f, accent()).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(14), 0)
            setOnClickListener {
                stopAutoFlip()
                stopSpeech()
                save()
                home()
            }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(42), dp(48)))
        header.addView(textView(book, 16f, ink(), true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(textView(if (night) "☀" else "☾", 23f, accent()).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(5), 0)
            setOnClickListener {
                night = !night
                pref.edit().putBoolean("night", night).apply()
                reader()
            }
        })
        box.addView(header, LinearLayout.LayoutParams(-1, dp(50)))

        body = TextView(this).apply {
            textSize = fontSize
            setTextColor(ink())
            typeface = Typeface.create("serif", Typeface.NORMAL)
            setLineSpacing(dp(8).toFloat(), 1.24f)
            letterSpacing = 0.012f
            includeFontPadding = true
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(8), dp(18), dp(8), dp(18))
            setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { touchDownX = event.x; touchDownY = event.y; true }
                    MotionEvent.ACTION_UP -> {
                        val dx = event.x - touchDownX
                        val dy = event.y - touchDownY
                        if (kotlin.math.abs(dx) > dp(45) && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            if (dx < 0) nextPage() else previousPage()
                        } else if (event.x < view.width * 0.30f) previousPage()
                        else if (event.x > view.width * 0.70f) nextPage()
                        else toggleReaderControls()
                        true
                    }
                    else -> true
                }
            }
            addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val width = right - left
                val height = bottom - top
                if ((width != lastBodyWidth || height != lastBodyHeight) && width > 0 && height > 0) {
                    lastBodyWidth = width
                    lastBodyHeight = height
                    drawPage()
                }
            }
        }
        box.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))

        meter = textView("", 11f, mutedInk()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(8))
        }
        box.addView(meter, LinearLayout.LayoutParams(-1, -2))
        pageSeek = SeekBar(this).apply {
            max = 1000
            progress = if (novel.isEmpty()) 0 else (pos * 1000 / novel.length).coerceIn(0, 1000)
            progressTintList = android.content.res.ColorStateList.valueOf(accent())
            thumbTintList = android.content.res.ColorStateList.valueOf(accent())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
                override fun onStartTrackingTouch(seekBar: SeekBar?) { stopAutoFlip() }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (novel.isNotEmpty()) {
                        pos = (novel.length.toLong() * (seekBar?.progress ?: 0) / 1000L).toInt()
                        pageHistory.clear()
                        pageHistory.add(pos)
                        drawPage()
                    }
                }
            })
        }
        box.addView(pageSeek, LinearLayout.LayoutParams(-1, dp(28)))
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(3))
        }
        val primaryTools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        compactAction(primaryTools, "目录") { showChapterDialog() }
        compactAction(primaryTools, "搜索") { searchWholeBook() }
        compactAction(primaryTools, "书签") { showBookmarks() }
        compactAction(primaryTools, "设置") { showReaderSettings() }
        val quickTools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        compactAction(quickTools, "上一章") { jumpChapter(-1) }
        compactAction(quickTools, "下一章") { jumpChapter(1) }
        compactAction(quickTools, "A−") { changeFont(-1f) }
        compactAction(quickTools, "A+") { changeFont(1f) }
        controls.addView(primaryTools)
        controls.addView(quickTools)
        box.addView(controls, LinearLayout.LayoutParams(-1, -2))
        body.post { drawPage() }
    }

    private fun toggleReaderControls() {
        controlsVisible = !controlsVisible
        updateControls()
    }

    private fun updateControls() {
        if (!::controls.isInitialized) return
        controls.visibility = if (controlsVisible) View.VISIBLE else View.GONE
        speechSettingsButton?.text = if (speechActive) "暂停朗读" else "开始 / 继续朗读"
        autoSettingsButton?.text = if (auto) "关闭自动阅读" else "开启自动阅读"
    }

    private fun showReaderSettings() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        panel.addView(textView("字体大小", 15f, mutedInk(), true))
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }
        val fontValue = textView(fontSize.toInt().toString() + " 号", 17f, ink(), true).apply {
            gravity = Gravity.CENTER
        }
        fun fontButton(label: String, delta: Float): TextView = TextView(this).apply {
            text = label
            textSize = 19f
            setTextColor(ink())
            gravity = Gravity.CENTER
            background = rounded(if (night) Color.rgb(48, 50, 55) else Color.rgb(242, 239, 232), 12)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener {
                changeFont(delta)
                fontValue.text = fontSize.toInt().toString() + " 号"
            }
        }
        fontRow.addView(fontButton("A−", -1f))
        fontRow.addView(fontValue, LinearLayout.LayoutParams(0, -2, 1f))
        fontRow.addView(fontButton("A+", 1f))
        panel.addView(fontRow)

        panel.addView(textView("自动阅读", 15f, mutedInk(), true))
        panel.addView(textView("每${autoFlipSeconds}秒自动翻页，可自定义速度。", 12f, mutedInk()).apply {
            setPadding(0, dp(3), 0, dp(8))
        })
        action(panel, "设置自动翻页速度") { chooseAutoFlipSpeed() }
        val autoButton = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(accent(), 12)
            setOnClickListener {
                if (auto) stopAutoFlip() else startAutoFlip()
                updateControls()
            }
        }
        autoSettingsButton = autoButton
        panel.addView(autoButton, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(18)
        })

        panel.addView(textView("阅读背景", 15f, mutedInk(), true))
        val paperRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(12)) }
        listOf("米黄" to Color.rgb(218,207,183), "浅黄" to Color.rgb(250,244,218), "护眼绿" to Color.rgb(211,226,204), "白色" to Color.WHITE, "浅灰" to Color.LTGRAY).forEach { pair ->
            paperRow.addView(TextView(this).apply { text = pair.first; textSize = 11f; gravity = Gravity.CENTER; setTextColor(Color.DKGRAY); background = rounded(pair.second, 8); setPadding(dp(6),dp(10),dp(6),dp(10)); setOnClickListener { night=false; paperColor=pair.second; pref.edit().putBoolean("night",false).putInt("paper_color",paperColor).apply(); applyReadingTheme() } }, LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(4) })
        }
        panel.addView(paperRow)
        action(panel, "自定义背景颜色") { chooseCustomColor(true) }
        action(panel, "字体颜色") { chooseTextColor() }
        action(panel, "自定义字体颜色") { chooseCustomColor(false) }
        panel.addView(textView("语音朗读", 15f, mutedInk(), true))
        panel.addView(textView("从当前段落朗读到本章结束；暂停后可从当前位置继续。", 12f, mutedInk()).apply {
            setPadding(0, dp(3), 0, dp(8))
        })
        val speechButton = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(accent(), 12)
            setOnClickListener {
                if (speechActive) stopSpeech() else speak()
                updateControls()
            }
        }
        speechSettingsButton = speechButton
        panel.addView(speechButton, LinearLayout.LayoutParams(-1, -2))
        action(panel, "语音朗读速度（当前 ${speechRate} 倍）") { chooseSpeechRate() }
        action(panel, "检查中文语音服务") { checkChineseTts() }

        val dialog = AlertDialog.Builder(this)
            .setTitle("阅读设置")
            .setView(panel)
            .setPositiveButton("完成", null)
            .create()
        dialog.setOnDismissListener {
            speechSettingsButton = null
            autoSettingsButton = null
        }
        dialog.show()
        updateControls()
    }

    private fun calculatePageEnd(start: Int): Int {
        if (start >= novel.length) return novel.length
        val width = (body.width - body.paddingLeft - body.paddingRight).coerceAtLeast(dp(100))
        val height = (body.height - body.paddingTop - body.paddingBottom).coerceAtLeast(dp(80))
        val limit = minOf(novel.length, start + 16000)
        val segment = novel.substring(start, limit)
        val layout = StaticLayout.Builder.obtain(segment, 0, segment.length, body.paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(body.lineSpacingExtra, body.lineSpacingMultiplier)
            .setIncludePad(body.includeFontPadding)
            .build()

        var lastVisibleLine = -1
        for (line in 0 until layout.lineCount) {
            if (layout.getLineBottom(line) <= height) lastVisibleLine = line else break
        }
        if (lastVisibleLine < 0) lastVisibleLine = 0
        val consumed = layout.getLineEnd(lastVisibleLine).coerceAtLeast(1)
        return (start + consumed).coerceAtMost(novel.length)
    }

    private fun drawPage() {
        if (!::body.isInitialized || body.width <= 0 || body.height <= 0) return
        if (novel.isBlank()) {
            pageEnd = 0
            body.text = "请先导入 TXT 或 EPUB 文件。"
            meter.text = "空书架"
            return
        }
        if (pos >= novel.length) {
            pageEnd = novel.length
            body.text = "本书已阅读完毕。\n\n返回书架后可以重新开始阅读。"
            meter.text = "阅读完成 · 100%"
            save()
            return
        }
        pageEnd = calculatePageEnd(pos).coerceAtLeast((pos + 1).coerceAtMost(novel.length))
        body.text = novel.substring(pos, pageEnd)
        val percent = (pos * 100 / novel.length).coerceIn(0, 100)
        meter.text = "$percent%  ·  左右滑动翻页  ·  中间轻点打开工具栏"
        if (::pageSeek.isInitialized) pageSeek.progress = (pos.toLong() * 1000L / novel.length).toInt().coerceIn(0, 1000)
        save()
    }

    private fun nextPage() {
        if (novel.isBlank()) {
            Toast.makeText(this, "请先导入一本小说", Toast.LENGTH_SHORT).show()
            return
        }
        if (pos >= novel.length) {
            if (currentWebUrl != null && (!webNextUrl.isNullOrBlank() || (currentWebUrl?.let { webChapterUrls.indexOf(it) } ?: -1) in 0 until (webChapterUrls.size - 1))) {
                loadNextWebChapter()
            } else {
                stopAutoFlip()
                Toast.makeText(this, "已经读到最后一页", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val next = pageEnd.coerceAtLeast((pos + 1).coerceAtMost(novel.length))
        if (next >= novel.length && currentWebUrl != null) {
            loadNextWebChapter()
            return
        }
        animatePageTurn(true) {
            pos = next
            if (pageHistory.isEmpty() || pageHistory.last() != pos) pageHistory.add(pos)
            drawPage()
        }
    }

    private fun animatePageTurn(forward: Boolean, changePage: () -> Unit) {
        if (pageAnimating || !::body.isInitialized || body.width <= 0) {
            if (!pageAnimating) changePage()
            return
        }
        pageAnimating = true
        body.animate().cancel()
        body.pivotX = if (forward) body.width.toFloat() else 0f
        body.pivotY = body.height / 2f
        body.cameraDistance = 14000f * resources.displayMetrics.density
        body.animate().rotationY(if (forward) -68f else 68f).alpha(0.92f)
            .translationX(if (forward) -dp(10).toFloat() else dp(10).toFloat())
            .setDuration(190L).withEndAction {
                changePage()
                body.rotationY = if (forward) 68f else -68f
                body.pivotX = if (forward) 0f else body.width.toFloat()
                body.translationX = if (forward) dp(10).toFloat() else -dp(10).toFloat()
                body.animate().rotationY(0f).alpha(1f).translationX(0f)
                    .setDuration(210L).withEndAction { pageAnimating = false }.start()
            }.start()
    }

    private fun previousPage() {
        val target = if (pageHistory.size > 1) {
            pageHistory.removeAt(pageHistory.lastIndex)
            pageHistory.last()
        } else if (pos > 0) {
            (pos - 1200).coerceAtLeast(0).also {
                pageHistory.clear()
                pageHistory.add(it)
            }
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show()
            return
        }
        animatePageTurn(false) {
            pos = target
            drawPage()
        }
    }

    private fun jumpChapter(delta: Int) {
        if (currentWebUrl != null && webChapterUrls.size > 1) {
            val current = webChapterUrls.indexOf(currentWebUrl)
            val target = (current + delta).coerceIn(0, webChapterUrls.lastIndex)
            if (current >= 0 && target != current) loadWebChapter(webChapterUrls[target])
            else Toast.makeText(this, "已经是本书的边界章节", Toast.LENGTH_SHORT).show()
            return
        }
        if (chapterOffsets.isEmpty()) {
            Toast.makeText(this, "这本书暂时没有识别到章节目录", Toast.LENGTH_SHORT).show()
            return
        }
        val current = chapterOffsets.indexOfLast { it <= pos }.let { if (it < 0) 0 else it }
        val target = (current + delta).coerceIn(0, chapterOffsets.lastIndex)
        if (target == current) {
            Toast.makeText(this, "已经是本书的边界章节", Toast.LENGTH_SHORT).show()
            return
        }
        pos = chapterOffsets[target].coerceIn(0, novel.length)
        pageHistory.clear()
        pageHistory.add(pos)
        drawPage()
    }

    private fun chooseAutoFlipSpeed() {
        val values = intArrayOf(5, 8, 10, 15, 20, 30, 45, 60)
        val labels = values.map { "$it 秒" }.toTypedArray()
        val selected = values.indexOf(autoFlipSeconds).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("自动翻页间隔")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                autoFlipSeconds = values[which]
                pref.edit().putInt("auto_flip_seconds", autoFlipSeconds).apply()
                if (auto) {
                    h.removeCallbacks(flip)
                    h.postDelayed(flip, autoFlipSeconds * 1000L)
                }
                dialog.dismiss()
                Toast.makeText(this, "已设置为每${autoFlipSeconds}秒翻页", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun startAutoFlip() {
        auto = true
        h.removeCallbacks(flip)
        h.postDelayed(flip, autoFlipSeconds * 1000L)
        Toast.makeText(this, "已开启自动阅读（每" + autoFlipSeconds + "秒翻页）", Toast.LENGTH_SHORT).show()
    }

    private fun stopAutoFlip() {
        auto = false
        h.removeCallbacks(flip)
        updateControls()
    }

    private fun speak() {
        if (!ttsOk || !chineseTtsReady || novel.isEmpty()) {
            Toast.makeText(this, "简体中文语音尚未就绪。请在阅读设置中点击“检查中文语音服务”，安装或启用中文语音数据。", Toast.LENGTH_LONG).show()
            return
        }
        tts?.setSpeechRate(speechRate)
        speechText = novel
        speechOffset = pos.coerceIn(0, novel.length)
        speechLimit = chapterOffsets.firstOrNull { it > speechOffset } ?: novel.length
        speechChunkEnd = speechOffset
        speechActive = true
        speakNextChunk()
        updateControls()
    }

    private fun speakNextChunk() {
        if (!speechActive || speechOffset >= speechLimit) {
            speechActive = false
            updateControls()
            return
        }
        var end = minOf(speechLimit, speechOffset + 220)
        val floor = minOf(speechOffset + 70, end)
        val boundary = speechText.indexOfAny(charArrayOf('。', '！', '？', '；', '，', '\n'), floor)
        if (boundary in floor until end) end = boundary + 1
        val part = speechText.substring(speechOffset, end).trim()
        speechChunkEnd = end
        speechOffset = end
        val utteranceId = "reader-chunk-" + (++speechUtteranceCounter)
        val result = tts?.speak(part, TextToSpeech.QUEUE_FLUSH, null, utteranceId) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.ERROR) {
            speechActive = false
            updateControls()
            Toast.makeText(this, "系统语音引擎未能开始朗读，请检查中文语音数据。", Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseSpeechRate() {
        val rates = floatArrayOf(0.7f, 0.85f, 1.0f, 1.15f, 1.3f, 1.5f)
        val labels = arrayOf("0.7 倍（较慢）", "0.85 倍", "1.0 倍（标准）", "1.15 倍", "1.3 倍", "1.5 倍（较快）")
        val selected = rates.indices.minByOrNull { kotlin.math.abs(rates[it] - speechRate) } ?: 2
        AlertDialog.Builder(this)
            .setTitle("语音朗读速度")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                speechRate = rates[which]
                pref.edit().putFloat("speech_rate", speechRate).apply()
                tts?.setSpeechRate(speechRate)
                dialog.dismiss()
                Toast.makeText(this, "语音速度已设为 " + labels[which], Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun stopSpeech() {
        speechActive = false
        tts?.stop()
        updateControls()
    }

    private fun buildTextChapters(text: String) {
        chapterTitles.clear()
        chapterOffsets.clear()
        val heading = Regex("(?m)^\\s*((第[零〇一二三四五六七八九十百千万两0-9]+[章节回卷部篇].{0,40})|(序章|楔子|前言|后记|番外.{0,30}))\\s*$")
        heading.findAll(text).forEach { match ->
            chapterTitles.add(match.groupValues[1].trim())
            chapterOffsets.add(match.range.first)
        }
        saveChapterIndex()
    }

    private fun saveChapterIndex() {
        val array = JSONArray()
        for (i in chapterTitles.indices) array.put(JSONObject().put("title", chapterTitles[i]).put("offset", chapterOffsets.getOrElse(i) { 0 }))
        pref.edit().putString("chapter_index", array.toString()).apply()
    }

    private fun restoreChapterIndex() {
        chapterTitles.clear(); chapterOffsets.clear()
        try {
            val array = JSONArray(pref.getString("chapter_index", "[]") ?: "[]")
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val title = item.optString("title")
                val offset = item.optInt("offset", -1)
                if (title.isNotBlank() && offset in 0..novel.length) { chapterTitles.add(title); chapterOffsets.add(offset) }
            }
        } catch (_: Exception) { chapterTitles.clear(); chapterOffsets.clear() }
        if (chapterTitles.isEmpty() && novel.isNotBlank()) buildTextChapters(novel)
    }

    private fun showChapterDialog() {
        if (currentWebUrl != null) {
            if (webChapterUrls.size >= 2) {
                AlertDialog.Builder(this).setTitle("小说目录（${webChapterUrls.size}章）").setItems(webChapterNames.toTypedArray()) { _, which -> loadWebChapter(webChapterUrls[which]) }.setNegativeButton("取消", null).show()
            } else if (!webDirectoryUrl.isNullOrBlank()) {
                loadWebDirectory(webDirectoryUrl!!)
            } else {
                AlertDialog.Builder(this).setTitle("暂未找到完整目录")
                    .setMessage("当前网址是章节页面，网页没有提供可识别的完整章节列表或目录入口。请先打开网站的小说目录页，再使用“读取目录”。应用不会把当前一章冒充整本书目录。")
                    .setPositiveButton("知道了", null).show()
            }
            return
        }
        if (webChapterUrls.isNotEmpty()) { AlertDialog.Builder(this).setTitle("小说目录").setItems(webChapterNames.toTypedArray()) { _, which -> loadWebChapter(webChapterUrls[which]) }.setNegativeButton("取消", null).show(); return }
        if (chapterOffsets.isEmpty()) {
            Toast.makeText(this, "当前书籍没有可用的章节目录；TXT 可尝试按章节标题识别。", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("小说目录")
            .setItems(chapterTitles.toTypedArray()) { _, which ->
                pos = chapterOffsets[which].coerceIn(0, novel.length)
                pageHistory.clear()
                pageHistory.add(pos)
                drawPage()
            }
            .setNegativeButton("取消", null)
            .show()
    }


    private fun bookmarkPrefKey(): String = "bookmarks_" + bookProgressKey()

    private fun readBookBookmarks(): JSONArray = try {
        JSONArray(pref.getString(bookmarkPrefKey(), "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun showBookmarks() {
        val options = arrayOf("添加当前页书签", "查看已保存书签", "清空本书书签")
        AlertDialog.Builder(this).setTitle("《" + book + "》书签").setItems(options) { _, which ->
            when (which) {
                0 -> {
                    val marks = readBookBookmarks()
                    val exists = (0 until marks.length()).any { marks.optJSONObject(it)?.optInt("pos", -1) == pos }
                    if (!exists) marks.put(JSONObject().put("pos", pos)
                        .put("label", chapterTitles.getOrNull(chapterOffsets.indexOfLast { it <= pos }) ?: book)
                        .put("created", System.currentTimeMillis()))
                    pref.edit().putString(bookmarkPrefKey(), marks.toString()).apply()
                    Toast.makeText(this, if (exists) "此处已经有书签" else "已添加本书书签", Toast.LENGTH_SHORT).show()
                }
                1 -> {
                    val marks = readBookBookmarks()
                    if (marks.length() == 0) {
                        AlertDialog.Builder(this).setMessage("本书还没有保存书签。").setPositiveButton("确定", null).show()
                    } else {
                        val labels = (0 until marks.length()).map { i ->
                            val item = marks.optJSONObject(i) ?: JSONObject()
                            val at = item.optInt("pos", 0).coerceIn(0, novel.length)
                            val start = (at - 20).coerceAtLeast(0)
                            val end = (at + 45).coerceAtMost(novel.length)
                            item.optString("label", "书签") + " · " + novel.substring(start, end).replace("\n", " ")
                        }.toTypedArray()
                        AlertDialog.Builder(this).setTitle("本书已保存书签").setItems(labels) { _, i ->
                            pos = marks.optJSONObject(i)?.optInt("pos", 0)?.coerceIn(0, novel.length) ?: 0
                            pageHistory.clear()
                            pageHistory.add(pos)
                            drawPage()
                        }.setNegativeButton("关闭", null).show()
                    }
                }
                2 -> {
                    AlertDialog.Builder(this).setTitle("清空本书书签？")
                        .setMessage("只会清除《" + book + "》的书签，不影响其他书籍。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清空") { _, _ ->
                            pref.edit().remove(bookmarkPrefKey()).apply()
                            Toast.makeText(this, "本书书签已清空", Toast.LENGTH_SHORT).show()
                        }.show()
                }
            }
        }.setNegativeButton("取消", null).show()
    }
    private fun searchWholeBook() {
        if (novel.isBlank()) { Toast.makeText(this, "请先打开一本小说", Toast.LENGTH_SHORT).show(); return }
        val input = EditText(this).apply { hint = "输入人名、地名或关键词"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("搜索全文").setView(input)
            .setPositiveButton("搜索") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isBlank()) return@setPositiveButton
                val hits = mutableListOf<Int>()
                var from = 0
                while (from < novel.length && hits.size < 300) {
                    val at = novel.indexOf(key, from, ignoreCase = true)
                    if (at < 0) break
                    hits.add(at)
                    from = at + key.length.coerceAtLeast(1)
                }
                if (hits.isEmpty()) {
                    AlertDialog.Builder(this).setMessage("没有找到“" + key + "”。").setPositiveButton("确定", null).show()
                } else {
                    showSearchResults(key, hits)
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun showSearchResults(key: String, hits: List<Int>) {
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        lateinit var dialog: AlertDialog
        hits.forEachIndexed { index, at ->
            val start = (at - 45).coerceAtLeast(0)
            val end = (at + key.length + 75).coerceAtMost(novel.length)
            val chapterIndex = chapterOffsets.indexOfLast { it <= at }
            val chapter = chapterTitles.getOrNull(chapterIndex) ?: if (currentWebUrl != null) book else "全文"
            val snippet = (if (start > 0) "…" else "") + novel.substring(start, end).replace("\n", " ").replace(Regex("\\s+"), " ") + if (end < novel.length) "…" else ""
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = rounded(if (night) Color.rgb(45,47,51) else Color.rgb(248,246,240), 12)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    pos = at
                    pageHistory.clear(); pageHistory.add(pos)
                    drawPage()
                    dialog.dismiss()
                }
            }
            card.addView(textView((index + 1).toString() + ". " + chapter, 12f, accent(), true))
            card.addView(textView(snippet, 15f, ink()).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(5), 0, 0) })
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        scroll.addView(list)
        dialog = AlertDialog.Builder(this).setTitle("找到 " + hits.size + " 处：" + key).setView(scroll)
            .setPositiveButton("关闭", null).create()
        dialog.show()
        dialog.window?.setLayout(-1, dp(560))
    }

    private fun chooseTextColor() {
        val colors=intArrayOf(Color.rgb(48,42,32),Color.BLACK,Color.DKGRAY,Color.rgb(65,80,62),Color.rgb(105,65,45),Color.WHITE)
        val names=arrayOf("深棕","黑色","深灰","墨绿","棕色","白色")
        AlertDialog.Builder(this).setTitle("文字颜色").setItems(names){_,i->textColor=colors[i];pref.edit().putInt("text_color",textColor).apply();applyReadingTheme()}.setNegativeButton("取消",null).show()
    }

    private fun chooseCustomColor(backgroundColor: Boolean) {
        val initial = if (backgroundColor) paperColor else textColor
        val hex = String.format("#%06X", 0xFFFFFF and initial)
        val input = EditText(this).apply { setText(hex); hint = "#RRGGBB"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle(if (backgroundColor) "自定义背景颜色" else "自定义文字颜色")
            .setMessage("输入十六进制颜色，例如 #DACEB7")
            .setView(input).setPositiveButton("应用") { _, _ ->
                try {
                    val value = Color.parseColor(input.text.toString().trim())
                    if (backgroundColor) paperColor = value else textColor = value
                    pref.edit().putInt(if (backgroundColor) "paper_color" else "text_color", value).apply()
                    night = false
                    pref.edit().putBoolean("night", false).apply()
                    applyReadingTheme()
                } catch (_: Exception) {
                    Toast.makeText(this, "颜色格式错误，请使用 #RRGGBB", Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun applyReadingTheme() {
        if (::box.isInitialized) box.setBackgroundColor(pageBackground())
        if (::body.isInitialized) { body.setBackgroundColor(pageBackground()); body.setTextColor(ink()); body.invalidate() }
        if (::meter.isInitialized) meter.setTextColor(mutedInk())
    }

    private fun checkChineseTts() {
        val engine=tts
        if(engine==null || !ttsOk){AlertDialog.Builder(this).setTitle("语音服务未就绪").setMessage("TTS 是手机的文字转语音服务。请在系统设置中搜索“文字转语音”，启用一个引擎，并安装简体中文语音数据。").setPositiveButton("打开系统设置"){_,_->try{startActivity(Intent("com.android.settings.TTS_SETTINGS"))}catch(_:Exception){}}.setNegativeButton("取消",null).show();return}
        val result=engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        chineseTtsReady = result >= TextToSpeech.LANG_AVAILABLE
        val msg=when(result){TextToSpeech.LANG_MISSING_DATA->"引擎已安装，但缺少简体中文语音数据。请进入引擎设置下载中文语音包。";TextToSpeech.LANG_NOT_SUPPORTED->"当前引擎不支持简体中文，请更换支持中文的 TTS 引擎。";else->"中文语音可用。现在可以开始朗读。"}
        AlertDialog.Builder(this).setTitle("中文语音检查").setMessage(msg).setPositiveButton("语音设置"){_,_->try{startActivity(Intent("com.android.settings.TTS_SETTINGS"))}catch(_:Exception){}}.setNegativeButton("完成",null).show()
    }

    private fun changeFont(delta: Float) {
        fontSize = (fontSize + delta).coerceIn(16f, 30f)
        pref.edit().putFloat("font_size", fontSize).apply()
        body.textSize = fontSize
        body.post { drawPage() }
    }

    private fun bookProgressKey(): String {
        return "book_progress_" + (book + "|" + novel.length + "|" + novel.hashCode()).hashCode()
    }

    private fun libraryId(title: String, content: String): String =
        (title + "|" + content.length + "|" + content.hashCode()).hashCode().toUInt().toString(16)

    private fun loadLibraryIndex(): JSONArray = try {
        JSONArray(pref.getString("library_index", "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun saveLibraryEntry() {
        if (novel.isBlank()) return
        val id = libraryId(book, novel)
        val fileName = "library_" + id + ".txt"
        // The content hash is part of the ID. Once written, a book file is immutable;
        // do not rewrite megabytes of text on every page turn.
        if (!getFileStreamPath(fileName).exists()) {
            try { openFileOutput(fileName, MODE_PRIVATE).use { it.write(novel.toByteArray(Charsets.UTF_8)) } }
            catch (_: Exception) { return }
        }
        val index = loadLibraryIndex()
        val existing = (0 until index.length()).firstOrNull { index.optJSONObject(it)?.optString("id") == id }
        val item = JSONObject()
            .put("id", id).put("title", book).put("file", fileName)
            .put("length", novel.length).put("position", pos.coerceIn(0, novel.length))
            .put("progress", if (novel.isEmpty()) 0 else (pos * 100 / novel.length).coerceIn(0, 100))
            .put("updated", System.currentTimeMillis())
            .put("type", if (!currentWebUrl.isNullOrBlank()) "网页" else "本地")
            .put("url", currentWebUrl ?: "")
        if (existing != null) index.put(existing, item) else index.put(item)
        val sorted = (0 until index.length()).mapNotNull { index.optJSONObject(it) }.sortedByDescending { it.optLong("updated") }
        val rebuilt = JSONArray()
        sorted.take(300).forEach { rebuilt.put(it) }
        pref.edit().putString("library_index", rebuilt.toString()).apply()

        val history = try { JSONArray(pref.getString("reading_history", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val hItem = JSONObject().put("id", id).put("title", book)
            .put("position", pos.coerceIn(0, novel.length))
            .put("progress", if (novel.isEmpty()) 0 else (pos * 100 / novel.length).coerceIn(0, 100))
            .put("time", System.currentTimeMillis())
        val entries = (0 until history.length()).mapNotNull { history.optJSONObject(it) }.filterNot { it.optString("id") == id }
        val newHistory = JSONArray()
        newHistory.put(hItem)
        entries.take(199).forEach { newHistory.put(it) }
        pref.edit().putString("reading_history", newHistory.toString()).apply()
    }

    private fun save() {
        val history = JSONArray()
        pageHistory.forEach { history.put(it) }
        val safePos = pos.coerceIn(0, novel.length)
        pref.edit()
            .putString("book", book)
            .putInt("pos", safePos)
            .putString("page_history", history.toString())
            .putInt(bookProgressKey() + "_pos", safePos)
            .putString(bookProgressKey() + "_history", history.toString())
            .apply()
        saveLibraryEntry()
    }

    private fun showLibrary(historyMode: Boolean) {
        isHomeScreen = false
        window.decorView.systemUiVisibility = 0
        box.removeAllViews()
        box.addView(textView(if (historyMode) "阅读历史" else "我的书架", 24f, ink(), true).apply { setPadding(0, dp(8), 0, dp(8)) })
        box.addView(textView(if (historyMode) "按最近阅读时间排列，点击可继续阅读。" else "导入的 TXT、EPUB 和网页小说会保存在这里。", 13f, mutedInk()).apply { setPadding(0, 0, 0, dp(14)) })
        val items = if (historyMode) {
            val history = try { JSONArray(pref.getString("reading_history", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            (0 until history.length()).mapNotNull { history.optJSONObject(it) }
        } else {
            val index = loadLibraryIndex()
            (0 until index.length()).mapNotNull { index.optJSONObject(it) }
        }
        if (items.isEmpty()) box.addView(textView(if (historyMode) "还没有阅读记录。打开一本书后，这里会自动记录。" else "书架还是空的。先导入 TXT / EPUB，或打开网页小说。", 14f, mutedInk()).apply { setPadding(0, dp(18), 0, dp(18)) })
        items.forEach { item ->
            val id = item.optString("id")
            val title = item.optString("title", "未命名书籍")
            val percent = item.optInt("progress", 0).coerceIn(0, 100)
            val stamp = item.optLong(if (historyMode) "time" else "updated")
            val date = java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(stamp))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(13), dp(12), dp(10))
                background = rounded(if (night) Color.rgb(39, 41, 46) else Color.WHITE, 14)
            }
            row.addView(textView(title, 16f, ink(), true))
            row.addView(textView(item.optString("type", "本地") + " · 阅读进度 " + percent + "% · " + date, 12f, mutedInk()).apply { setPadding(0, dp(5), 0, dp(8)) })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(textView("继续阅读", 13f, accent(), true).apply {
                setPadding(0, dp(8), dp(20), dp(5))
                setOnClickListener { openLibraryBook(id) }
            })
            if (!historyMode) actions.addView(textView("删除", 13f, Color.rgb(190, 75, 65)).apply {
                setPadding(dp(16), dp(8), dp(10), dp(5))
                setOnClickListener {
                    val current = loadLibraryIndex()
                    val at = (0 until current.length()).firstOrNull { current.optJSONObject(it)?.optString("id") == id }
                    if (at != null) {
                        val removed = current.optJSONObject(at)
                        try { deleteFile(removed?.optString("file") ?: "") } catch (_: Exception) {}
                        current.remove(at)
                        pref.edit().putString("library_index", current.toString()).apply()
                        showLibrary(false)
                    }
                }
            })
            row.addView(actions)
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
        action(box, "返回首页") { home() }
    }

    private fun openLibraryBook(id: String) {
        val index = loadLibraryIndex()
        val item = (0 until index.length()).mapNotNull { index.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
        if (item == null) {
            Toast.makeText(this, "书籍记录不存在", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            novel = openFileInput(item.optString("file")).bufferedReader(Charsets.UTF_8).use { it.readText() }
            book = item.optString("title", "未命名书籍")
            currentWebUrl = item.optString("url").takeIf { it.startsWith("http") }
            pos = 0
            pageHistory.clear()
            pageHistory.add(0)
            restoreBookProgress()
            save()
            reader()
        } catch (_: Exception) {
            Toast.makeText(this, "书籍文件无法读取，请重新导入。", Toast.LENGTH_LONG).show()
        }
    }

    private fun restoreBookProgress() {
        val key = bookProgressKey()
        pos = pref.getInt(key + "_pos", 0).coerceIn(0, novel.length)
        pageHistory.clear()
        try {
            val saved = JSONArray(pref.getString(key + "_history", "[]") ?: "[]")
            for (i in 0 until saved.length()) {
                val offset = saved.optInt(i, -1)
                if (offset in 0..novel.length) pageHistory.add(offset)
            }
        } catch (_: Exception) {
            pageHistory.clear()
        }
        if (pageHistory.isEmpty() || pageHistory.last() != pos) {
            pageHistory.clear()
            pageHistory.add(pos)
        }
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

    private fun webSource(initialUrl: String? = null) {
        isHomeScreen = false
        window.decorView.systemUiVisibility = 0
        box.removeAllViews()
        box.addView(textView("网页小说 · 智能净化", 23f, ink(), true).apply { setPadding(0, dp(8), 0, dp(8)) })
        box.addView(textView("粘贴小说章节网址，自动提取正文并过滤常见广告、弹窗和导航内容。", 14f, mutedInk()).apply { setPadding(0, 0, 0, dp(16)) })
        val urlInput = EditText(this).apply {
            hint = "https://网站/小说/章节.html"
            setText(initialUrl ?: pref.getString("last_web_url", ""))
            textSize = 15f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(ink())
            setHintTextColor(mutedInk())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(if (night) Color.rgb(48, 50, 55) else Color.WHITE, 14)
        }
        box.addView(urlInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        action(box, "提取正文并开始阅读", true) { fetchWebChapter(urlInput.text.toString().trim()) }
        action(box, "管理已保存书源") { sourceManager() }
        action(box, "返回书架") { home() }
        box.addView(textView("仅整理你有权访问的网页内容，不绕过登录、付费墙或 DRM。部分动态网页可能暂不支持。", 12f, mutedInk()))
    }

    private fun sourceManager() {
        isHomeScreen = false
        window.decorView.systemUiVisibility = 0
        box.removeAllViews()
        box.addView(textView("书源管理中心", 23f, ink(), true).apply { setPadding(0, dp(8), 0, dp(6)) })
        box.addView(textView("保存常用小说网站。点击书源可打开并粘贴章节地址；这里只保存名称和网址，不会自动登录网站。", 13f, mutedInk()).apply { setPadding(0, 0, 0, dp(15)) })
        val nameInput = EditText(this).apply {
            hint = "书源名称，例如：示例小说网"
            textSize = 15f
            setSingleLine(true)
            setTextColor(ink())
            setHintTextColor(mutedInk())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(if (night) Color.rgb(48, 50, 55) else Color.WHITE, 14)
        }
        val urlInput = EditText(this).apply {
            hint = "网站网址，例如：https://example.com"
            textSize = 15f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(ink())
            setHintTextColor(mutedInk())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(if (night) Color.rgb(48, 50, 55) else Color.WHITE, 14)
        }
        box.addView(nameInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        box.addView(urlInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        action(box, "保存书源", true) {
            val name = nameInput.text.toString().trim()
            val url = urlInput.text.toString().trim()
            val parsed = Uri.parse(url)
            if (name.isBlank() || parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank()) {
                Toast.makeText(this, "请填写名称和有效的 http/https 网址", Toast.LENGTH_LONG).show()
            } else {
                val sources = loadSources()
                val normalized = url.trimEnd('/')
                val index = (0 until sources.length()).firstOrNull {
                    sources.optJSONObject(it)?.optString("url")?.trimEnd('/') == normalized
                }
                val item = JSONObject().put("name", name).put("url", url)
                if (index != null) sources.put(index, item) else sources.put(item)
                pref.edit().putString("web_sources", sources.toString()).apply()
                Toast.makeText(this, "书源已保存", Toast.LENGTH_SHORT).show()
                sourceManager()
            }
        }
        val sources = loadSources()
        box.addView(textView("已保存书源（${sources.length()}）", 16f, ink(), true).apply {
            setPadding(0, dp(10), 0, dp(8))
        })
        if (sources.length() == 0) box.addView(textView("还没有书源。添加常用小说网站后，就能在这里快速打开。", 13f, mutedInk()))
        for (i in 0 until sources.length()) {
            val item = sources.optJSONObject(i) ?: continue
            val name = item.optString("name", "未命名书源")
            val url = item.optString("url")
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(8), dp(9))
                background = rounded(if (night) Color.rgb(39, 41, 46) else Color.WHITE, 13)
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(textView(name, 15f, ink(), true))
            info.addView(textView(url, 11f, mutedInk()))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "打开"
                textSize = 13f
                setTextColor(accent())
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener { webSource(url) }
            })
            row.addView(TextView(this).apply {
                text = "删除"
                textSize = 13f
                setTextColor(Color.rgb(190, 75, 65))
                setPadding(dp(10), dp(10), dp(8), dp(10))
                setOnClickListener {
                    val updated = loadSources()
                    val target = (0 until updated.length()).firstOrNull {
                        updated.optJSONObject(it)?.optString("url") == url
                    }
                    if (target != null) updated.remove(target)
                    pref.edit().putString("web_sources", updated.toString()).apply()
                    sourceManager()
                }
            })
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        action(box, "返回书架") { home() }
    }

    private fun loadSources(): JSONArray {
        return try { JSONArray(pref.getString("web_sources", "[]") ?: "[]") }
        catch (_: Exception) { JSONArray() }
    }

    private fun fetchWebChapter(rawUrl: String) {
        val uri = try { Uri.parse(rawUrl) } catch (_: Exception) { null }
        if (uri == null || uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank()) {
            Toast.makeText(this, "请输入有效的 http 或 https 网页地址", Toast.LENGTH_LONG).show()
            return
        }
        val wasKnownChapter = webChapterUrls.contains(rawUrl)
        Toast.makeText(this, "正在读取章节正文…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val doc = Jsoup.connect(rawUrl)
                    .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                    .timeout(25000).followRedirects(true).get()
                val extracted = extractNovelContent(doc)
                if (extracted.second.length < 120) throw IllegalStateException("提取到的正文不足；网页可能使用动态加载、登录或反爬保护")
                val title = extracted.first.ifBlank { doc.title().ifBlank { uri.host ?: "网页小说" } }
                val next = doc.select("a[rel=next], a.next, a#next, a:matchesOwn(下一章|下页)").firstOrNull()?.absUrl("href")
                val directory = extractDirectoryUrl(doc)
                val links = extractChapterLinks(doc)
                runOnUiThread {
                    book = title.take(100)
                    novel = extracted.second
                    pos = 0; pageEnd = 0
                    pageHistory.clear(); pageHistory.add(0)
                    chapterTitles.clear(); chapterOffsets.clear()
                    chapterTitles.add(title.take(100)); chapterOffsets.add(0)
                    if (!wasKnownChapter) {
                        webChapterUrls.clear(); webChapterNames.clear()
                        if (directory.isNullOrBlank()) webDirectoryUrl = null
                        if (links.size >= 2) {
                            webChapterUrls.addAll(links.map { it.first })
                            webChapterNames.addAll(links.map { it.second })
                        }
                    }
                    currentWebUrl = rawUrl
                    if (!directory.isNullOrBlank()) webDirectoryUrl = directory
                    val chapterIndex = webChapterUrls.indexOf(rawUrl)
                    webNextUrl = if (chapterIndex >= 0) webChapterUrls.getOrNull(chapterIndex + 1)
                        else next?.takeIf { it.startsWith("http") }
                    val edit = pref.edit().putString("web_source_url", rawUrl)
                        .putString("last_web_url", rawUrl).putString("novel", novel)
                    if (!webDirectoryUrl.isNullOrBlank()) edit.putString("web_directory_url", webDirectoryUrl) else edit.remove("web_directory_url")
                    edit.apply()
                    persistWebChapters()
                    save()
                    reader()
                    Toast.makeText(this, "已读取章节正文：" + book, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "网页读取失败：" + (e.message ?: "请检查网址和网络"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadWebChapter(url: String?) {
        if (url.isNullOrBlank()) {
            Toast.makeText(this, "没有找到下一章链接", Toast.LENGTH_SHORT).show()
            return
        }
        fetchWebChapter(url)
    }

    private fun loadNextWebChapter() {
        val index = currentWebUrl?.let { webChapterUrls.indexOf(it) } ?: -1
        val next = if (index >= 0) webChapterUrls.getOrNull(index + 1) else webNextUrl
        if (next.isNullOrBlank()) {
            Toast.makeText(this, "当前目录没有下一章。可先打开目录页重新读取章节列表。", Toast.LENGTH_LONG).show()
        } else {
            loadWebChapter(next)
        }
    }

    private fun extractDirectoryUrl(doc: Document): String? {
        val directoryWords = Regex("(目录|章节列表|全部章节|查看章节|返回书籍|全本)")
        val pageHost = Uri.parse(doc.location()).host
        return doc.select("a[href]").firstOrNull { link ->
            val label = (link.text() + " " + link.attr("title") + " " + link.attr("aria-label") + " " + link.className() + " " + link.id()).trim()
            val href = link.absUrl("href")
            href.startsWith("http") && directoryWords.containsMatchIn(label) &&
                (pageHost.isNullOrBlank() || Uri.parse(href).host == pageHost)
        }?.absUrl("href")
    }

    private fun extractChapterLinks(doc: Document): List<Pair<String,String>> {
        val chapterPattern = Regex("(第\\s*[零〇一二三四五六七八九十百千万两0-9]{1,8}\\s*[章节回卷篇部]|序章|楔子|终章|番外|chapter\\s*\\d+)", RegexOption.IGNORE_CASE)
        val excluded = Regex("(上一章|下一章|上一页|下一页|返回目录|目录|收藏|下载)", RegexOption.IGNORE_CASE)
        val pageHost = Uri.parse(doc.location()).host
        return doc.select("a[href]").mapNotNull { link ->
            val title = link.text().replace(Regex("\\s+"), " ").trim()
            val url = link.absUrl("href")
            val linkHost = try { Uri.parse(url).host } catch (_: Exception) { null }
            val context = link.parent()?.parent()?.let { it.className() + " " + it.id() } ?: ""
            val noisyContext = Regex("(recommend|related|rank|hot|footer|nav|advert|comment)", RegexOption.IGNORE_CASE)
            if (url.startsWith("http") && linkHost == pageHost && title.length in 2..100 &&
                chapterPattern.containsMatchIn(title) && !excluded.containsMatchIn(title) &&
                !noisyContext.containsMatchIn(context)) url to title else null
        }.distinctBy { it.first }.take(1000)
    }

    private fun persistWebChapters() {
        val array = JSONArray()
        for (i in webChapterUrls.indices) array.put(JSONObject().put("url", webChapterUrls[i]).put("title", webChapterNames.getOrElse(i) { "第" + (i + 1) + "章" }))
        pref.edit().putString("web_chapters", array.toString()).apply()
    }

    private fun restoreWebChapters() {
        webChapterUrls.clear(); webChapterNames.clear()
        try {
            val array = JSONArray(pref.getString("web_chapters", "[]") ?: "[]")
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val url = item.optString("url")
                if (url.startsWith("http")) { webChapterUrls.add(url); webChapterNames.add(item.optString("title", "第" + (i + 1) + "章")) }
            }
        } catch (_: Exception) { webChapterUrls.clear(); webChapterNames.clear() }
    }

    private fun loadWebDirectory(url: String) {
        Toast.makeText(this, "正在读取完整章节目录…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val gathered = linkedMapOf<String, String>()
                val visited = mutableSetOf<String>()
                var pageUrl: String? = url
                var pageCount = 0
                while (!pageUrl.isNullOrBlank() && pageCount < 20 && visited.add(pageUrl)) {
                    val pageDoc = Jsoup.connect(pageUrl)
                        .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                        .timeout(20000).followRedirects(true).get()
                    extractChapterLinks(pageDoc).forEach { gathered[it.first] = it.second }
                    val nextPage = pageDoc.select("a[rel=next], a.next, a:matchesOwn(下一页|下页)").firstOrNull()?.absUrl("href")
                    pageUrl = nextPage?.takeIf { next ->
                        val candidate = Uri.parse(next)
                        candidate.scheme in listOf("http", "https") && candidate.host == Uri.parse(url).host && !visited.contains(next)
                    }
                    pageCount++
                    if (gathered.size >= 1000) break
                }
                runOnUiThread {
                    if (gathered.size < 2) {
                        AlertDialog.Builder(this).setTitle("没有提取到完整目录")
                            .setMessage("目录页面已打开，但只识别到 " + gathered.size + " 个章节链接。该网站可能使用脚本生成目录，需要针对它的页面结构单独适配。")
                            .setPositiveButton("知道了", null).show()
                    } else {
                        webChapterUrls.clear(); webChapterNames.clear()
                        webChapterUrls.addAll(gathered.keys); webChapterNames.addAll(gathered.values)
                        persistWebChapters()
                        Toast.makeText(this, "已识别 " + gathered.size + " 个章节", Toast.LENGTH_LONG).show()
                        showChapterDialog()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "读取目录失败：" + (e.message ?: "网络错误"), Toast.LENGTH_LONG).show() }
            }
        }
    }


    private fun extractNovelContent(doc: Document): Pair<String, String> {
        val title = doc.select("h1").firstOrNull()?.text()?.takeIf { it.isNotBlank() } ?: doc.title()
        val cleaned = doc.clone()
        cleaned.select("script,style,noscript,iframe,svg,canvas,form,button,input,nav,header,footer,aside,ins").remove()
        cleaned.select("[class*=advert i], [id*=advert i], [class*=banner i], [id*=banner i], [class*=popup i], [id*=popup i], [class*=recommend i], [id*=recommend i], [class*=comment i], [id*=comment i], [class*=toolbar i], [id*=toolbar i], [class*=pagination i], [id*=pagination i], [class*=float i], [id*=float i], .ad, .ads, .advertisement").remove()
        val candidates = cleaned.select("article, #chapter-content, #read-content, .chapter-content, .read-content, .article-content, .book-content, #content, main, .content, .txt")
        val best = candidates.maxByOrNull { candidate -> candidate.select("p").sumOf { it.text().length } * 2 + candidate.text().length } ?: cleaned.body()
        val paragraphs = best.select("p").map { it.text().trim() }.filter { it.length > 1 }
        val text = if (paragraphs.sumOf { it.length } >= 120) paragraphs.joinToString("\n\n")
            else best.wholeText().lines().map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n")
        return title to text.trim()
    }

    private data class PublicDomainBook(val title: String, val author: String, val id: Int)

    private fun online() {
        isHomeScreen = false
        window.decorView.systemUiVisibility = 0
        box.removeAllViews()
        box.setPadding(dp(18), dp(18), dp(18), dp(12))
        box.addView(textView("公版名著书架", 24f, ink(), true).apply { setPadding(0, dp(4), 0, dp(6)) })
        box.addView(textView("免费阅读 · 下载后加入我的书架 · 中文原文", 13f, mutedInk()).apply { setPadding(0, 0, 0, dp(14)) })
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val catalog = listOf(
            PublicDomainBook("西游记", "吴承恩 · 中文原文", 23962),
            PublicDomainBook("三国志演义", "罗贯中 · 中文原文", 23950),
            PublicDomainBook("水浒传", "施耐庵 · 中文原文", 23863),
            PublicDomainBook("红楼梦", "曹雪芹 · 中文原文", 24264),
            PublicDomainBook("儒林外史", "吴敬梓 · 中文原文", 24032),
            PublicDomainBook("聊斋志异", "蒲松龄 · 中文原文", 51828),
            PublicDomainBook("镜花缘", "李汝珍 · 中文原文", 25377)
        )
        list.addView(textView("中国古典名著", 17f, ink(), true).apply { setPadding(0, dp(4), 0, dp(10)) })
        catalog.forEach { item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(13), dp(15), dp(12))
                background = rounded(if (night) Color.rgb(39, 41, 46) else Color.WHITE, 14)
            }
            card.addView(textView(item.title, 17f, ink(), true))
            card.addView(textView(item.author + " · Project Gutenberg 公版文本", 12f, mutedInk()).apply { setPadding(0, dp(4), 0, dp(7)) })
            card.addView(textView("下载并开始阅读  ›", 13f, accent(), true).apply {
                setPadding(0, dp(5), 0, dp(2))
                setOnClickListener { downloadClassic(item) }
            })
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
        list.addView(textView("说明：书籍来自 Project Gutenberg，提供公版原文。部分作品使用繁体字版本；下载需要网络连接。", 12f, mutedInk()).apply {
            setPadding(dp(3), dp(8), dp(3), dp(12))
        })
        action(box, "返回首页") { home() }
    }

    private fun downloadClassic(item: PublicDomainBook) {
        Toast.makeText(this, "正在下载《" + item.title + "》，请稍候…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val urls = listOf(
                    "https://www.gutenberg.org/cache/epub/" + item.id + "/pg" + item.id + ".txt",
                    "https://www.gutenberg.org/cache/epub/" + item.id + "/pg" + item.id + "-0.txt",
                    "https://www.gutenberg.org/cache/epub/" + item.id + "/pg" + item.id + "-images.txt"
                )
                var raw: String? = null
                var lastError: Exception? = null
                for (address in urls) {
                    var connection: java.net.HttpURLConnection? = null
                    try {
                        connection = java.net.URL(address).openConnection() as java.net.HttpURLConnection
                        connection.connectTimeout = 12000
                        connection.readTimeout = 25000
                        connection.instanceFollowRedirects = true
                        connection.setRequestProperty("User-Agent", "FreeNovelReader/1.16 Android")
                        if (connection.responseCode == 200) {
                            raw = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                            if (!raw.isNullOrBlank()) break
                        }
                    } catch (e: Exception) {
                        lastError = e
                    } finally {
                        connection?.disconnect()
                    }
                }
                val source = raw ?: throw (lastError ?: IllegalStateException("公版文本暂时无法连接，请稍后重试"))
                val cleaned = source
                    .replace(Regex("(?is)^.*?\\*\\*\\* START OF (?:THE|THIS) PROJECT GUTENBERG EBOOK[^\\n]*\\n"), "")
                    .replace(Regex("(?is)\\n\\s*\\*\\*\\* END OF (?:THE|THIS) PROJECT GUTENBERG EBOOK.*$"), "")
                    .trim()
                if (cleaned.length < 500) throw IllegalStateException("下载内容不完整，请稍后重试")
                runOnUiThread {
                    book = item.title
                    novel = cleaned.replace("\r\n", "\n").replace('\r', '\n')
                    currentWebUrl = null
                    webDirectoryUrl = null
                    webChapterUrls.clear()
                    webChapterNames.clear()
                    buildTextChapters(novel)
                    saveChapterIndex()
                    pos = 0
                    pageEnd = 0
                    pageHistory.clear()
                    pageHistory.add(0)
                    pref.edit().putString("novel", novel).remove("web_source_url")
                        .remove("web_directory_url").remove("web_chapters").apply()
                    save()
                    reader()
                    Toast.makeText(this, "《" + item.title + "》已下载并加入书架", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "下载失败：" + (e.message ?: "网络连接失败"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private fun registerSystemBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { handleBackNavigation() }
            systemBackCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback
            )
        }
    }

    private fun handleBackNavigation() {
        when {
            isReadingScreen -> {
                stopAutoFlip()
                stopSpeech()
                save()
                home()
            }
            !isHomeScreen -> home()
            else -> finish()
        }
    }

    @Deprecated("Deprecated in Android API; handled with OnBackInvokedCallback on Android 13+")
    override fun onBackPressed() {
        handleBackNavigation()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (isReadingScreen && event?.repeatCount == 0) {
            when (keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> { nextPage(); return true }
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> { previousPage(); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onInit(status: Int) {
        ttsOk = status == TextToSpeech.SUCCESS
        if (ttsOk) {
            tts?.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            val languageResult = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE) ?: TextToSpeech.LANG_NOT_SUPPORTED
            chineseTtsReady = languageResult >= TextToSpeech.LANG_AVAILABLE
            if (!chineseTtsReady) {
                runOnUiThread {
                    Toast.makeText(this, "系统语音引擎没有可用的简体中文语音包。打开阅读设置中的“检查中文语音服务”查看解决办法。", Toast.LENGTH_LONG).show()
                }
            }
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { runOnUiThread { if (speechActive) { pos = speechChunkEnd.coerceIn(0, novel.length); if (pageHistory.isEmpty() || pageHistory.last() != pos) pageHistory.add(pos); save(); if (isReadingScreen) drawPage(); speakNextChunk() } } }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { runOnUiThread { if (interrupted) { speechActive = false; updateControls() } } }
                @Deprecated("Deprecated")
                override fun onError(utteranceId: String?) { runOnUiThread { speechActive = false; updateControls(); Toast.makeText(this@MainActivity, "语音朗读失败，请检查系统语音引擎。", Toast.LENGTH_LONG).show() } }
            })
        } else {
            chineseTtsReady = false
            runOnUiThread { Toast.makeText(this, "手机没有可用的文字转语音服务，请在系统设置中安装或启用 TTS 引擎。", Toast.LENGTH_LONG).show() }
        }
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
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            systemBackCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
        stopAutoFlip()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
