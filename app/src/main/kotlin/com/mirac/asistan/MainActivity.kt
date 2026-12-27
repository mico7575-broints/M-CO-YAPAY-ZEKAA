package com.mirac.asistan

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
                          if (window.__micoJarvisHooked) return;
                          window.__micoJarvisHooked = true;
                          let lastSpoken = "";
                          let lastCmd = "";
                          let timer = null;

                          function cleanText(node) {
                            if (!node || !node.innerText) return "";
                            return node.innerText.replace(/\s+/g, " ").trim();
                          }

                          function dispatchJarvisFromText(text) {
                            const t = (text || "").trim();
                            if (!t || !window.AndroidBridge || !window.AndroidBridge.runJarvis) return;

                            const torchMatch = t.match(/\bfener[iİ]?\s*(aç|kapat)\b/i);
                            if (torchMatch) {
                              const enabled = /aç/i.test(torchMatch[1]);
                              const key = "TORCH:" + enabled;
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.runJarvis(JSON.stringify({ intent: "torch", enabled }));
                                return;
                              }
                            }

                            const volMatch = t.match(/\bses[iİ]?\s*(aç|kıs|sessiz)/i);
                            if (volMatch) {
                              const mode = /kıs/i.test(volMatch[1]) ? "volume_down" : (/sessiz/i.test(volMatch[1]) ? "mute" : "volume_up");
                              const key = "VOL:" + mode;
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.runJarvis(JSON.stringify({ intent: "media", action: mode }));
                                return;
                              }
                            }

                            const openAppMatch = t.match(/([A-Za-zÇĞİÖŞÜçğıöşü0-9\s]{2,30}?)(?:'[iyıuü]|yi|yı|yu|yü)?\s*(?:uygulamasını|uygulamas[ıi]|uygulamay[ıi])?\s*aç(?:ıyorum|ıldı)?\b/i);
                            if (openAppMatch && /(aç|uygulama)/i.test(t) && !/harita|konum|mesaj|kamera\s*fener/i.test(t)) {
                              const app = openAppMatch[1].trim();
                              const key = "APP:" + app.toLowerCase();
                              if (key !== lastCmd && app.length >= 2) {
                                lastCmd = key;
                                window.AndroidBridge.runJarvis(JSON.stringify({ intent: "open_app", app }));
                                return;
                              }
                            }

                            const mapMatch = t.match(/(?:HAR[İI]TA|KONUM)\s*:\s*([^\n]+)/i);
                            if (mapMatch) {
                              const q = mapMatch[1].trim();
                              const key = "MAP:" + q.toLowerCase();
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.runJarvis(JSON.stringify({ intent: "open_map", query: q }));
                              }
                            }

                            const msgMatch = t.match(/MESAJ\s*:\s*([^|]+)\|([^|]+)\|(.+)/i);
                            if (msgMatch) {
                              const target = msgMatch[1].trim();
                              const app = msgMatch[2].trim();
                              const body = msgMatch[3].trim();
                              const key = "MSG:" + target + "|" + app + "|" + body;
                              if (key !== lastCmd) {
                                lastCmd = key;
                                window.AndroidBridge.runJarvis(JSON.stringify({
                                  intent: "send_message",
                                  app,
                                  target,
                                  text: body,
                                  autoSend: true
                                }));
                              }
                            }
                          }

                          function speakLatest(candidateText) {
                            const clean = (candidateText || "").trim();
                            if (!clean || clean.length < 2 || clean === lastSpoken) return;
                            clearTimeout(timer);
                            timer = setTimeout(() => {
                              lastSpoken = clean;
                              dispatchJarvisFromText(clean);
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
            Manifest.permission.CAMERA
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
        fun runJarvis(json: String): String {
            var result = "OK"
            val latch = CountDownLatch(1)
            runOnUiThread {
                try {
                    val obj = JSONObject(json)
                    val intentName = obj.optString("intent", obj.optString("type", "")).lowercase()
                    when (intentName) {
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
                        else -> result = executor.executeJson(json)
                    }
                } finally {
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            return result
        }

        @JavascriptInterface
        fun executeAction(json: String): String = runJarvis(json)
    }
}
