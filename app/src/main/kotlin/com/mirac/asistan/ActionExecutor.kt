package com.mirac.asistan

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import org.json.JSONObject

class ActionExecutor(private val context: Context) {

    fun executeJson(jsonStr: String): String {
        val obj = JSONObject(jsonStr)
        val type = obj.optString("type", obj.optString("action", ""))
        return when (type) {
            "whatsapp_send", "whatsapp" -> {
                val name = obj.optString("name", obj.optString("target", ""))
                val text = obj.optString("text", "")
                val autoSend = obj.optBoolean("autoSend", true)
                sendWhatsAppByName(name, text, autoSend)
            }
            "open_accessibility" -> {
                val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                "Erişilebilirlik ayarları açıldı."
            }
            else -> "Desteklenmeyen aksiyon: $type"
        }
    }

    fun sendWhatsAppByName(name: String, message: String, autoSend: Boolean): String {
        val digits = findPhoneByName(name)?.replace(Regex("[^0-9+]"), "") ?: ""
        MicoAccessibilityService.pendingText = message
        MicoAccessibilityService.pendingAutoSend = autoSend

        val intent = if (digits.isNotBlank()) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}"))
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://send?text=${Uri.encode(message)}"))
        }.apply {
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (digits.isNotBlank()) "WhatsApp açıldı ($name: $digits)" else "WhatsApp açıldı (rehberde numara bulunamadı)"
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
            if (it.moveToFirst()) {
                return it.getString(0)
            }
        }
        return null
    }
}
