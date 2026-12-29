package org.example.tinyasrime

import android.Manifest
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.view.View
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
    private lateinit var recordButton: Button
    private val committed = StringBuilder()

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8) }
        status = TextView(this).apply { text = "TinyASR 实时离线语音 · 中文 / English"; textSize = 14f }
        recordButton = Button(this).apply {
            text = "🎙 开始实时语音输入"
            setOnClickListener { if (recording) stopRecording() else startRecording() }
        }
        root.addView(status)
        root.addView(recordButton)
        root.addView(Button(this).apply { text = "关闭键盘"; setOnClickListener { requestHideSelf(0) } })
        return root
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
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "请先打开应用并授予麦克风权限"; return
        }
        if (recording) return
        recording = true
        committed.clear()
        recordButton.text = "停止语音输入"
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
                main.post { status.text = "正在说话…识别结果会实时写入输入框" }
                val pcm = ShortArray(1600) // 100 ms chunks at 16 kHz
                while (recording) {
                    val count = ar.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        val floats = FloatArray(count) { i -> pcm[i] / 32768.0f }
                        val events = NativeAsr.push(floats)
                        main.post { consumeEvents(events, false) }
                    } else if (count < 0 && recording) {
                        throw IllegalStateException("录音读取失败：$count")
                    }
                }
                val finalEvents = NativeAsr.finish()
                main.post { consumeEvents(finalEvents, true) }
            } catch (e: Exception) {
                main.post { status.text = "输入失败：${e.message}" }
            } finally {
                try { ar?.stop() } catch (_: Exception) {}
                try { ar?.release() } catch (_: Exception) {}
                recorder = null
                recording = false
                main.post { recordButton.text = "🎙 开始实时语音输入" }
            }
        }
    }

    private fun stopRecording() {
        recording = false
        try { recorder?.stop() } catch (_: Exception) {}
        status.text = "正在完成最后一段识别…"
        recordButton.text = "正在结束…"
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
                        if (text.isNotEmpty()) {
                            currentInputConnection?.commitText(text, 1)
                            committed.append(text)
                        }
                    }
                    "partial" -> {
                        partial = wordsText(event.optJSONArray("open")) + wordsText(event.optJSONArray("tail"))
                        // Show unstable words directly in the target editor as composing text.
                        currentInputConnection?.setComposingText(partial, 1)
                    }
                }
            }
            if (finished) currentInputConnection?.finishComposingText()
            val languageLabel = when (lang) { "zh" -> "中文"; "en" -> "English"; else -> "正在判断语言" }
            status.text = when {
                finished -> "识别完成 · $languageLabel"
                partial.isNotEmpty() -> "$languageLabel · ${committed}$partial"
                lang != "pending" -> "$languageLabel · 正在实时识别…"
                else -> "正在听取语音，稍后开始显示文字…"
            }
        } catch (e: Exception) {
            status.text = "实时结果解析失败：${e.message}"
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
