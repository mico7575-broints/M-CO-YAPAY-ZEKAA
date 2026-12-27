package com.mirac.asistan

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import org.json.JSONObject

class ActionExecutor(private val context: Context) {

    private var torchEnabled = false

    fun executeJson(json: String): String {
        return try {
            val obj = JSONObject(json)
            val intentType = obj.optString("intent", obj.optString("type", obj.optString("action", ""))).lowercase()
            when (intentType) {
                "open_app", "app" -> openApp(obj.optString("app", obj.optString("name", "")))
                "open_map", "map" -> openMap(obj.optString("query", obj.optString("location", "")))
                "call", "voice_call" -> callContact(obj.optString("name", obj.optString("target", "")))
                "send_message", "message", "whatsapp_send" -> sendMessage(
                    app = obj.optString("app", "whatsapp"),
                    target = obj.optString("name", obj.optString("target", "")),
                    text = obj.optString("text", ""),
                    autoSend = obj.optBoolean("autoSend", true)
                )
                "media", "volume" -> controlAudio(obj.optString("action", obj.optString("mode", "")))
                "torch", "flashlight" -> toggleTorch(obj.optBoolean("enabled", !torchEnabled))
                "settings", "open_settings" -> openSettings(obj.optString("section", obj.optString("target", "")))
                else -> "Bilinmeyen aksiyon: $intentType"
            }
        } catch (e: Exception) {
            "Aksiyon hatası: ${e.message}"
        }
    }

    fun openApp(rawName: String): String {
        val query = rawName.lowercase().trim()
        if (query.isEmpty()) return "Uygulama adı boş"

        val aliases = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "spotify" to listOf("com.spotify.music"),
            "kamera" to listOf("com.android.camera", "com.sec.android.app.camera"),
            "ayarlar" to listOf("com.android.settings"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "haritalar" to listOf("com.google.android.apps.maps"),
            "mesajlar" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
            "rehber" to listOf("com.android.contacts")
        )

        val pm = context.packageManager
        aliases.entries.firstOrNull { (k, _) -> query.contains(k) }?.value?.forEach { pkg ->
            pm.getLaunchIntentForPackage(pkg)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return "Açıldı: $pkg"
            }
        }

        val match = pm.getInstalledApplications(PackageManager.GET_META_DATA).firstOrNull { app ->
            val label = pm.getApplicationLabel(app).toString().lowercase()
            label.contains(query) || query.contains(label)
        } ?: return "Uygulama bulunamadı: $rawName"

        val launch = pm.getLaunchIntentForPackage(match.packageName) ?: return "Başlatılamadı"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return "Açıldı: ${pm.getApplicationLabel(match)}"
    }

    fun openMap(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "Konum boş"
        val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(q)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(geoIntent)
            "Haritalar açıldı: $q"
        } catch (_: Exception) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(q)}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(webIntent)
            "Tarayıcıda harita açıldı: $q"
        }
    }

    fun sendMessage(app: String, target: String, text: String, autoSend: Boolean): String {
        val cleanApp = app.lowercase().trim()
        val rawPhone = findPhoneByName(target) ?: target
        var digits = rawPhone.filter { it.isDigit() }
        if (digits.startsWith("0") && digits.length == 11) digits = "90$digits"

        if (cleanApp.contains("sms") || cleanApp.contains("mesaj")) {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$digits")).apply {
                    putExtra("sms_body", text)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            return "SMS açıldı"
        }

        val waUri = if (digits.isNotEmpty()) {
            Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=${Uri.encode(text)}")
        } else {
            Uri.parse("https://api.whatsapp.com/send?text=${Uri.encode(text)}")
        }
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, waUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (autoSend && MicoAccessibilityService.isReady()) {
                MicoAccessibilityService.instance?.sendWhatsAppMessage(messageText = null)
            }
            "WhatsApp açıldı"
        } catch (_: Exception) {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(share, "Mesaj gönder").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Paylaşım açıldı"
        }
    }

    fun callContact(name: String): String {
        val number = findPhoneByName(name) ?: return "Rehberde $name bulunamadı"
        context.startActivity(
            Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return "Arama başlatıldı: $name"
    }

    private fun controlAudio(action: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (action.lowercase()) {
            "volume_up", "up", "ses_ac" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Ses açıldı"
            }
            "volume_down", "down", "ses_kis" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Ses kısıldı"
            }
            "mute", "silent", "sessiz" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "Sessize alındı"
            }
            else -> "Ses komutu tanınmadı"
        }
    }

    private fun toggleTorch(enable: Boolean): String {
        return try {
            val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = camMgr.cameraIdList.firstOrNull() ?: return "Kamera bulunamadı"
            camMgr.setTorchMode(cameraId, enable)
            torchEnabled = enable
            if (enable) "Fener açıldı" else "Fener kapatıldı"
        } catch (e: Exception) {
            "Fener hatası: ${e.message}"
        }
    }

    private fun openSettings(section: String): String {
        val action = when (section.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "accessibility", "erisilebilirlik" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Ayarlar açıldı"
    }

    private fun findPhoneByName(name: String): String? {
        if (name.isBlank()) return null
        val cursor = context.contentResolver.query(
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
}
