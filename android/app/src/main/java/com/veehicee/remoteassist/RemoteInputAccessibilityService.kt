package com.veehicee.remoteassist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject

/**
 * Optional owner-enabled input bridge. Android Settings controls whether this
 * service can run; the in-app switch is reset for every session. Secure/password
 * fields are never text-injected. A local Stop Sharing action tears down the RTC
 * service and disables this per-session opt-in.
 */
class RemoteInputAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun runCommand(sessionId: String, message: JSONObject): Boolean {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, false) || prefs.getString(KEY_SESSION, "") != sessionId) return false
        if (!isSafeActiveWindow()) return false
        val kind = message.optString("kind")
        val age = System.currentTimeMillis() - message.optLong("at", 0L)
        if (age !in 0..10000) return false
        return when (kind) {
            "tap" -> {
                val x = message.optDouble("x", -1.0)
                val y = message.optDouble("y", -1.0)
                if (x !in 0.0..1.0 || y !in 0.0..1.0) false
                else dispatchPath(x, y, x, y, 80)
            }
            "swipe" -> {
                val x1 = message.optDouble("x", -1.0)
                val y1 = message.optDouble("y", -1.0)
                val x2 = message.optDouble("x2", -1.0)
                val y2 = message.optDouble("y2", -1.0)
                if (listOf(x1,y1,x2,y2).any { it !in 0.0..1.0 }) false
                else dispatchPath(x1, y1, x2, y2, message.optLong("duration", 350).coerceIn(100, 1200))
            }
            "text" -> insertText(message.optString("text").take(500))
            else -> false
        }
    }


    private fun isSafeActiveWindow(): Boolean {
        val root = rootInActiveWindow ?: return false
        val packageName = root.packageName?.toString().orEmpty()
        val blocked = listOf("com.android.systemui", "com.android.settings", "com.android.permissioncontroller", "com.google.android.permissioncontroller")
        if (blocked.any { packageName.startsWith(it) }) {
            root.recycle()
            return false
        }
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val isPassword = focused?.isPassword == true
        focused?.recycle()
        root.recycle()
        return !isPassword
    }

    private fun dispatchPath(x1: Double, y1: Double, x2: Double, y2: Double, duration: Long): Boolean {
        val metrics = resources.displayMetrics
        val path = Path().apply {
            moveTo((x1 * metrics.widthPixels).toFloat(), (y1 * metrics.heightPixels).toFloat())
            lineTo((x2 * metrics.widthPixels).toFloat(), (y2 * metrics.heightPixels).toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun insertText(value: String): Boolean {
        if (value.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (focused.isPassword || !focused.isEditable) {
            focused.recycle()
            root.recycle()
            return false
        }
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        val success = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        focused.recycle()
        root.recycle()
        return success
    }

    companion object {
        const val PREFS = "veehicee_remote_assist"
        const val KEY_ENABLED = "remote_input_enabled"
        const val KEY_SESSION = "remote_input_session"
        @Volatile private var instance: RemoteInputAccessibilityService? = null

        fun isAvailable(): Boolean = instance != null

        fun isEnabledForSession(context: android.content.Context, sessionId: String): Boolean {
            val prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE)
            return instance != null && prefs.getBoolean(KEY_ENABLED, false) && prefs.getString(KEY_SESSION, "") == sessionId
        }

        fun handleRemoteCommand(sessionId: String, message: JSONObject): Boolean {
            val service = instance ?: return false
            var accepted = false
            Handler(Looper.getMainLooper()).post { accepted = service.runCommand(sessionId, message) }
            // Dispatch is asynchronous; caller should treat this as queued, not as proof of execution.
            return true
        }

        fun disableForSession(context: android.content.Context) {
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, false).remove(KEY_SESSION).apply()
        }
    }
}
