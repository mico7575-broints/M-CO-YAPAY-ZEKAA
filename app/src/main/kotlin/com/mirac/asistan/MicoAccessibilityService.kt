package com.mirac.asistan

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class MicoAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: MicoAccessibilityService? = null

        fun isReady(): Boolean = instance != null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // İhtiyaç halinde gelen pencere/bildirim olayları burada izlenebilir.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun performGlobal(action: Int): Boolean = performGlobalAction(action)

    fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return false

        val matches = root.findAccessibilityNodeInfosByText(query.trim())
        for (node in matches) {
            if (clickNodeOrParent(node)) return true
        }

        val fallback = findNodeRecursive(root) { node ->
            val text = node.text?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            text.contains(needle) || desc.contains(needle)
        }
        return fallback != null && clickNodeOrParent(fallback)
    }

    fun clickByViewId(viewId: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
        for (node in nodes) {
            if (clickNodeOrParent(node)) return true
        }
        return false
    }

    fun tapCoordinates(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun setTextInFocusedOrFirstInput(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableNode(root) ?: return false

        val focusArgs = Bundle()
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val setTextArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setTextArgs)
    }

    /**
     * WhatsApp sohbeti açıksa metni kutuya yazar (isteğe bağlı) ve Gönder butonuna basar.
     * URL/intent ile metin zaten dolu açıldıysa text parametresini boş veya null geçebilirsiniz.
     */
    fun sendWhatsAppMessage(messageText: String? = null, retryCount: Int = 6, delayMs: Long = 700L) {
        fun attempt(remaining: Int) {
            val root = rootInActiveWindow
            if (root == null) {
                if (remaining > 0) {
                    mainHandler.postDelayed({ attempt(remaining - 1) }, delayMs)
                }
                return
            }

            val pkg = root.packageName?.toString().orEmpty()
            val isWhatsApp = pkg.contains("whatsapp", ignoreCase = true)

            if (!isWhatsApp) {
                if (remaining > 0) {
                    mainHandler.postDelayed({ attempt(remaining - 1) }, delayMs)
                }
                return
            }

            if (!messageText.isNullOrBlank()) {
                val input = findEditableNode(root)
                if (input != null) {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, messageText)
                    }
                    input.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
            }

            val sent = clickWhatsAppSendButton(root)
            if (!sent && remaining > 0) {
                mainHandler.postDelayed({ attempt(remaining - 1) }, delayMs)
            }
        }

        mainHandler.postDelayed({ attempt(retryCount) }, 900L)
    }

    private fun clickWhatsAppSendButton(root: AccessibilityNodeInfo): Boolean {
        val candidateIds = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send",
            "com.whatsapp:id/compose_send_btn",
            "com.whatsapp.w4b:id/compose_send_btn"
        )
        for (id in candidateIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            for (node in nodes) {
                if (clickNodeOrParent(node)) return true
            }
        }

        val sendLabels = listOf("gönder", "send")
        val node = findNodeRecursive(root) { n ->
            if (!n.isClickable && n.parent?.isClickable != true) return@findNodeRecursive false
            val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val text = n.text?.toString()?.trim()?.lowercase().orEmpty()
            sendLabels.any { desc == it || text == it || desc.startsWith("$it ") }
        }
        return node != null && clickNodeOrParent(node)
    }

    private fun findEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused

        return findNodeRecursive(root) { node ->
            node.isEditable && node.isEnabled
        }
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable && current.isEnabled) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            return tapCoordinates(rect.exactCenterX(), rect.exactCenterY())
        }
        return false
    }

    private fun findNodeRecursive(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (predicate(root)) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            val hit = findNodeRecursive(child, predicate)
            if (hit != null) return hit
        }
        return null
    }
}
