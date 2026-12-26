package com.mirac.asistan

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var executor: ActionExecutor
    private var speechRecognizer: SpeechRecognizer? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = ActionExecutor(this)

        requestNeededPermissions()
        startVoiceService(null)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val hookJs = """
                        (function() {
                          if (window.__micoHooked) return;
                          window.__micoHooked = true;
                          let lastSpoken = "";
                          let lastCmd = "";
                          let timer = null;

                          function cleanText(node) {
                            if (!node || !node.innerText) return "";
                            return node.innerText.replace(/\s+/g, " ").trim();
                          }

                          function runCommandIfPresent(text) {
                            const mapMatch = text.match(/(?:HAR[İI]TA|KONUM)\s*:\s*([^\n]+)/i);
                            if (mapMatch && window.AndroidBridge && window.AndroidBridge.openMap) {
                              const q = mapMatch[1].trim();
                              const key = "MAP:" + q;
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.openMap(q);
                              }
                            }

                            const msgMatch = text.match(/MESAJ\s*:\s*([^|]+)\|([^|]+)\|(.+)/i);
                            if (msgMatch && window.AndroidBridge && window.AndroidBridge.sendMessage) {
                              const target = msgMatch[1].trim();
                              const app = msgMatch[2].trim();
                              const body = msgMatch[3].trim();
                              const key = "MSG:" + target + "|" + app + "|" + body;
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.sendMessage(app, target, body, true);
                              }
                            }

                            const callMatch = text.match(/ARA\s*:\s*([^\n]+)/i);
                            if (callMatch && window.AndroidBridge && window.AndroidBridge.callContact) {
                              const name = callMatch[1].trim();
                              const key = "CALL:" + name;
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.callContact(name);
                              }
                            }
                          }

                          function speakLatest(candidateText) {
                            const clean = (candidateText || "").trim();
                            if (!clean || clean.length < 2 || clean === lastSpoken) return;
                            clearTimeout(timer);
                            timer = setTimeout(() => {
                              lastSpoken = clean;
                              runCommandIfPresent(clean);
                              if (window.AndroidBridge && typeof window.AndroidBridge.speak === "function") {
                                window.AndroidBridge.speak(clean.slice(0, 800));
                              }
                            }, 500);
                          }

                          const observer = new MutationObserver((mutations) => {
                            for (const m of mutations) {
                              for (const added of m.addedNodes) {
                                if (added.nodeType !== 1) continue;
                                const el = added;
                                const cls = (el.className || "").toString().toLowerCase();
                                const role = (el.getAttribute && (el.getAttribute("data-role") || el.getAttribute("data-sender") || "")).toLowerCase();
                                if (cls.includes("user") || role.includes("user") || role.includes("me")) continue;
                                const txt = cleanText(el);
                                if (txt.length >= 2) speakLatest(txt);
                              }
                            }
                          });

                          if (document.body) {
                            observer.observe(document.body, { childList: true, subtree: true });
                          }
                        })();
                    """.trimIndent()
                    view?.evaluateJavascript(hookJs, null)
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread { request.grant(request.resources) }
                }
            }
            addJavascriptInterface(Bridge(), "AndroidBridge")
            loadUrl("https://Mico-YapayZeka.wuaze.com")
        }
        setContentView(webView)
    }

    private fun startVoiceService(speakText: String?) {
        val intent = Intent(this, VoiceAssistantService::class.java).apply {
            if (!speakText.isNullOrBlank()) putExtra("speak_text", speakText)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }

    private fun beginSpeechRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        runOnUiThread {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?: return
                        val safe = JSONObject.quote(text)
                        webView.evaluateJavascript(
                            "window.onNativeSpeechResult && window.onNativeSpeechResult($safe);",
                            null
                        )
                    }
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                }
                startListening(intent)
            }
        }
    }

    private fun openMapLocation(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "Konum boş"
        val geoUri = Uri.parse("geo:0,0?q=${Uri.encode(q)}")
        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            startActivity(mapIntent)
            "Haritalar açıldı: $q"
        } catch (_: Exception) {
            val fallback = Intent(Intent.ACTION_VIEW, geoUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(fallback)
            "Harita uygulaması açıldı: $q"
        }
    }

    private fun sendAppMessage(app: String, target: String, text: String, autoSend: Boolean): String {
        val cleanApp = app.lowercase().trim()
        val phone = findPhoneByName(target) ?: target.filter { it.isDigit() || it == '+' }

        if (cleanApp.contains("sms") || cleanApp.contains("mesaj")) {
            val smsUri = Uri.parse("smsto:$phone")
            val intent = Intent(Intent.ACTION_SENDTO, smsUri).apply {
                putExtra("sms_body", text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            return "SMS ekranı açıldı: $target"
        }

        // Varsayılan: WhatsApp (veya executor üzerinden aksiyon)
        val digits = phone.filter { it.isDigit() }
        val waUri = if (digits.isNotEmpty()) {
            Uri.parse("https://wa.me/$digits?text=${Uri.encode(text)}")
        } else {
            Uri.parse("https://wa.me/?text=${Uri.encode(text)}")
        }
        val waIntent = Intent(Intent.ACTION_VIEW, waUri).apply {
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            startActivity(waIntent)
            if (autoSend) {
                // Erişilebilirlik servisi açıksa mevcut whatsapp_send akışını da tetikleyebilirsin
                executor.executeJson(
                    JSONObject().apply {
                        put("type", "whatsapp_send")
                        put("name", target)
                        put("text", text)
                        put("autoSend", true)
                    }.toString()
                )
            }
            "WhatsApp açıldı: $target"
        } catch (_: Exception) {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(Intent.createChooser(share, "Mesaj gönder"))
            "Paylaşım menüsü açıldı"
        }
    }

    private fun callContactByName(name: String): String {
        val number = findPhoneByName(name) ?: return "Rehberde $name bulunamadı"
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
        return "Arama başlatıldı: $name ($number)"
    }

    private fun findPhoneByName(name: String): String? {
        if (name.isBlank()) return null
        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        ) ?: return null
        cursor.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        super.onDestroy()
    }

    inner class Bridge {
        @JavascriptInterface
        fun speak(text: String): String {
            runOnUiThread {
                val svc = VoiceAssistantService.instance
                if (svc != null) svc.speak(text) else startVoiceService(text)
            }
            return "SPEAKING"
        }

        @JavascriptInterface
        fun startListening(): String {
            beginSpeechRecognition()
            return "LISTENING"
        }

        @JavascriptInterface
        fun openMap(query: String): String {
            var res = "OK"
            val latch = CountDownLatch(1)
            runOnUiThread {
                try {
                    res = openMapLocation(query)
                } finally {
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            return res
        }

        @JavascriptInterface
        fun sendMessage(app: String, target: String, text: String, autoSend: Boolean): String {
            var res = "OK"
            val latch = CountDownLatch(1)
            runOnUiThread {
                try {
                    res = sendAppMessage(app, target, text, autoSend)
                } finally {
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            return res
        }

        @JavascriptInterface
        fun callContact(name: String): String {
            var res = "OK"
            val latch = CountDownLatch(1)
            runOnUiThread {
                try {
                    res = callContactByName(name)
                } finally {
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            return res
        }

        @JavascriptInterface
        fun executeAction(json: String): String {
            var result = "OK"
            val latch = CountDownLatch(1)
            runOnUiThread {
                try {
                    val obj = JSONObject(json)
                    when (obj.optString("type", obj.optString("action", ""))) {
                        "speak", "tts" -> {
                            val t = obj.optString("text", "")
                            val svc = VoiceAssistantService.instance
                            if (svc != null) svc.speak(t) else startVoiceService(t)
                            result = "SPEAKING"
                        }
                        "listen", "mic" -> {
                            beginSpeechRecognition()
                            result = "LISTENING"
                        }
                        "map", "open_map" -> {
                            result = openMapLocation(obj.optString("query", obj.optString("location", "")))
                        }
                        "message", "send_message" -> {
                            result = sendAppMessage(
                                obj.optString("app", "whatsapp"),
                                obj.optString("target", obj.optString("name", "")),
                                obj.optString("text", ""),
                                obj.optBoolean("autoSend", true)
                            )
                        }
                        "call", "voice_call" -> {
                            result = callContactByName(obj.optString("name", ""))
                        }
                        else -> result = executor.executeJson(json)
                    }
                } finally {
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            return result
        }
    }
}
