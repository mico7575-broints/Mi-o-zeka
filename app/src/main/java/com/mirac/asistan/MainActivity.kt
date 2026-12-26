package com.mirac.asistan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var executor: ActionExecutor
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private lateinit var statusView: TextView

    private val geminiApiKey = "BURAYA_GEMINI_API_KEY"
    private val geminiModel = "gemini-2.5-flash"

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    .orEmpty()

                if (spoken.isNotBlank()) {
                    statusView.text = "Sen: $spoken\nMiço düşünüyor..."
                    askGeminiDirectly(spoken)
                }
            }
        }

    private val audioPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startListening()
            else statusView.text = "Mikrofon izni verilmedi."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = ActionExecutor(this)
        tts = TextToSpeech(this, this)

        statusView = TextView(this).apply {
            text = "Miço Zeka Hazır"
            textSize = 18f
            setPadding(40, 80, 40, 40)
        }

        val btnTalk = Button(this).apply {
            text = "Jarvis: Konuş"
            setOnClickListener { checkPermAndListen() }
        }

        val btnFlash = Button(this).apply {
            text = "Test: El Feneri Aç"
            setOnClickListener {
                val res = executor.executeJson("""{"action":"flashlight","on":true}""")
                statusView.text = res
                speak(res)
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(statusView)
            addView(btnTalk)
            addView(btnFlash)
        }

        setContentView(layout)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("tr", "TR")
            ttsReady = true
        }
    }

    private fun checkPermAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) startListening()
        else audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startListening() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Miço dinliyor...")
        }
        speechLauncher.launch(intent)
    }

    private fun askGeminiDirectly(userText: String) {
        Thread {
            try {
                val endpoint =
                    "https://generativelanguage.googleapis.com/v1beta/models/$geminiModel:generateContent?key=$geminiApiKey"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    connectTimeout = 15000
                    readTimeout = 25000
                    doOutput = true
                }

                val systemInstruction = JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            "Sen Miço Zeka adında Jarvis tarzı telefon asistanısın. Sadece JSON döndür: " +
                                """{"reply":"kısa Türkçe yanıt","action":"none|flashlight|open_settings|open_app|set_alarm","target":"","hour":7,"minute":30,"on":true}"""
                        )
                    )
                )
                val contents = JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", userText))
                    )
                )
                val payload = JSONObject()
                    .put("system_instruction", systemInstruction)
                    .put("contents", contents)
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
                    .toString()

                OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(payload) }

                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(raw)
                val modelJsonText = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()

                val cmdObj = JSONObject(modelJsonText)
                val reply = cmdObj.optString("reply", "Tamam.")
                val action = cmdObj.optString("action", "none")

                runOnUiThread {
                    statusView.text = "Sen: $userText\nMiço: $reply"
                    speak(reply)
                    if (action.isNotBlank() && action != "none") {
                        val execResult = executor.executeJson(modelJsonText)
                        statusView.append("\n[$execResult]")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusView.text = "Gemini hatası: ${e.message}"
                    speak("Bağlantı hatası oluştu.")
                }
            }
        }.start()
    }

    private fun speak(text: String) {
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mico_utt")
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
