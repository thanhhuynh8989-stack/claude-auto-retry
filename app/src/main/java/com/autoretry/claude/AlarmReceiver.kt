package com.autoretry.claude

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 1. Bật sáng màn hình
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val wakeLock = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "ClaudeAutoRetry::WakeLock"
        )
        wakeLock.acquire(25_000L)

        // 2. Xóa lịch cũ đã hoàn thành
        AlarmScheduler.cancel(context)

        // 3. Kích hoạt trạng thái chờ bấm nút trên AccessibilityService
        ClaudeAutoClickService.activateRetryMode()

        // 4. Kiểm tra nếu màn hình đang khóa (dạng vuốt) -> Yêu cầu Service vuốt mở khóa trước
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val delayBeforeLaunch = if (km.isKeyguardLocked) {
            ClaudeAutoClickService.requestSwipeUnlock()
            1200L
        } else {
            200L
        }

        // 5. Mở ứng dụng Claude
        Handler(Looper.getMainLooper()).postDelayed({
            val launchIntent = context.packageManager.getLaunchIntentForPackage("com.anthropic.claude")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(launchIntent)
            } else {
                Toast.makeText(context, "Chưa cài đặt ứng dụng Claude!", Toast.LENGTH_LONG).show()
            }
        }, delayBeforeLaunch)
    }
}
