package com.example.dbxcomp

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Layanan aksesibilitas kosong. Gunanya hanya agar Android mengizinkan mic A tetap merekam
 * saat aplikasi siar juga memakai mic. Tidak membaca layar dan tidak memproses kejadian.
 */
class MicAccessService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
