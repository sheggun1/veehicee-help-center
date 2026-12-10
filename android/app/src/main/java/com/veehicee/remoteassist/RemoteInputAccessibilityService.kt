package com.veehicee.remoteassist

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Permission declaration only. Remote input is deliberately not activated until
 * authenticated session transport, per-session owner consent, command validation,
 * and an in-app emergency stop are implemented and security-reviewed.
 */
class RemoteInputAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
