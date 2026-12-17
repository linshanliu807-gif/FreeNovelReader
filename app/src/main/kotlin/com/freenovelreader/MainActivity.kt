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
    private var fontSize = 21f
    private var paperColor = Color.rgb(218, 207, 183)
    private var textColor = Color.rgb(48, 42, 32)
    private val webChapterUrls = mutableListOf<String>()
    private val webChapterNames = mutableListOf<String>()
    private var tts: TextToSpeech? = null
    private var ttsOk = false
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
    private var speechActive = false
    private var speechSettingsButton: TextView? = null
    private var autoSettingsButton: TextView? = null

    private val h = Handler(Looper.getMainLooper())
    private val flip = object : Runnable {
        override fun run() {
            if (!auto) return
            nextPage()
            if (auto) h.postDelayed(this, 15000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pref = getSharedPreferences("reader", MODE_PRIVATE)
        night = pref.getBoolean("night", false)
        fontSize = pref.getFloat("font_size", 19f).coerceIn(16f, 30f)
        paperColor = pref.getInt("paper_color", Color.rgb(218,207,183))
        textColor = pref.getInt("text_color", Color.rgb(48,42,32))
        novel = pref.getString("novel", "") ?: ""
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
                    pos = 0
                    pageEnd = 0
                    pageHistory.clear()
                    pageHistory.add(0)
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
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        controlsVisible = false
        isReadingScreen = true
        startReadingSession()
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(8))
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
            setLineSpacing(dp(10).toFloat(), 1.32f)
            includeFontPadding = true
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(12), dp(12), dp(12))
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

        meter = textView("", 12f, mutedInk()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(8))
        }
        box.addView(meter, LinearLayout.LayoutParams(-1, -2))

        controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(5), 0, dp(4))
        }
        compactAction(controls, "目录") { showChapterDialog() }
        compactAction(controls, "搜索全文") { searchWholeBook() }
        compactAction(controls, "阅读设置") { showReaderSettings() }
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
        speechSettingsButton?.text = if (speechActive) "停止语音朗读" else "开始语音朗读"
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
        panel.addView(textView("每15秒自动翻页，可随时关闭。", 12f, mutedInk()).apply {
            setPadding(0, dp(3), 0, dp(8))
        })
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
            paperRow.addView(TextView(this).apply { text = pair.first; textSize = 11f; gravity = Gravity.CENTER; setTextColor(Color.DKGRAY); background = rounded(pair.second, 8); setPadding(dp(6),dp(10),dp(6),dp(10)); setOnClickListener { night=false; paperColor=pair.second; pref.edit().putBoolean("night",false).putInt("paper_color",paperColor).apply(); reader() } }, LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(4) })
        }
        panel.addView(paperRow)
        action(panel, "自定义文字颜色") { chooseTextColor() }
        panel.addView(textView("语音朗读", 15f, mutedInk(), true))
        panel.addView(textView("连续朗读当前章节剩余内容，完成后自动停止。", 12f, mutedInk()).apply {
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
        meter.text = "$percent%   ·   左右点按或滑动翻页 · 中间点按显示设置"
        save()
    }

    private fun nextPage() {
        if (novel.isBlank()) {
            Toast.makeText(this, "请先导入一本小说", Toast.LENGTH_SHORT).show()
            return
        }
        if (pos >= novel.length) {
            stopAutoFlip()
            Toast.makeText(this, "已经读到最后一页", Toast.LENGTH_SHORT).show()
            return
        }
        val next = pageEnd.coerceAtLeast((pos + 1).coerceAtMost(novel.length))
        pos = next
        if (pageHistory.isEmpty() || pageHistory.last() != pos) pageHistory.add(pos)
        drawPage()
    }

    private fun previousPage() {
        if (pageHistory.size > 1) {
            pageHistory.removeAt(pageHistory.lastIndex)
            pos = pageHistory.last()
        } else if (pos > 0) {
            // Fallback for progress saved by an older app version without page history.
            pos = (pos - 1200).coerceAtLeast(0)
            pageHistory.clear()
            pageHistory.add(pos)
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show()
            return
        }
        drawPage()
    }

    private fun startAutoFlip() {
        auto = true
        h.removeCallbacks(flip)
        h.postDelayed(flip, 15000)
        Toast.makeText(this, "已开启自动阅读（每15秒翻页）", Toast.LENGTH_SHORT).show()
    }

    private fun stopAutoFlip() {
        auto = false
        h.removeCallbacks(flip)
        updateControls()
    }

    private fun speak() {
        if (!ttsOk || novel.isEmpty()) {
            Toast.makeText(this, "语音引擎尚未准备好，请检查手机是否安装中文语音服务", Toast.LENGTH_LONG).show()
            return
        }
        speechText = novel
        speechOffset = pos.coerceIn(0, novel.length)
        speechActive = true
        speakNextChunk()
        updateControls()
    }

    private fun speakNextChunk() {
        if (!speechActive || speechOffset >= speechText.length) {
            speechActive = false
            updateControls()
            return
        }
        var end = minOf(speechText.length, speechOffset + 2200)
        val boundary = speechText.lastIndexOfAny(charArrayOf('。', '！', '？', '\n', '；'), end - 1)
        if (boundary > speechOffset + 500) end = boundary + 1
        val part = speechText.substring(speechOffset, end).trim()
        speechOffset = end
        tts?.speak(part, TextToSpeech.QUEUE_FLUSH, null, "reader-chunk")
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
    }

    private fun showChapterDialog() {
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


    private fun searchWholeBook() {
        if (novel.isBlank()) { Toast.makeText(this,"请先打开小说",Toast.LENGTH_SHORT).show(); return }
        val input=EditText(this).apply { hint="输入关键词"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("搜索全文").setView(input).setPositiveButton("搜索") { _,_ ->
            val key=input.text.toString().trim()
            if(key.isBlank()) return@setPositiveButton
            val hits=mutableListOf<Int>(); var from=0
            while(from<novel.length && hits.size<100) { val at=novel.indexOf(key,from,true); if(at<0)break; hits.add(at); from=at+key.length.coerceAtLeast(1) }
            if(hits.isEmpty()){Toast.makeText(this,"没有找到关键词",Toast.LENGTH_SHORT).show();return@setPositiveButton}
            val labels=hits.map { at -> val st=(at-25).coerceAtLeast(0); val en=(at+key.length+45).coerceAtMost(novel.length); "…"+novel.substring(st,en).replace("\n"," ")+"…" }
            AlertDialog.Builder(this).setTitle("找到 " + hits.size + " 处").setItems(labels.toTypedArray()){_,which->pos=hits[which];pageHistory.clear();pageHistory.add(pos);drawPage()}.setNegativeButton("关闭",null).show()
        }.setNegativeButton("取消",null).show()
    }

    private fun chooseTextColor() {
        val colors=intArrayOf(Color.rgb(48,42,32),Color.BLACK,Color.DKGRAY,Color.rgb(65,80,62),Color.rgb(105,65,45),Color.WHITE)
        val names=arrayOf("深棕","黑色","深灰","墨绿","棕色","白色")
        AlertDialog.Builder(this).setTitle("文字颜色").setItems(names){_,i->textColor=colors[i];pref.edit().putInt("text_color",textColor).apply();reader()}.setNegativeButton("取消",null).show()
    }

    private fun checkChineseTts() {
        val engine=tts
        if(engine==null || !ttsOk){AlertDialog.Builder(this).setTitle("语音服务未就绪").setMessage("TTS 是手机的文字转语音服务。请在系统设置中搜索“文字转语音”，启用一个引擎，并安装简体中文语音数据。").setPositiveButton("打开系统设置"){_,_->try{startActivity(Intent("com.android.settings.TTS_SETTINGS"))}catch(_:Exception){}}.setNegativeButton("取消",null).show();return}
        val result=engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        val msg=when(result){TextToSpeech.LANG_MISSING_DATA->"引擎已安装，但缺少简体中文语音数据。请进入引擎设置下载中文语音包。";TextToSpeech.LANG_NOT_SUPPORTED->"当前引擎不支持简体中文，请更换支持中文的 TTS 引擎。";else->"中文语音可用。现在可以开始朗读。"}
        AlertDialog.Builder(this).setTitle("中文语音检查").setMessage(msg).setPositiveButton("语音设置"){_,_->try{startActivity(Intent("com.android.settings.TTS_SETTINGS"))}catch(_:Exception){}}.setNegativeButton("完成",null).show()
    }

    private fun changeFont(delta: Float) {
        fontSize = (fontSize + delta).coerceIn(16f, 30f)
        pref.edit().putFloat("font_size", fontSize).apply()
        body.textSize = fontSize
        body.post { drawPage() }
    }

    private fun save() {
        val history = JSONArray()
        pageHistory.forEach { history.put(it) }
        pref.edit()
            .putString("book", book)
            .putString("novel", novel)
            .putInt("pos", pos.coerceIn(0, novel.length))
            .putString("page_history", history.toString())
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

    private fun webSource(initialUrl: String? = null) {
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
        Toast.makeText(this, "正在读取网页并清理广告…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val doc = Jsoup.connect(rawUrl)
                    .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                    .timeout(18000)
                    .followRedirects(true)
                    .get()
                val extracted = extractNovelContent(doc)
                if (extracted.second.length < 120) throw IllegalStateException("没有识别到足够正文；页面可能需要登录、动态加载或暂不支持")
                val title = extracted.first.ifBlank { doc.title().ifBlank { uri.host ?: "网页小说" } }
                val next = doc.select("a[rel=next], a.next, a#next, a:matchesOwn(下一章|下页|下一页)").firstOrNull()?.absUrl("href")
                runOnUiThread {
                    book = title.take(80)
                    novel = extracted.second
                    pos = 0
                    pageEnd = 0
                    pageHistory.clear()
                    pageHistory.add(0)
                    chapterTitles.clear()
                    chapterOffsets.clear()
                    chapterTitles.add(title.take(80))
                    chapterOffsets.add(0)
                    webChapterUrls.clear(); webChapterNames.clear()
                    val links = extractChapterLinks(doc)
                    webChapterUrls.addAll(links.map { it.first }); webChapterNames.addAll(links.map { it.second })
                    if (webChapterUrls.isEmpty()) { webChapterUrls.add(rawUrl); webChapterNames.add(title.take(80)) }
                    webNextUrl = next?.takeIf { it.startsWith("http") } ?: webChapterUrls.getOrNull(1)
                    pref.edit().putString("web_source_url", rawUrl).putString("last_web_url", rawUrl).apply()
                    save()
                    reader()
                    Toast.makeText(this, "已净化网页正文：$book", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "网页读取失败：" + (e.message ?: "请检查网址或网络"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadWebChapter(url: String?) {
        if (url.isNullOrBlank()) {
            Toast.makeText(this, "没有识别到下一章链接", Toast.LENGTH_SHORT).show()
            return
        }
        fetchWebChapter(url)
    }


    private fun extractChapterLinks(doc: Document): List<Pair<String,String>> {
        val chapterPattern=Regex("(第[零〇一二三四五六七八九十百千万两0-9]+章|序章|楔子|正文)")
        return doc.select("a[href]").mapNotNull { link ->
            val title=link.text().trim()
            val url=link.absUrl("href")
            if(url.startsWith("http") && title.length in 2..90 && chapterPattern.containsMatchIn(title)) url to title else null
        }.distinctBy { it.first }.take(500)
    }

    private fun extractNovelContent(doc: Document): Pair<String, String> {
        val title = doc.select("h1").firstOrNull()?.text()?.takeIf { it.isNotBlank() } ?: doc.title()
        val cleaned = doc.clone()
        cleaned.select("script,style,noscript,iframe,svg,canvas,form,button,input,nav,header,footer,aside,ins").remove()
        cleaned.select("[class*=advert i], [id*=advert i], [class*=banner i], [id*=banner i], [class*=popup i], [id*=popup i], [class*=recommend i], [id*=recommend i], [class*=comment i], [id*=comment i], .ad, .ads, .advertisement").remove()
        val candidates = cleaned.select("article, main, #content, #chapter-content, #read-content, .content, .chapter-content, .read-content, .article-content, .book-content, .txt")
        val best = candidates.maxByOrNull { it.text().length } ?: cleaned.body()
        val paragraphs = best.select("p").map { it.text().trim() }.filter { it.length > 1 }
        val text = if (paragraphs.sumOf { it.length } >= 120) paragraphs.joinToString("\n\n")
            else best.wholeText().lines().map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n")
        return title to text.trim()
    }

    private fun online() {
        box.removeAllViews()
        box.addView(textView("在线书架 · 公版书目", 21f, ink(), true).apply {
            setPadding(0, dp(8), 0, dp(15))
        })
        box.addView(textView("正在加载书目…", 14f, mutedInk()))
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
                    box.addView(textView("在线书架 · 公版书目", 21f, ink(), true).apply {
                        setPadding(0, dp(8), 0, dp(15))
                    })
                    books.forEach { item ->
                        val authors = item.optJSONArray("authors")
                        val author = if (authors != null && authors.length() > 0)
                            authors.getJSONObject(0).optString("name") else "作者未知"
                        action(box, item.optString("title") + "\n" + author) {
                            Toast.makeText(this, "当前版本仅展示公版书目，在线下载功能尚未开放。", Toast.LENGTH_LONG).show()
                        }
                    }
                    action(box, "返回书架") { home() }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    box.removeAllViews()
                    box.addView(textView("在线书目加载失败，请检查网络连接。", 14f, mutedInk()))
                    action(box, "返回书架") { home() }
                }
            }
        }
    }

    override fun onInit(status: Int) {
        ttsOk = status == TextToSpeech.SUCCESS
        if (ttsOk) {
            val languageResult = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE) ?: TextToSpeech.LANG_NOT_SUPPORTED
            if (languageResult == TextToSpeech.LANG_MISSING_DATA || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { runOnUiThread { if (speechActive) speakNextChunk() } }
                @Deprecated("Deprecated")
                override fun onError(utteranceId: String?) { runOnUiThread { speechActive = false; updateControls() } }
            })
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
        stopAutoFlip()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
