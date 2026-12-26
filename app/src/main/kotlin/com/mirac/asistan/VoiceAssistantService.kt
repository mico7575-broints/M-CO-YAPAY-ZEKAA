package com.mirac.asistan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale

class VoiceAssistantService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "mico_voice_channel"
        @Volatile var instance: VoiceAssistantService? = null
        private var pendingSpeakText: String? = null
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()
        startForegroundSafe()
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe()
        val textToSpeak = intent?.getStringExtra("speak_text")
        if (!textToSpeak.isNullOrBlank()) {
            speak(textToSpeak)
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val tr = Locale("tr", "TR")
            val res = tts?.setLanguage(tr)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale.getDefault()
            }
            ttsReady = true
            pendingSpeakText?.let {
                pendingSpeakText = null
                speak(it)
            }
        }
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        if (!ttsReady || tts == null) {
            pendingSpeakText = text
            return
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mico_utt_${System.currentTimeMillis()}")
    }

    private fun startForegroundSafe() {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Miço Zeka Aktif")
            .setContentText("Sesli asistan ve arka plan desteği çalışıyor")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Miço Zeka Ses Servisi",
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
