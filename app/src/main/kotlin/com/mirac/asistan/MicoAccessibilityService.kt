package com.mirac.asistan

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class MicoAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: MicoAccessibilityService? = null
        @Volatile var pendingText: String? = null
        @Volatile var pendingAutoSend: Boolean = false
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val text = pendingText ?: return
        if (rootInActiveWindow == null) return

        handler.postDelayed({
            val currentText = pendingText ?: return@postDelayed
            if (fillAndSendWhatsApp(currentText, pendingAutoSend)) {
                pendingText = null
                pendingAutoSend = false
            }
        }, 900)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    fun fillAndSendWhatsApp(message: String, autoSend: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val edit = findFirstEditable(root) ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        val typed = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!typed) return false

        if (autoSend) {
            handler.postDelayed({
                val r = rootInActiveWindow ?: return@postDelayed
                val sendNodes = r.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")
                val target = sendNodes.firstOrNull()
                    ?: r.findAccessibilityNodeInfosByText("Gönder").firstOrNull()
                    ?: r.findAccessibilityNodeInfosByText("Send").firstOrNull()
                target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }, 350)
        }
        return true
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }
}
