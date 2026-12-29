package org.example.tinyasrime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

class TinyImeService : InputMethodService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var recording = false
    @Volatile private var recorder: AudioRecord? = null
    private lateinit var status: TextView
    private lateinit var candidateBar: LinearLayout
    private lateinit var keyArea: LinearLayout
    private var chineseMode = true
    private var symbolsMode = false
    private var shifted = false
    private var pinyinCode = ""
    private var punctuationIndex = 0
    private var englishBuffer = StringBuilder()
    private var spaceLongPressed = false
    private val spaceHold = Runnable {
        if (!spaceLongPressed) {
            spaceLongPressed = true
            startRecording()
        }
    }

    private data class Entry(val pinyin: String, val word: String)
    private val dictionary = listOf(
        Entry("nihao","你好"), Entry("ninhao","您好"), Entry("wo","我"), Entry("women","我们"),
        Entry("ni","你"), Entry("nin","您"), Entry("ta","他"), Entry("tamen","他们"),
        Entry("shi","是"), Entry("bu","不"), Entry("hao","好"), Entry("de","的"),
        Entry("le","了"), Entry("ma","吗"), Entry("ne","呢"), Entry("zai","在"),
        Entry("you","有"), Entry("ren","人"), Entry("zhongguo","中国"), Entry("zhongwen","中文"),
        Entry("yingwen","英文"), Entry("shijian","时间"), Entry("jintian","今天"),
        Entry("mingtian","明天"), Entry("zuotian","昨天"), Entry("xianzai","现在"),
        Entry("gongzuo","工作"), Entry("xuexi","学习"), Entry("shenghuo","生活"),
        Entry("shouji","手机"), Entry("dianhua","电话"), Entry("diannao","电脑"),
        Entry("shuru","输入"), Entry("shurufa","输入法"), Entry("yuyin","语音"),
        Entry("shibie","识别"), Entry("wangluo","网络"), Entry("mima","密码"),
        Entry("zhanghao","账号"), Entry("wenjian","文件"), Entry("kaishi","开始"),
        Entry("jieshu","结束"), Entry("queren","确认"), Entry("quxiao","取消"),
        Entry("keyi","可以"), Entry("bukeyi","不可以"), Entry("xuyao","需要"),
        Entry("xiexie","谢谢"), Entry("zaijian","再见"), Entry("zaoan","早安"),
        Entry("wanan","晚安"), Entry("qing","请"), Entry("qingwen","请问"),
        Entry("duibuqi","对不起"), Entry("meiguanxi","没关系"), Entry("meiyou","没有"),
        Entry("keyima","可以吗"), Entry("zenme","怎么"), Entry("weishenme","为什么"),
        Entry("shenme","什么"), Entry("nali","哪里"), Entry("zheli","这里"),
        Entry("nali","那里"), Entry("yige","一个"), Entry("zhege","这个"),
        Entry("nage","那个"), Entry("duoshao","多少"), Entry("haode","好的"),
        Entry("mingbai","明白"), Entry("zhidao","知道"), Entry("buzhidao","不知道"),
        Entry("xianzai","现在"), Entry("yihou","以后"), Entry("gongsi","公司"),
        Entry("kaifa","开发"), Entry("xitong","系统"), Entry("wenti","问题"),
        Entry("jiejue","解决"), Entry("fangfa","方法"), Entry("shijian","事件"),
        Entry("yonghu","用户"), Entry("shuju","数据"), Entry("anquan","安全"),
        Entry("mianfei","免费"), Entry("lixian","离线"), Entry("moxing","模型"),
        Entry("zhichi","支持"), Entry("gengxin","更新"), Entry("banben","版本"),
        Entry("shouquan","授权"), Entry("quanxian","权限"), Entry("shebei","设备"),
        Entry("yong","用"), Entry("hao","号"), Entry("da","大"), Entry("xiao","小"),
        Entry("ke","可"), Entry("bu","不"), Entry("zai","再"), Entry("lai","来"),
        Entry("qu","去"), Entry("kan","看"), Entry("ting","听"), Entry("shuo","说"),
        Entry("zuo","做"), Entry("chi","吃"), Entry("he","和"), Entry("ge","个"),
        Entry("ren","人"), Entry("jia","家"), Entry("xin","新"), Entry("lao","老"),
        Entry("ming","明"), Entry("tian","天"), Entry("di","地"), Entry("hao","好")
    )
    private val digitMap = mapOf(
        'a' to '2','b' to '2','c' to '2','d' to '3','e' to '3','f' to '3',
        'g' to '4','h' to '4','i' to '4','j' to '5','k' to '5','l' to '5',
        'm' to '6','n' to '6','o' to '6','p' to '7','q' to '7','r' to '7','s' to '7',
        't' to '8','u' to '8','v' to '8','w' to '9','x' to '9','y' to '9','z' to '9'
    )

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        status = TextView(this).apply {
            text = "TinyASR 离线输入 · 长按空格语音输入"
            textSize = 12f
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        candidateBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(42)
        }
        keyArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(status, LinearLayout.LayoutParams(-1, dp(28)))
        root.addView(candidateBar, LinearLayout.LayoutParams(-1, dp(42)))
        root.addView(keyArea, LinearLayout.LayoutParams(-1, -2))
        renderCandidates()
        renderKeyboard()
        return root
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun key(label: String, weight: Float = 1f, action: (() -> Unit)? = null): Button {
        return Button(this).apply {
            text = label
            textSize = 18f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(46)
            setPadding(dp(1), 0, dp(1), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), weight).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            if (action != null) setOnClickListener { action() }
        }
    }

    private fun addRow(labels: List<String>, weights: List<Float>? = null, action: (String) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        labels.forEachIndexed { i, label ->
            row.addView(key(label, weights?.getOrNull(i) ?: 1f) { action(label) })
        }
        keyArea.addView(row)
    }

    private fun renderKeyboard() {
        keyArea.removeAllViews()
        if (symbolsMode) {
            listOf("1234567890", "@#\$%&-*+()", ".,?!:;'\"").forEach { chars ->
                addRow(chars.map { it.toString() }) { insertText(it) }
            }
            addRow(listOf("ABC", "中/英", "空格", "删除", "返回")) {
                when (it) {
                    "ABC" -> symbolsMode = false
                    "中/英" -> toggleLanguage()
                    "空格" -> insertText(" ")
                    "删除" -> backspace()
                    "返回" -> symbolsMode = false
                }
                renderKeyboard()
            }
            installLongPressSpace()
            return
        }
        if (chineseMode) {
            addRow(listOf("1", "2\nABC", "3\nDEF")) { label ->
                val digit = label.substringBefore('\n')
                if (digit == "1") {
                    val marks = listOf("，", "。", "？", "！", "、", "；", "：")
                    insertText(marks[punctuationIndex % marks.size])
                    punctuationIndex++
                } else {
                    pinyinCode += digit
                    renderCandidates()
                }
            }
            addRow(listOf("4\nGHI", "5\nJKL", "6\nMNO")) { pinyinCode += it.substringBefore('\n'); renderCandidates() }
            addRow(listOf("7\nPQRS", "8\nTUV", "9\nWXYZ")) { pinyinCode += it.substringBefore('\n'); renderCandidates() }
            addRow(listOf("符号", "，。", "0\n空格", "删除"), listOf(1f,1f,1.3f,1f)) {
                when (it) {
                    "符号" -> { symbolsMode = true; renderKeyboard() }
                    "，。" -> insertText("，")
                    "0\n空格" -> { if (pinyinCode.isNotEmpty()) commitPinyinLiteral() else insertText(" ") }
                    "删除" -> { if (pinyinCode.isNotEmpty()) { pinyinCode = pinyinCode.dropLast(1); renderCandidates() } else backspace() }
                }
            }
            addRow(listOf("中/英", "切换键盘", "空格", "回车"), listOf(1f,1.4f,2f,1f)) {
                when (it) {
                    "中/英" -> toggleLanguage()
                    "切换键盘" -> { chineseMode = false; renderKeyboard() }
                    "空格" -> insertText(" ")
                    "回车" -> sendEnter()
                }
            }
        } else {
            val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            rows.forEachIndexed { idx, chars ->
                val labels = chars.map { if (shifted) it.uppercase() else it.toString() }
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                if (idx == 2) row.addView(key("⇧", 1.2f) { shifted = !shifted; renderKeyboard() })
                labels.forEach { label ->
                    row.addView(key(label, 1f) { insertText(label); if (shifted) { shifted = false; renderKeyboard() } })
                }
                if (idx == 2) row.addView(key("⌫", 1.2f) { backspace() })
                keyArea.addView(row)
            }
            addRow(listOf("?123", "中/英", ",", "English", ".", "空格", "回车"), listOf(1.2f,1.2f,0.7f,1.5f,0.7f,2.2f,1f)) {
                when (it) {
                    "?123" -> { symbolsMode = true; renderKeyboard() }
                    "中/英" -> toggleLanguage()
                    "," -> insertText(",")
                    "English" -> { chineseMode = true; renderKeyboard() }
                    "." -> insertText(".")
                    "空格" -> insertText(" ")
                    "回车" -> sendEnter()
                }
            }
        }
        if (chineseMode) installLongPressSpace()
        else installLongPressSpace()
    }

    private fun installLongPressSpace() {
        val row = keyArea.getChildAt(keyArea.childCount - 1) as? LinearLayout ?: return
        for (i in 0 until row.childCount) {
            val b = row.getChildAt(i) as? Button ?: continue
            if (b.text.toString() == "空格") {
                b.setOnTouchListener { _, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            spaceLongPressed = false
                            main.postDelayed(spaceHold, 450)
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            main.removeCallbacks(spaceHold)
                            if (spaceLongPressed) {
                                if (recording) stopRecording()
                            } else if (event.action == MotionEvent.ACTION_UP) {
                                insertText(" ")
                            }
                            true
                        }
                        else -> true
                    }
                }
            }
        }
    }

    private fun toggleLanguage() {
        chineseMode = !chineseMode
        pinyinCode = ""
        englishBuffer.clear()
        renderCandidates()
        renderKeyboard()
    }

    private fun renderCandidates() {
        if (!::candidateBar.isInitialized) return
        candidateBar.removeAllViews()
        if (chineseMode && pinyinCode.isNotEmpty()) {
            val matches = dictionary.filter { it.pinyin.mapNotNull(digitMap::get).joinToString("").startsWith(pinyinCode) }
                .sortedWith(compareBy<Entry> { it.pinyin.mapNotNull(digitMap::get).joinToString("").length }.thenBy { it.word.length })
                .distinctBy { it.word }.take(12)
            candidateBar.addView(TextView(this).apply {
                text = pinyinCode
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(6), 0, dp(6), 0)
            })
            matches.forEach { entry ->
                val b = Button(this).apply {
                    text = entry.word
                    textSize = 16f
                    isAllCaps = false
                    minWidth = 0
                    setPadding(dp(5), 0, dp(5), 0)
                    setOnClickListener {
                        currentInputConnection?.commitText(entry.word, 1)
                        pinyinCode = ""
                        renderCandidates()
                    }
                }
                candidateBar.addView(b, LinearLayout.LayoutParams(-2, dp(40)))
            }
        } else {
            candidateBar.addView(TextView(this).apply {
                text = if (chineseMode) "九宫格拼音" else "QWERTY English"
                textSize = 13f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, 0, 0)
            })
        }
    }

    private fun insertText(text: String) {
        if (chineseMode && pinyinCode.isNotEmpty()) commitPinyinLiteral()
        currentInputConnection?.commitText(text, 1)
    }

    private fun commitPinyinLiteral() {
        currentInputConnection?.commitText(pinyinCode, 1)
        pinyinCode = ""
        renderCandidates()
    }

    private fun backspace() {
        if (pinyinCode.isNotEmpty()) {
            pinyinCode = pinyinCode.dropLast(1)
            renderCandidates()
        } else {
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
    }

    private fun sendEnter() {
        val ic = currentInputConnection ?: return
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
        if (action != null && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED)
            ic.performEditorAction(action)
        else ic.commitText("\n", 1)
    }

    private fun ensureModels(): File {
        val dir = File(filesDir, "models").apply { mkdirs() }
        listOf("zh.tzf", "en-ru-uk.tzf", "tinylid.bin", "silero_vad.onnx").forEach { name ->
            val target = File(dir, name)
            if (!target.exists() || target.length() == 0L) {
                assets.open("models/$name").use { src -> target.outputStream().use { dst -> src.copyTo(dst) } }
            }
        }
        return dir
    }

    private fun startRecording() {
        if (recording) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "请先授予麦克风权限"
            val intent = Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return
        }
        recording = true
        status.text = "正在准备离线模型…"
        worker.execute {
            var ar: AudioRecord? = null
            try {
                val dir = ensureModels()
                NativeAsr.initialize(dir.absolutePath)?.let { throw IllegalStateException(it) }
                NativeAsr.begin()?.let { throw IllegalStateException(it) }
                val rate = 16000
                val minBytes = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBytes <= 0) throw IllegalStateException("设备不支持 16kHz 录音")
                ar = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(minBytes, 8192))
                if (ar.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("麦克风初始化失败")
                recorder = ar
                ar.startRecording()
                main.post { status.text = "正在听取语音 · 中文 / English 自动识别" }
                val pcm = ShortArray(1600)
                while (recording) {
                    val count = ar.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        val floats = FloatArray(count) { i -> pcm[i] / 32768.0f }
                        val events = NativeAsr.push(floats)
                        main.post { consumeEvents(events, false) }
                    } else if (count < 0 && recording) throw IllegalStateException("录音读取失败：$count")
                }
                val finalEvents = NativeAsr.finish()
                main.post { consumeEvents(finalEvents, true) }
            } catch (e: Exception) {
                main.post { status.text = "语音输入失败：${e.message}" }
            } finally {
                try { ar?.stop() } catch (_: Exception) {}
                try { ar?.release() } catch (_: Exception) {}
                recorder = null
                recording = false
                main.post { status.text = if (status.text.toString().startsWith("语音输入失败")) status.text else "语音输入结束" }
            }
        }
    }

    private fun stopRecording() {
        recording = false
        try { recorder?.stop() } catch (_: Exception) {}
        status.text = "正在完成最后一段识别…"
    }

    private fun consumeEvents(json: String, finished: Boolean) {
        try {
            val root = JSONObject(json)
            val lang = root.optString("language", "pending")
            val events = root.optJSONArray("events") ?: JSONArray()
            var partial = ""
            for (i in 0 until events.length()) {
                val event = events.optJSONObject(i) ?: continue
                when (event.optString("type")) {
                    "commit" -> {
                        val text = wordsText(event.optJSONArray("words"))
                        if (text.isNotEmpty()) currentInputConnection?.commitText(text, 1)
                    }
                    "partial" -> {
                        partial = wordsText(event.optJSONArray("open")) + wordsText(event.optJSONArray("tail"))
                        currentInputConnection?.setComposingText(partial, 1)
                    }
                }
            }
            if (finished) currentInputConnection?.finishComposingText()
            val label = when (lang) { "zh" -> "中文"; "en" -> "English"; else -> "判断语言中" }
            if (!finished) status.text = if (partial.isNotEmpty()) "$label · $partial" else "$label · 正在识别…"
            else status.text = "语音识别完成 · $label"
        } catch (e: Exception) {
            status.text = "识别结果解析失败：${e.message}"
        }
    }

    private fun wordsText(words: JSONArray?): String {
        if (words == null) return ""
        val out = StringBuilder()
        for (i in 0 until words.length()) out.append(words.optJSONObject(i)?.optString("text", "") ?: "")
        return out.toString()
    }

    override fun onDestroy() {
        recording = false
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        worker.shutdown()
        super.onDestroy()
    }
}
